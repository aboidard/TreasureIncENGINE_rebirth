package org.bogomips.treasureInc.engine.journal;

import io.quarkus.arc.All;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Gift;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Journal;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Reward;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Step;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reading the journals of a player and claiming the reward of the steps it did. A reward is never given by itself, and
 * never twice: the step is marked as claimed first, under the user's lock.
 */
@ApplicationScoped
public class JournalService {

    private final JournalStore store;
    private final UserService users;
    private final ItemService items;
    private final MaterialStore materials;
    private final UserService.Lock lock;
    private final List<JournalFacts> facts;

    public JournalService(JournalStore store, UserService users, ItemService items, MaterialStore materials,
                          UserService.Lock lock, @All List<JournalFacts> facts) {
        this.store = store;
        this.users = users;
        this.items = items;
        this.materials = materials;
        this.lock = lock;
        this.facts = facts;
    }

    /** The journals of the game, in their order. */
    List<Journal> journals() {
        return store.journals();
    }

    /** The state of every journal of the player, by id; null on bad credentials. */
    public Uni<Map<String, JournalState>> list(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().<Map<String, JournalState>>nullItem()
                : currentLocked(user)));
    }

    /** The states, once what is already true of the player is counted (see {@link JournalFacts}). */
    private Uni<Map<String, JournalState>> currentLocked(UserInfo user) {
        Uni<Map<String, JournalState>> states = store.getLocked(user.publicKey(), user.id());
        for (JournalFacts fact : facts) {
            states = states.flatMap(current -> !isAwaited(current, fact.metrics()) ? Uni.createFrom().item(current)
                    : fact.nowLocked(user).flatMap(now -> now.isEmpty() ? Uni.createFrom().item(current)
                            : store.addLocked(user.publicKey(), user.id(), now)));
        }
        return states;
    }

    private boolean isAwaited(Map<String, JournalState> states, Set<Metric> metrics) {
        return journals().stream().anyMatch(journal -> journal.steps().anyMatch(step ->
                metrics.contains(step.metric()) && !states.get(journal.id()).isCompleted(step)));
    }

    /** Notes that the client showed the journal to the player. */
    public Uni<Presented> present(String publicKey, String privateKey, String journalId) {
        if (find(journalId) == null) {
            return Uni.createFrom().item(new Presented(Status.NOT_FOUND, null));
        }
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(new Presented(Status.UNAUTHORIZED, null))
                : store.updateLocked(publicKey, user.id(), journalId, JournalState::withPresented)
                        .map(states -> new Presented(Status.OK, states))));
    }

    /** Gives the reward of a step that is done, or of the end of the journal, once. */
    public Uni<Claimed> claim(String publicKey, String privateKey, String journalId, String stepId) {
        Journal journal = find(journalId);
        Step step = journal == null ? null : journal.step(stepId);
        boolean end = journal != null && journal.end().equals(stepId);
        if (step == null && !end) {
            return refused(Status.NOT_FOUND);
        }
        Reward reward = end ? journal.endReward() : step.reward();
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return refused(Status.UNAUTHORIZED);
            }
            return store.getLocked(publicKey, user.id()).flatMap(states -> {
                JournalState state = states.get(journalId);
                if (state.isClaimed(stepId)) {
                    return refused(Status.ALREADY_CLAIMED);
                }
                if (end ? !state.isEndReached(journal) : !state.isCompleted(step)) {
                    return refused(Status.NOT_COMPLETED);
                }
                // marked first: a failure afterwards cannot give the reward twice
                return store.updateLocked(publicKey, user.id(), journalId, s -> s.withClaimed(stepId))
                        .flatMap(after -> give(user, privateKey, reward)
                                .map(given -> new Claimed(Status.OK, reward, given.money(), given.gems(),
                                        given.items(), given.materials(), after)));
            });
        }));
    }

    private record Given(int money, int gems, List<ItemInfo> items, Materials materials) {
    }

    private Uni<Given> give(UserInfo user, String privateKey, Reward reward) {
        String publicKey = user.publicKey();
        List<ItemInfo> drawn = reward.items().stream().map(this::draw).toList();
        return users.credit(publicKey, reward.money(), reward.gems(), true)
                .flatMap(paid -> materials.addLocked(publicKey, user.id(), reward.materials())
                        .flatMap(owned -> items.storeLocked(publicKey, privateKey, drawn)
                                .map(given -> new Given(paid.money(), paid.gems(), given, owned))));
    }

    private ItemInfo draw(Gift gift) {
        return switch (gift.kind()) {
            case TREASURE_MAP -> TreasureMaps.of(gift.rarity(), Instant.now().toString());
            case XP_POTION -> XpPotion.of(Instant.now().toString());
            case SHIELD -> items.rollOrdinaryShield(gift.rarity());
            case EQUIPMENT -> gift.atLeast()
                    ? items.rollEquipments(1, JournalCatalog.CHANCES, gift.rarity()).get(0)
                    : items.rollEquipment(gift.rarity());
        };
    }

    private Journal find(String id) {
        return journals().stream().filter(j -> j.id().equals(id)).findFirst().orElse(null);
    }

    private static Uni<Claimed> refused(Status status) {
        return Uni.createFrom().item(new Claimed(status, null, 0, 0, List.of(), null, null));
    }

    // ---- values

    public enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_COMPLETED, ALREADY_CLAIMED }

    /** @param states every journal afterwards; null unless OK */
    public record Presented(Status status, Map<String, JournalState> states) {
    }

    /**
     * reward is what was promised, items the items given; money, gems and materials are the balances and states every
     * journal afterwards. All are null or empty unless OK.
     */
    public record Claimed(Status status, Reward reward, int money, int gems, List<ItemInfo> items, Materials materials,
                          Map<String, JournalState> states) {
    }
}
