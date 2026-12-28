package org.bogomips.treasureInc.engine.journal;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.quest.QuestBoards;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.user.UserService;
import org.jboss.logging.Logger;

import java.util.Map;

/**
 * The {@link QuestTracker} the other domains get: what a player does is reported once, and moves both its quests and its
 * journals forward.
 */
@ApplicationScoped
class PlayerTracker implements QuestTracker {

    private static final Logger LOG = Logger.getLogger(PlayerTracker.class);

    private final QuestBoards quests;
    private final JournalStore journals;
    private final UserService users;

    PlayerTracker(QuestBoards quests, JournalStore journals, UserService users) {
        this.quests = quests;
        this.journals = journals;
        this.users = users;
    }

    @Override
    public Uni<Void> addLocked(String publicKey, Map<Metric, Integer> amounts) {
        return quests.addLocked(publicKey, amounts).flatMap(v -> journals(publicKey, amounts));
    }

    /** What the player did is done: a journal that cannot be read must not make its action fail. */
    private Uni<Void> journals(String publicKey, Map<Metric, Integer> amounts) {
        return users.sessionLocked(publicKey).flatMap(user -> user == null ? Uni.createFrom().voidItem()
                        : journals.addLocked(publicKey, user.id(), amounts).replaceWithVoid())
                .onFailure().recoverWithUni(e -> {
                    LOG.errorf(e, "event=journal_not_counted user=%s amounts=%s", publicKey, amounts);
                    return Uni.createFrom().voidItem();
                });
    }
}
