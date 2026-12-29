package org.bogomips.treasureInc.engine.journal;

import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The journals of the game: lists of steps, each done once in the life of a player, in any order, each with its reward,
 * and a last reward once all of them are taken. Adding a journal is adding an entry here (and its texts in the client):
 * neither a table nor a request changes.
 * <p>
 * The ids are what the players' rows hold and what the client finds its texts by: never rename them.
 */
public final class JournalCatalog {

    /** What a new player learns once Marius is gone. */
    public static final String TUTORIAL = "tutorial";

    /** What exactly one common forging of the shield of the same reward takes (engine.forge): see ForgeRecipesTest. */
    static final Reward MINE_REWARD = new Reward(10_000, 0, Map.of("ingot_1", 2), List.of(Gift.ordinaryShield()));

    /** The chances of the usual items, in per mille from common to legendary: what is left of them from "rare" up. */
    static final List<Integer> CHANCES = List.of(650, 200, 140, 9, 1);

    private static final List<Journal> ALL = List.of(new Journal(TUTORIAL, List.of(
            new Chapter("beginnings", List.of(
                    new Step("chest", Metric.EXPEDITIONS, 1, Reward.money(1_000)),
                    new Step("equip", Metric.EQUIPS, 1, Reward.money(1_000)),
                    new Step("sell", Metric.SALES, 1, Reward.gems(100)))),
            new Chapter("workshop", List.of(
                    new Step("summon", Metric.RECRUITS, 1, Reward.money(5_000)),
                    new Step("mine", Metric.MINES, 1, MINE_REWARD),
                    new Step("forge", Metric.FORGES, 1, Reward.gift(Gift.xpPotion())))),
            new Chapter("glory", List.of(
                    new Step("explore", Metric.NEW_CASES, 3, Reward.gift(Gift.treasureMap("uncommon"))),
                    new Step("raid", Metric.RAIDS, 1, Reward.gems(200)),
                    new Step("arena", Metric.ARENA_TEAMS, 1, Reward.gems(300))))),
            "fin", new Reward(0, 1_000, Map.of(), List.of(Gift.equipmentAtLeast("rare")))));

    private JournalCatalog() {
    }

    public static List<Journal> all() {
        return ALL;
    }

    /** Null when no journal has this id. */
    public static Journal get(String id) {
        return ALL.stream().filter(j -> j.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * @param end       the id under which the last reward is claimed, once every step is claimed
     * @param endReward what it gives
     */
    public record Journal(String id, List<Chapter> chapters, String end, Reward endReward) {

        public Journal {
            chapters = List.copyOf(chapters);
            Set<String> ids = new HashSet<>(Set.of(end));
            chapters.stream().flatMap(c -> c.steps().stream()).forEach(step -> {
                if (!ids.add(step.id())) {
                    throw new IllegalArgumentException("journal " + id + ": two steps " + step.id());
                }
            });
        }

        public Stream<Step> steps() {
            return chapters.stream().flatMap(c -> c.steps().stream());
        }

        /** Null when no step has this id. */
        public Step step(String stepId) {
            return steps().filter(s -> s.id().equals(stepId)).findFirst().orElse(null);
        }
    }

    public record Chapter(String id, List<Step> steps) {
    }

    /** @param goal how many times the metric must be counted */
    public record Step(String id, Metric metric, int goal, Reward reward) {
    }

    /** @param materials units by key of Materials ("ingot_1") */
    public record Reward(int money, int gems, Map<String, Integer> materials, List<Gift> items) {

        static Reward money(int money) {
            return new Reward(money, 0, Map.of(), List.of());
        }

        static Reward gems(int gems) {
            return new Reward(0, gems, Map.of(), List.of());
        }

        static Reward gift(Gift gift) {
            return new Reward(0, 0, Map.of(), List.of(gift));
        }
    }

    /** What an item given is; the lowercase name is the "kind" sent to the client. */
    public enum GiftKind { TREASURE_MAP, XP_POTION, SHIELD, EQUIPMENT }

    /**
     * An item given by a reward.
     *
     * @param rarity  its rarity; the lowest one it can have when {@code atLeast}
     * @param atLeast whether its rarity is drawn when it is given
     */
    public record Gift(GiftKind kind, String rarity, boolean atLeast) {

        static Gift treasureMap(String rarity) {
            return new Gift(GiftKind.TREASURE_MAP, rarity, false);
        }

        static Gift xpPotion() {
            return new Gift(GiftKind.XP_POTION, "rare", false);
        }

        /** A common shield without stats: the forge accepts it. */
        static Gift ordinaryShield() {
            return new Gift(GiftKind.SHIELD, "common", false);
        }

        /** An equipment of any kind, drawn when it is given. */
        static Gift equipmentAtLeast(String rarity) {
            return new Gift(GiftKind.EQUIPMENT, rarity, true);
        }
    }
}
