package org.bogomips.treasureInc.engine.quest;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.boost.XpBoost;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.quest.QuestBoards.Board;
import org.bogomips.treasureInc.engine.quest.QuestBoards.Entry;
import org.bogomips.treasureInc.engine.quest.QuestBoards.State;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Definition;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Scope;
import org.bogomips.treasureInc.engine.user.UserService;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading the quests of a player and claiming the reward of those it completed: money, items and gems.
 * A reward is never given by itself: the player has to claim it before its board is replaced.
 */
@ApplicationScoped
public class QuestService {

    private final QuestBoards boards;
    private final UserService users;
    private final ItemService items;
    private final UserService.Lock lock;
    /** Gives the experience bonus of the quests that have one; null in the tests that leave it out. */
    private final XpBoostService boosts;

    public QuestService(QuestBoards boards, UserService users, ItemService items, UserService.Lock lock) {
        this(boards, users, items, lock, null);
    }

    @Inject
    public QuestService(QuestBoards boards, UserService users, ItemService items, UserService.Lock lock,
                        XpBoostService boosts) {
        this.boards = boards;
        this.users = users;
        this.items = items;
        this.lock = lock;
        this.boosts = boosts;
    }

    /** The bonus of the user afterwards, as the client receives it; null without one. */
    public Map<String, Object> toMap(XpBoost boost) {
        return boosts == null ? null : boosts.toMap(boost);
    }

    /** The daily and weekly quests of the user; the state is null on bad credentials. */
    public Uni<State> list(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().<State>nullItem()
                : boards.currentLocked(publicKey)));
    }

    /** Gives the reward of a completed quest, once. */
    public Uni<ClaimResult> claim(String publicKey, String privateKey, String questId) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(ClaimResult.refused(ClaimResult.Status.UNAUTHORIZED));
            }
            return boards.currentLocked(publicKey).flatMap(state -> {
                Entry entry = state.entry(questId);
                if (entry == null) {
                    return Uni.createFrom().item(ClaimResult.refused(ClaimResult.Status.NOT_FOUND));
                }
                if (!entry.claimable()) {
                    return Uni.createFrom().item(ClaimResult.refused(entry.claimed()
                            ? ClaimResult.Status.ALREADY_CLAIMED : ClaimResult.Status.NOT_COMPLETED));
                }
                Definition quest = entry.paid();
                State claimed = state.claimed(questId);
                // the quest is marked first: a failure afterwards cannot give its reward twice
                return boards.saveLocked(publicKey, claimed)
                        .flatMap(v -> users.credit(publicKey, quest.money(), quest.gems(), true))
                        .flatMap(paid -> items.generateLocked(publicKey, privateKey, quest.items())
                                .flatMap(given -> xpBoostLocked(publicKey, entry.xpBoostMinutes())
                                        .map(boost -> new ClaimResult(ClaimResult.Status.OK, quest, paid.money(),
                                                paid.gems(), given, claimed, boost,
                                                entry.xpBoostMinutes()))));
            });
        }));
    }

    /** The experience bonus of the quest, used at once: the bonus of the user afterwards (null without one). */
    private Uni<XpBoost> xpBoostLocked(String publicKey, int minutes) {
        if (boosts == null) {
            return Uni.createFrom().nullItem();
        }
        return minutes <= 0 ? boosts.current(publicKey)
                : boosts.extendLocked(publicKey, Duration.ofMinutes(minutes));
    }

    /**
     * What the client receives:
     * {"claimable": 1, "daily": {"period", "resetIn", "quests": [{"id", "metric", "goal", "progress", "completed",
     * "claimed", "reward": {"money", "items", "gems", "xpBoostMinutes"}}], "bonus": {...}}, "weekly": {...}}; only the daily board has a
     * "bonus", a quest like the others whose progress is how many of its quests are completed
     */
    public Map<String, Object> toMap(State state) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("claimable", state.claimable());
        for (Scope scope : Scope.values()) {
            Board board = state.board(scope);
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("period", board.period());
            b.put("resetIn", boards.resetIn(scope));
            b.put("quests", board.quests().stream().map(QuestService::toMap).toList());
            if (scope == Scope.DAILY) {
                b.put("bonus", toMap(board.bonus()));
            }
            m.put(scope.key(), b);
        }
        return m;
    }

    private static Map<String, Object> toMap(Entry entry) {
        Definition quest = entry.quest();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", entry.id());
        m.put("metric", quest.metric().key());
        m.put("goal", quest.goal());
        m.put("progress", entry.progress());
        m.put("completed", entry.completed());
        m.put("claimed", entry.claimed());
        m.put("reward", reward(entry.paid(), entry.xpBoostMinutes()));
        return m;
    }

    static Map<String, Object> reward(Definition quest, int xpBoostMinutes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("money", quest.money());
        m.put("items", quest.items());
        m.put("gems", quest.gems());
        m.put("xpBoostMinutes", xpBoostMinutes);
        return m;
    }

    // ---- values

    /**
     * quest is the quest claimed, money and gems the balances afterwards, items the items given and state the boards
     * afterwards; all are null or empty unless OK. xpBoost is the experience bonus of the user afterwards (null
     * without one).
     */
    public record ClaimResult(Status status, Definition quest, int money, int gems, List<ItemInfo> items,
                              State state, XpBoost xpBoost, int xpBoostMinutes) {

        public enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_COMPLETED, ALREADY_CLAIMED }

        static ClaimResult refused(Status status) {
            return new ClaimResult(status, null, 0, 0, List.of(), null, null, 0);
        }
    }
}
