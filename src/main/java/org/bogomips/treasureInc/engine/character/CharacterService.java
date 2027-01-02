package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CrewStore.Crew;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;

/**
 * The characters of a user (see {@link CharacterCatalog} for who they are) and their equipment. An equipped item stays an item of the user, but it leaves the
 * inventory (see {@link ItemService#page}) until it is taken off. Every change is made in Redis under the user's
 * lock; the database is written by the next synchronization.
 */
@ApplicationScoped
public class CharacterService {

    private final CrewStore crews;
    private final ItemService items;
    private final UserService users;
    private final UserService.Lock lock;
    private final Activity activity;
    private final QuestTracker quests;
    private final ExtraDuplicates extras;

    /** A character service that counts nothing for the quests. */
    public CharacterService(CrewStore crews, ItemService items, UserService users, UserService.Lock lock,
                            Activity activity) {
        this(crews, items, users, lock, activity, QuestTracker.NONE);
    }

    /** A character service that leaves the duplicates in excess as they are. */
    public CharacterService(CrewStore crews, ItemService items, UserService users, UserService.Lock lock,
                            Activity activity, QuestTracker quests) {
        this(crews, items, users, lock, activity, quests, ExtraDuplicates.OFF);
    }

    @Inject
    public CharacterService(CrewStore crews, ItemService items, UserService users, UserService.Lock lock,
                            Activity activity, QuestTracker quests, SummonConfig summons) {
        this(crews, items, users, lock, activity, quests, ExtraDuplicates.of(summons));
    }

    CharacterService(CrewStore crews, ItemService items, UserService users, UserService.Lock lock, Activity activity,
                     QuestTracker quests, ExtraDuplicates extras) {
        this.extras = extras;
        this.quests = quests;
        this.crews = crews;
        this.items = items;
        this.users = users;
        this.lock = lock;
        this.activity = activity;
    }

    /** What the duplicates in excess become. */
    ExtraDuplicates extras() {
        return extras;
    }

    /**
     * The characters of the user; null when the public key is unknown. The first time the conversion is on, the duplicates
     * it has in excess become tokens, in one write with the mark that prevents doing it again. Call it inside the user's
     * lock, which makes two readings at once convert once.
     */
    Uni<Crew> crewLocked(String publicKey) {
        return crews.get(publicKey).flatMap(crew -> {
            if (crew == null || !extras.on() || Boolean.TRUE.equals(crew.summons().converted())) {
                return Uni.createFrom().item(crew);
            }
            // an entry written by an engine that did not know the mark: the database may have it
            Uni<Crew> known = crew.summons().converted() != null ? Uni.createFrom().item(crew)
                    : crews.savedSummons(publicKey).map(saved -> crew.withSummons(
                            crew.summons().withConversion(saved.converted(), saved.convertedTokens())));
            return known.map(c -> Boolean.TRUE.equals(c.summons().converted()) ? c : extras.convertOld(c))
                    .flatMap(c -> crews.save(publicKey, c).flatMap(v -> users.markDirty(publicKey)).replaceWith(c));
        });
    }

    /** Whether a character has this number; a user only has some of them (see {@link #ownsLocked}). */
    public boolean isValid(int num) {
        return CharacterCatalog.exists(num);
    }

    /** Whether the user has this character; false for an unknown user. Call it inside the user's lock. */
    public Uni<Boolean> ownsLocked(String publicKey, int num) {
        return crewLocked(publicKey).map(crew -> crew != null && crew.owns(num));
    }

    /** How many characters the user has. Call it inside the user's lock, for a logged user. */
    public Uni<Integer> countLocked(String publicKey) {
        return crewLocked(publicKey).map(crew -> crew == null ? 0 : crew.characters().size());
    }

    /** Every character of the user, with what it wears and the expedition it is on. */
    public Uni<Result> list(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Result.of(Status.UNAUTHORIZED))
                : crewLocked(publicKey).flatMap(crew -> views(publicKey, crew))));
    }

    /**
     * Puts an item in a slot of a character; the item that was there goes back to the inventory. The item comes from
     * the inventory, or from another character of the user, which loses it in the same change.
     * Refused while the character, or the one that wears the item, is on an expedition.
     */
    public Uni<Result> equip(String publicKey, String privateKey, int num, int slot, int itemId) {
        return change(publicKey, privateKey, num, Map.of(Metric.EQUIPS, 1), (crew, busy) -> items.list(publicKey).flatMap(list -> items.isShownLocked(publicKey, itemId).map(shown -> {
            ItemInfo item = list.items().stream().filter(i -> i.id() == itemId).findFirst().orElse(null);
            Integer wearer = crew.wearer(itemId);
            // an item of the showcase must be taken back first
            if (item == null || shown || (wearer != null && wearer == num)) {
                return Change.refused(Status.NOT_FOUND);
            }
            Integer itemSlot = Equipment.slot(item.stats());
            if (itemSlot == null || itemSlot != slot) {
                return Change.refused(Status.WRONG_SLOT);
            }
            // what a character took on an expedition stays with it until its chest is opened
            return wearer != null && busy.containsKey(wearer) ? Change.refused(Status.BUSY)
                    : Change.to(crew.without(itemId).with(num, slot, itemId));
        })));
    }

    /** Empties a slot of a character: the item goes back to the inventory. Nothing happens if the slot is empty. */
    public Uni<Result> unequip(String publicKey, String privateKey, int num, int slot) {
        return change(publicKey, privateKey, num, Map.of(),
                (crew, busy) -> Uni.createFrom().item(Change.to(crew.with(num, slot, null))));
    }

    /** The items a character wears. Call it inside the user's lock, for a logged user. */
    public Uni<List<ItemInfo>> equippedLocked(String publicKey, int num) {
        return crewLocked(publicKey).flatMap(crew -> {
            if (crew == null || crew.equipment(num).isEmpty()) {
                return Uni.createFrom().item(List.<ItemInfo>of());
            }
            return items.list(publicKey).map(list -> List.copyOf(worn(crew.equipment(num), list.items()).values()));
        });
    }

    /**
     * The character as it fights now: its stats at its level, with those and the skills of what it wears.
     * Null when the user does not have it. Call it inside the user's lock, for a logged user.
     */
    public Uni<Fighter> fighterLocked(String publicKey, int num) {
        return crewLocked(publicKey).flatMap(crew -> {
            CharacterCatalog.Info info = CharacterCatalog.get(num);
            if (crew == null || info == null || !crew.owns(num)) {
                return Uni.createFrom().nullItem();
            }
            return equippedLocked(publicKey, num).map(worn -> fighter(info, Leveling.level(crew.xp(num)),
                    crew.copies(num) - 1, worn));
        });
    }

    /** Every character of the user as the arena knows it, by number. Call it inside the user's lock. */
    public Uni<Map<Integer, Contender>> contendersLocked(String publicKey) {
        return crewLocked(publicKey).flatMap(crew -> crew == null ? Uni.createFrom().item(Map.<Integer, Contender>of())
                : items.list(publicKey).map(list -> {
            Map<Integer, Contender> contenders = new TreeMap<>();
            crew.characters().keySet().forEach(num -> {
                CharacterCatalog.Info info = CharacterCatalog.get(num);
                if (info != null) {
                    contenders.put(num, contender(info, Leveling.level(crew.xp(num)), crew.copies(num) - 1,
                            worn(crew.equipment(num), list.items()).values()));
                }
            });
            return contenders;
        }));
    }

    /** The character of this level with this many duplicates wearing these items. */
    public static Contender contender(CharacterCatalog.Info info, int level, int duplicates, Collection<ItemInfo> worn) {
        int[] total = totals(Leveling.stats(info, level, duplicates), worn);
        Map<Skill.Family, Skill> best = new EnumMap<>(Skill.Family.class);
        worn.forEach(item -> Equipment.skills(item.stats()).forEach(skill -> best.merge(skill.family(), skill,
                (a, b) -> a.level() >= b.level() ? a : b)));
        Map<Skill, Source> skills = new EnumMap<>(Skill.class);
        best.values().forEach(skill -> skills.put(skill, Source.ITEM));
        // a skill of the character itself hides the one of an item
        for (Skill skill : info.skills(duplicates)) {
            boolean higher = skills.entrySet().stream().anyMatch(e -> e.getValue() == Source.CHARACTER
                    && e.getKey().family() == skill.family() && e.getKey().level() > skill.level());
            if (!higher) {
                skills.keySet().removeIf(s -> s.family() == skill.family());
                skills.put(skill, Source.CHARACTER);
            }
        }
        return new Contender(info.num(), level, total[0], total[1], total[2], total[3], skills, info.stars(duplicates),
                info.starsAt().size());
    }

    /**
     * A character of this level with this many duplicates (see {@link CharacterCatalog.Tier}) wearing these items,
     * as it fights.
     */
    static Fighter fighter(CharacterCatalog.Info info, int level, int duplicates, Collection<ItemInfo> worn) {
        Set<Skill> skills = EnumSet.noneOf(Skill.class);
        skills.addAll(info.skills(duplicates));
        List<Set<Skill>> wornSkills = worn.stream().map(item -> Equipment.skills(item.stats())).toList();
        int[] total = totals(Leveling.stats(info, level, duplicates), worn);
        return Fighter.of(total[0], total[1], total[2], total[3], skills, wornSkills);
    }

    /** Its own stats plus those of what it wears, in the order of {@link #STATS}. */
    private static int[] totals(Map<String, Object> own, Collection<ItemInfo> worn) {
        int[] total = new int[STATS.size()];
        for (int i = 0; i < total.length; i++) {
            total[i] = Equipment.stat(own, STATS.get(i));
            for (ItemInfo item : worn) {
                total[i] += Equipment.stat(item.stats(), STATS.get(i));
            }
        }
        return total;
    }

    private static final List<String> STATS =
            List.of(Equipment.STRENGTH, Equipment.CONSTITUTION, Equipment.AGILITY, Equipment.LUCK);

    /**
     * Gives experience points to a character of the user; null when the user does not have it. A character at the
     * highest level earns nothing. Call it inside the user's lock, for a logged user.
     */
    public Uni<XpGain> gainXpLocked(String publicKey, int num, int amount) {
        return crewLocked(publicKey).flatMap(crew -> {
            CharacterCatalog.Info info = CharacterCatalog.get(num);
            if (crew == null || info == null || !crew.owns(num)) {
                return Uni.createFrom().nullItem();
            }
            int before = crew.xp(num);
            int after = Leveling.add(before, amount);
            XpGain gain = new XpGain(info, crew.copies(num) - 1, after - before, Leveling.progress(before),
                    Leveling.progress(after));
            if (after == before) {
                return Uni.createFrom().item(gain);
            }
            return crews.save(publicKey, crew.withXp(num, after))
                    .flatMap(v -> users.markDirty(publicKey))
                    .replaceWith(gain);
        });
    }

    /**
     * @param counted what the change counts for in the quests, once it is made
     * @param decide  the change of the crew, from the crew and the expedition of each busy character
     */
    private Uni<Result> change(String publicKey, String privateKey, int num, Map<Metric, Integer> counted,
                               BiFunction<Crew, Map<Integer, Busy>, Uni<Change>> decide) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Result.of(Status.UNAUTHORIZED));
            }
            return activity.expeditionsByCharacter(publicKey).flatMap(busy -> {
                if (busy.containsKey(num)) {
                    return Uni.createFrom().item(Result.of(Status.BUSY));
                }
                return crewLocked(publicKey).flatMap(crew -> !crew.owns(num)
                        ? Uni.createFrom().item(Result.of(Status.UNKNOWN_CHARACTER))
                        : decide.apply(crew, busy).flatMap(change -> {
                    if (change.status() != Status.OK) {
                        return Uni.createFrom().item(Result.of(change.status()));
                    }
                    return crews.save(publicKey, change.crew())
                            .flatMap(v -> users.markDirty(publicKey))
                            .flatMap(v -> counted.isEmpty() ? Uni.createFrom().voidItem()
                                    : quests.addLocked(publicKey, counted))
                            .flatMap(v -> views(publicKey, change.crew()));
                }));
            });
        }));
    }

    private Uni<Result> views(String publicKey, Crew crew) {
        return viewsLocked(publicKey, crew);
    }

    /** Every character of the crew, by number. Call it inside the user's lock. */
    Uni<Result> viewsLocked(String publicKey, Crew crew) {
        return items.list(publicKey).flatMap(list -> activity.expeditionsByCharacter(publicKey).map(busy -> {
            List<CharacterView> views = new ArrayList<>();
            for (int num : new TreeSet<>(crew.characters().keySet())) {
                CharacterCatalog.Info info = CharacterCatalog.get(num);
                if (info != null) {
                    views.add(new CharacterView(info, crew.copies(num), crew.xp(num), busy.get(num),
                            worn(crew.equipment(num), list.items())));
                }
            }
            return new Result(Status.OK, views);
        }));
    }

    /** The items by slot; a slot whose item no longer exists is left out. */
    private static Map<Integer, ItemInfo> worn(Map<Integer, Integer> equipment, List<ItemInfo> items) {
        Map<Integer, ItemInfo> byId = new HashMap<>();
        items.forEach(i -> byId.put(i.id(), i));
        Map<Integer, ItemInfo> worn = new TreeMap<>();
        equipment.forEach((slot, id) -> {
            ItemInfo item = byId.get(id);
            if (item != null) {
                worn.put(slot, item);
            }
        });
        return worn;
    }

    // ---- values

    /**
     * A character ready to be enrolled in a team of the arena.
     *
     * @param strength its stats at its level, with its duplicates and its equipment, like the three others
     * @param skills   those it may use, one for each family at most, and where each one comes from
     * @param stars    those its duplicates lit, out of maxStars
     */
    public record Contender(int num, int level, int strength, int constitution, int agility, int luck,
                            Map<Skill, Source> skills, int stars, int maxStars) {
    }

    /**
     * NOT_FOUND is about the item; UNKNOWN_CHARACTER is a character the user does not have; BUSY is the character or
     * the one that wears the item.
     */
    public enum Status { OK, UNAUTHORIZED, NOT_FOUND, WRONG_SLOT, BUSY, UNKNOWN_CHARACTER }

    /**
     * A character of a user as shown to the client: who it is, how many times the user obtained it, the experience
     * points it earned and what it wears; busy is null unless the character is on an expedition.
     * The client receives its level, its stats at this level and with its duplicates (see {@link Leveling}), its
     * skills with those its duplicates gave, the bonus of its duplicates on its stats (statsPercent), the tiers of
     * its duplicates, and what its stats, its skills and its equipment make of it in a fight ("combat", see
     * {@link Fighter}).
     */
    public record CharacterView(CharacterCatalog.Info info, int copies, int totalXp, Busy busy,
                                Map<Integer, ItemInfo> equipment) {

        /** The expedition the character is on; null when it is available. */
        public String expeditionId() {
            return busy == null ? null : busy.expeditionId();
        }

        public int num() {
            return info.num();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> worn = new TreeMap<>();
            equipment.forEach((slot, item) -> worn.put(String.valueOf(slot), item.toMap()));
            Leveling.Progress progress = Leveling.progress(totalXp);
            int duplicates = copies - 1;
            Map<String, Object> m = new LinkedHashMap<>(info.toMap());
            m.put("stats", Leveling.stats(info, progress.level(), duplicates));
            m.put("skills", info.skills(duplicates).stream().map(Skill::id).toList());
            m.put("statsPercent", info.statsPercent(duplicates));
            m.put("combat", fighter(info, progress.level(), duplicates, equipment.values()).toMap());
            m.put("level", progress.level());
            m.put("xp", progress.xp());
            m.put("xpNext", progress.xpNext());
            m.put("copies", copies);
            m.put("duplicates", duplicates);
            m.putAll(info.starsMap(duplicates));
            m.put("expeditionId", expeditionId());
            // when the expedition comes back by itself (ISO-8601); null for an expedition sent before the durations
            m.put("expeditionReadyAt", busy == null ? null : busy.readyAt());
            m.put("equipment", worn);
            return m;
        }
    }

    /**
     * What an expedition brought to its character: the points really gained (0 at the highest level), and where
     * the character stood before and stands after; its stats count its duplicates.
     */
    public record XpGain(CharacterCatalog.Info info, int duplicates, int gained, Leveling.Progress before,
                         Leveling.Progress after) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("character", info.num());
            m.put("gained", gained);
            m.put("levelBefore", before.level());
            m.put("level", after.level());
            m.put("xp", after.xp());
            m.put("xpNext", after.xpNext());
            m.put("statsBefore", Leveling.stats(info, before.level(), duplicates));
            m.put("stats", Leveling.stats(info, after.level(), duplicates));
            return m;
        }
    }

    /** The characters are every character of the user, after the change if there was one; empty unless OK. */
    public record Result(Status status, List<CharacterView> characters) {

        static Result of(Status status) {
            return new Result(status, List.of());
        }
    }

    private record Change(Status status, Crew crew) {

        static Change refused(Status status) {
            return new Change(status, null);
        }

        static Change to(Crew crew) {
            return new Change(Status.OK, crew);
        }
    }

    // ---- port, implemented by the expedition domain

    public interface Activity {
        /** The expedition under way of each busy character, by character number. */
        Uni<Map<Integer, Busy>> expeditionsByCharacter(String publicKey);
    }

    /**
     * The expedition a character is on: its id, and when it comes back by itself (ISO-8601), null for an expedition
     * sent before the durations.
     */
    public record Busy(String expeditionId, String readyAt) {
    }
}
