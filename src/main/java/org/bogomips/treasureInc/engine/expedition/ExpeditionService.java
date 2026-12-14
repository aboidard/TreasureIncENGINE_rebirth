package org.bogomips.treasureInc.engine.expedition;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CharacterService.XpGain;
import org.bogomips.treasureInc.engine.combat.Boss;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.RaidCombat;
import org.bogomips.treasureInc.engine.events.EventService;
import org.bogomips.treasureInc.engine.events.GameEvent;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.SpendResult;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Digging the cases of a location, sending an expedition and opening its chest. Each runs under the user's lock.
 * What happens to the character on the way (obstacles, fights) is decided when the expedition is sent, see
 * {@link ExpeditionRun}.
 */
@ApplicationScoped
class ExpeditionService {

    private static final int RARITY_ROLLS = 1000;
    /** Rarity of an expedition sent without a dug case. */
    private static final int NO_RARITY = 0;

    private final Store store;
    private final UserService users;
    private final ItemService items;
    private final UserService.Lock lock;
    private final ExpeditionRules rules;
    private final CharacterService characters;
    private final ExpeditionConfig.Obstacles obstacles;
    private final RandomGenerator random;
    private final QuestTracker quests;
    /** Counts the expeditions sent to the events; null in the tests that send none. */
    private EventService events;
    /** When the expeditions are sent and their chests opened. */
    private Clock clock = Clock.systemUTC();

    @Inject
    ExpeditionService(Store store, UserService users, ItemService items, UserService.Lock lock, ExpeditionRules rules,
                      CharacterService characters, ExpeditionConfig config, QuestTracker quests,
                      EventService events) {
        this(store, users, items, lock, rules, characters, config.obstacles(), RandomGenerator.getDefault(), quests);
        this.events = events;
    }

    /** The events whose expeditions this service sends (the tests). */
    ExpeditionService withEvents(EventService events) {
        this.events = events;
        return this;
    }

    /** The clock of this service (the tests). */
    ExpeditionService withClock(Clock clock) {
        this.clock = clock;
        return this;
    }

    /** An expedition service that counts nothing for the quests. */
    ExpeditionService(Store store, UserService users, ItemService items, UserService.Lock lock, ExpeditionRules rules,
                      CharacterService characters, ExpeditionConfig.Obstacles obstacles, RandomGenerator random) {
        this(store, users, items, lock, rules, characters, obstacles, random, QuestTracker.NONE);
    }

    ExpeditionService(Store store, UserService users, ItemService items, UserService.Lock lock, ExpeditionRules rules,
                      CharacterService characters, ExpeditionConfig.Obstacles obstacles, RandomGenerator random,
                      QuestTracker quests) {
        this.quests = quests;
        if (obstacles.spots() < 0 || obstacles.barricadeChance() < 0 || obstacles.monsterChance() < 0
                || obstacles.barricadeChance() + obstacles.monsterChance() > 100) {
            throw new IllegalArgumentException("engine.expeditions.obstacles: the chances of a barricade and of a "
                    + "monster must be positive and at most 100 together");
        }
        this.obstacles = obstacles;
        this.characters = characters;
        this.random = random;
        this.store = store;
        this.users = users;
        this.items = items;
        this.lock = lock;
        this.rules = rules;
    }

    /**
     * Reveals a case: the first dig pays the cost of the configuration ({@link ExpeditionRules#digCost}) and rolls
     * the rarity. Digging it again answers the same rarity for free until an expedition is sent to this location, so
     * a player cannot reroll until a case is good enough.
     * Nothing is dug when every character is on an expedition: there is nobody left to send.
     */
    Uni<DigResult> dig(String publicKey, String privateKey, String location, int caseId) {
        int cost = rules.digCost();
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(DigResult.of(SpendResult.Status.UNAUTHORIZED, NO_RARITY, 0));
            }
            return store.list(publicKey).flatMap(underWay -> characters.countLocked(publicKey).flatMap(owned -> {
                if (busyCharacters(underWay).size() >= owned) {
                    return Uni.createFrom().item(new DigResult(SpendResult.Status.OK, NO_RARITY, user.money(), true));
                }
                return store.dugRarity(publicKey, location, caseId).flatMap(known -> known != null
                        ? Uni.createFrom().item(DigResult.of(SpendResult.Status.OK, known, user.money()))
                        : digNewCase(publicKey, privateKey, location, caseId, cost));
            }));
        }));
    }

    private Uni<DigResult> digNewCase(String publicKey, String privateKey, String location, int caseId, int cost) {
        return users.spendLocked(publicKey, privateKey, cost).flatMap(spent -> {
            if (spent.status() != SpendResult.Status.OK) {
                return Uni.createFrom().item(DigResult.of(spent.status(), NO_RARITY, spent.money()));
            }
            int rarity = ExpeditionRules.rarityFromRoll(random.nextInt(RARITY_ROLLS) + 1);
            return store.putDug(publicKey, location, caseId, rarity)
                    .flatMap(v -> quests.addLocked(publicKey, Map.of(Metric.DIGS, 1)))
                    .replaceWith(DigResult.of(SpendResult.Status.OK, rarity, spent.money()));
        });
    }

    /**
     * Pays for an expedition and stores it; the dug cases of the location are forgotten.
     * The character leading it is busy until the chest is opened: it cannot lead another expedition meanwhile.
     *
     * @param caseId    the selected case, or null; a case that was not dug counts as no case
     * @param character number of the character leading the expedition: one the user has
     */
    Uni<StartResult> start(String publicKey, String privateKey, String location, int difficulty, Integer caseId,
                           int character) {
        return startWith(publicKey, privateKey, character,
                () -> send(publicKey, privateKey, location, difficulty, caseId, character));
    }

    /**
     * Sends an expedition to an event, for free: its floors, its level and its rewards are those of the event when it
     * is sent. Refused ({@link StartResult#limitReached}) once the player sent as many expeditions there today as the
     * event allows.
     */
    Uni<StartResult> startEvent(String publicKey, String privateKey, GameEvent event, int character) {
        return startWith(publicKey, privateKey, character, () -> sendToEvent(publicKey, privateKey, event, character));
    }

    private Uni<StartResult> sendToEvent(String publicKey, String privateKey, GameEvent event, int character) {
        return users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false));
            }
            return events.runsToday(publicKey, event.code()).flatMap(runs -> {
                if (event.maxPerDay() > 0 && runs >= event.maxPerDay()) {
                    return Uni.createFrom().item(new StartResult(SpendResult.Status.OK, null, user.money(), false,
                            false, null, true));
                }
                int floors = event.floors();
                return characters.fighterLocked(publicKey, character).flatMap(fighter -> {
                    ExpeditionRun run = ExpeditionRun.plan(fighter, event.level(), floors, obstacles, random);
                    Expedition expedition = timed(new Expedition(UUID.randomUUID().toString(), event.location(),
                            floors, NO_RARITY, event.rewardItems(), clock.instant().toString(), character,
                            ExpeditionRules.share(rules.xpAtLevel(event.level(), floors, NO_RARITY),
                                    run.floorsCompleted(), floors),
                            run.floorsCompleted(), run.bonusItems(), run.monstersFought(), event.level(),
                            event.rewardGems(), event.rewardMoney(), null, event.rewardMinRarity()), run);
                    return drawChests(publicKey, expedition, run).flatMap(drawn -> store.put(publicKey, drawn.expedition())
                            .flatMap(v -> events.countRun(publicKey, event.code()))
                            .replaceWith(new StartResult(SpendResult.Status.OK, drawn.expedition(), user.money(),
                                    false, false, drawn.run(), false)));
                });
            });
        });
    }

    /**
     * Sends a party to the raid of an event, for free: the characters fight its boss together (see {@link RaidCombat}),
     * as they are now. Like the expedition of an event, refused ({@link StartResult#limitReached}) once the player sent
     * as many there today as the event allows. Every character of the party is busy until the chest is opened; the
     * chest holds the rewards of the event when the boss died, nothing otherwise.
     *
     * @param party the numbers of the characters, all different, as many as the event asks for (checked by the caller)
     */
    Uni<RaidStart> startRaid(String publicKey, String privateKey, GameEvent event, List<Integer> party) {
        return lock.withLock(publicKey, () -> store.list(publicKey).flatMap(underWay -> {
            Map<Integer, CharacterService.Busy> busy = busyCharacters(underWay);
            if (party.stream().anyMatch(busy::containsKey)) {
                // the credentials are still checked first, so a busy character tells nothing to a stranger
                return users.openSession(publicKey, privateKey).map(user -> RaidStart.refused(user == null
                        ? StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false)
                        : StartResult.refused(SpendResult.Status.OK, user.money(), true, false)));
            }
            return ownsAll(publicKey, party).flatMap(owned -> owned
                    ? sendRaid(publicKey, privateKey, event, party)
                    : users.openSession(publicKey, privateKey).map(user -> RaidStart.refused(user == null
                            ? StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false)
                            : StartResult.refused(SpendResult.Status.OK, user.money(), false, true))));
        }));
    }

    /** Whether the user has every one of these characters. */
    private Uni<Boolean> ownsAll(String publicKey, List<Integer> party) {
        Uni<Boolean> all = Uni.createFrom().item(true);
        for (int num : party) {
            all = all.flatMap(owned -> owned ? characters.ownsLocked(publicKey, num) : Uni.createFrom().item(false));
        }
        return all;
    }

    /** The fighters of the party, in its order. */
    private Uni<List<Fighter>> fighters(String publicKey, List<Integer> party) {
        Uni<List<Fighter>> fighters = Uni.createFrom().item(List.of());
        for (int num : party) {
            fighters = fighters.flatMap(before -> characters.fighterLocked(publicKey, num).map(fighter -> {
                List<Fighter> all = new ArrayList<>(before);
                all.add(fighter);
                return all;
            }));
        }
        return fighters;
    }

    private Uni<RaidStart> sendRaid(String publicKey, String privateKey, GameEvent event, List<Integer> party) {
        return users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(RaidStart.refused(
                        StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false)));
            }
            return events.runsToday(publicKey, event.code()).flatMap(runs -> {
                if (event.maxPerDay() > 0 && runs >= event.maxPerDay()) {
                    return Uni.createFrom().item(RaidStart.refused(new StartResult(SpendResult.Status.OK, null,
                            user.money(), false, false, null, true)));
                }
                // the characters fight as they are now: their equipment cannot change before they are back
                return fighters(publicKey, party).flatMap(fighters -> {
                    Boss boss = Boss.of(event.boss(), event.level(), party.size());
                    RaidCombat.Result fight = RaidCombat.fight(fighters, boss, random);
                    int completed = fight.win() ? 1 : 0;
                    Expedition expedition = new Expedition(UUID.randomUUID().toString(), event.location(),
                            RAID_FLOORS, NO_RARITY, event.rewardItems(), clock.instant().toString(), party.get(0),
                            ExpeditionRules.share(rules.xpAtLevel(event.level(), RAID_XP_FLOORS, NO_RARITY),
                                    completed, RAID_FLOORS),
                            completed, 0, 1, event.level(), event.rewardGems(), event.rewardMoney(),
                            List.copyOf(party), event.rewardMinRarity());
                    ExpeditionConfig.Timing timing = rules.timing();
                    Expedition timed = expedition.withTiming(ExpeditionTiming.ofRaid(fight, timing),
                            timing.toleranceMs());
                    return drawRaidChest(publicKey, timed).flatMap(drawn -> store.put(publicKey, drawn)
                            .flatMap(v -> events.countRun(publicKey, event.code()))
                            .replaceWith(new RaidStart(new StartResult(SpendResult.Status.OK, drawn, user.money(),
                                    false, false, null, false), boss, fight, ItemService.bestRarity(drawn.loot()))));
                });
            });
        });
    }

    /**
     * The chest of a raid, drawn when the party leaves: the items of the event, those the luck charms of the
     * characters add, and the item of at least the rarity the event promises. Empty when the boss won.
     */
    private Uni<Expedition> drawRaidChest(String publicKey, Expedition expedition) {
        if (expedition.completed() < RAID_FLOORS) {
            return Uni.createFrom().item(expedition.withLoot(List.of()));
        }
        List<Integer> loot = lootOf(expedition);
        Uni<Integer> lucky = expedition.itemCount() > 0 ? luckyItems(publicKey, expedition) : Uni.createFrom().item(0);
        return lucky.map(bonus -> {
            List<ItemInfo> chest = new ArrayList<>(items.roll(expedition.itemCount() + bonus, loot));
            if (expedition.minRarity() != null) {
                chest.add(items.rollAtLeast(loot, expedition.minRarity()));
            }
            return expedition.withLoot(List.copyOf(chest));
        });
    }

    /** A raid is one fight: one floor, whose chest is that of the raid. */
    static final int RAID_FLOORS = 1;
    /** The experience a character earns in a raid: that of so many floors of the level of the raid. */
    static final int RAID_XP_FLOORS = 10;

    /** Whether these numbers make a party: as many as asked, all different. */
    static boolean isParty(List<Integer> party, int size) {
        return party != null && party.size() == size && new HashSet<>(party).size() == size;
    }

    /**
     * Sends the expedition of the tutorial, for free (see {@link Tutorial}): Kentucky Johanes goes down 2 floors of the
     * first location of level 1, meets a barricade then a rat, and always brings back the same items. Whether the
     * player may still send it is checked by the caller (the step of its tutorial).
     */
    Uni<StartResult> startTutorial(String publicKey, String privateKey) {
        String location = rules.firstLocationAtLevel(1);
        if (location == null) {
            return Uni.createFrom().failure(new IllegalStateException("no location of level 1 for the tutorial"));
        }
        int character = Tutorial.CHARACTER;
        int floors = Tutorial.FLOORS;
        return startWith(publicKey, privateKey, character, () -> users.openSession(publicKey, privateKey)
                .flatMap(user -> {
                    if (user == null) {
                        return Uni.createFrom().item(StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false,
                                false));
                    }
                    return characters.fighterLocked(publicKey, character).flatMap(fighter -> {
                        ExpeditionRun run = ExpeditionRun.tutorial(fighter, rules.level(location), random);
                        String now = clock.instant().toString();
                        List<List<ItemInfo>> chests = Tutorial.chests(now);
                        List<ItemInfo> loot = chests.stream().flatMap(List::stream).toList();
                        Expedition expedition = timed(new Expedition(UUID.randomUUID().toString(), location, floors,
                                NO_RARITY, loot.size(), now, character, rules.xp(location, floors, NO_RARITY),
                                run.floorsCompleted(), 0, run.monstersFought()), run).withLoot(loot);
                        ExpeditionRun told = run.withChests(chests.stream().map(ItemService::bestRarity).toList());
                        return store.put(publicKey, expedition).replaceWith(new StartResult(SpendResult.Status.OK,
                                expedition, user.money(), false, false, told, false));
                    });
                }));
    }

    private Uni<StartResult> startWith(String publicKey, String privateKey, int character,
                                       Supplier<Uni<StartResult>> send) {
        return lock.withLock(publicKey, () -> store.list(publicKey).flatMap(underWay -> {
            if (busyCharacters(underWay).containsKey(character)) {
                // the credentials are still checked first, so a busy character tells nothing to a stranger
                return users.openSession(publicKey, privateKey).map(user -> user == null
                        ? StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false)
                        : StartResult.refused(SpendResult.Status.OK, user.money(), true, false));
            }
            return characters.ownsLocked(publicKey, character).flatMap(owned -> owned
                    ? send.get()
                    // same as above: only the user learns which characters it has
                    : users.openSession(publicKey, privateKey).map(user -> user == null
                            ? StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false)
                            : StartResult.refused(SpendResult.Status.OK, user.money(), false, true)));
        }));
    }

    private Uni<StartResult> send(String publicKey, String privateKey, String location, int difficulty,
                                  Integer caseId, int character) {
        Uni<Integer> dug = caseId == null ? Uni.createFrom().nullItem() : store.dugRarity(publicKey, location, caseId);
        return dug.flatMap(known -> {
            int rarity = known == null ? NO_RARITY : known;
            return users.spendLocked(publicKey, privateKey, rules.cost(location, difficulty)).flatMap(spent -> {
                if (spent.status() != SpendResult.Status.OK) {
                    return Uni.createFrom().item(StartResult.refused(spent.status(), spent.money(), false, false));
                }
                // the character fights as it is now: its equipment cannot change before it is back
                return characters.fighterLocked(publicKey, character).flatMap(fighter -> {
                    ExpeditionRun run = ExpeditionRun.plan(fighter, rules.level(location), difficulty, obstacles,
                            random);
                    Expedition expedition = timed(new Expedition(UUID.randomUUID().toString(), location,
                            difficulty, rarity, rules.itemCount(location, difficulty, rarity),
                            clock.instant().toString(), character,
                            ExpeditionRules.share(rules.xp(location, difficulty, rarity), run.floorsCompleted(),
                                    difficulty),
                            run.floorsCompleted(), run.bonusItems(), run.monstersFought()), run);
                    return drawChests(publicKey, expedition, run).flatMap(drawn -> store.put(publicKey, drawn.expedition())
                            .flatMap(v -> store.clearDug(publicKey, location))
                            .replaceWith(new StartResult(SpendResult.Status.OK, drawn.expedition(), spent.money(),
                                    false, false, drawn.run(), false)));
                });
            });
        });
    }

    /** The expedition, coming back when what happens on the way is over in the client. */
    private Expedition timed(Expedition expedition, ExpeditionRun run) {
        ExpeditionConfig.Timing timing = rules.timing();
        return expedition.withTiming(ExpeditionTiming.of(run, timing), timing.toleranceMs());
    }

    /**
     * Draws the items of the chests of the floors when the expedition is sent: the expedition keeps them until its
     * chest is opened, and the run only tells the best rarity of each chest. A floor's chest holds the share of the
     * items that floor adds (see {@link ExpeditionRules#share}) and what the skills of the character found there.
     * The chest of the last floor it finished also holds what its luck charms add, and the items its skills found on
     * the floor where it died; a character that died on the first floor brings back nothing.
     */
    private Uni<Drawn> drawChests(String publicKey, Expedition expedition, ExpeditionRun run) {
        int floors = expedition.difficulty();
        int completed = expedition.completed();
        List<Integer> loot = lootOf(expedition);
        // a character that comes back with nothing has no chest for its luck charms to fill
        Uni<Integer> lucky = expedition.itemsFound() > 0 && completed > 0 ? luckyItems(publicKey, expedition)
                : Uni.createFrom().item(0);
        return lucky.map(bonus -> {
            List<ItemInfo> all = new ArrayList<>();
            List<String> chests = new ArrayList<>();
            for (int floor = 1; floor <= completed; floor++) {
                int count = ExpeditionRules.share(expedition.itemCount(), floor, floors)
                        - ExpeditionRules.share(expedition.itemCount(), floor - 1, floors)
                        + run.floors().get(floor - 1).looted();
                if (floor == completed) {
                    count += bonus;
                    if (completed < run.floors().size()) {
                        count += run.floors().get(completed).looted();
                    }
                }
                List<ItemInfo> chest = new ArrayList<>(items.roll(count, loot));
                if (floor == floors && expedition.minRarity() != null) {
                    // the item the event promises to whoever reaches the end
                    chest.add(items.rollAtLeast(loot, expedition.minRarity()));
                }
                all.addAll(chest);
                chests.add(ItemService.bestRarity(chest));
            }
            return new Drawn(expedition.withLoot(List.copyOf(all)), run.withChests(chests));
        });
    }

    private record Drawn(Expedition expedition, ExpeditionRun run) {
    }

    /**
     * Gives the user the items of the expedition's chest, those drawn when it was sent (see {@link #drawChests}); the
     * expedition is removed, so a chest only opens once and its character is available again. The character earns
     * the experience points of the expedition.
     * An expedition sent before the chests were drawn has its items generated now, as they were then: each
     * "luck_charm" item worn by the character may add one, and a character that died on the way only brings back the
     * share of the floors it finished, of the items as of the experience: nothing at all on the first floor.
     * Refused ({@link OpenResult.Status#NOT_BACK}) before the fastest player could have finished the expedition
     * (see {@link ExpeditionTiming}).
     */
    Uni<OpenResult> open(String publicKey, String privateKey, String expeditionId) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(OpenResult.of(OpenResult.Status.UNAUTHORIZED));
            }
            return store.get(publicKey, expeditionId).flatMap(expedition -> {
                if (expedition == null) {
                    return Uni.createFrom().item(OpenResult.of(OpenResult.Status.NOT_FOUND));
                }
                if (!expedition.isBack(clock.instant())) {
                    return Uni.createFrom().item(new OpenResult(OpenResult.Status.NOT_BACK, List.of(), List.of(),
                            expedition, 0, 0, null));
                }
                return chestItems(publicKey, privateKey, expedition)
                        .flatMap(generated -> experience(publicKey, expedition)
                                .flatMap(xp -> reward(publicKey, expedition, user)
                                        .flatMap(rewarded -> store.remove(publicKey, expeditionId)
                                                .flatMap(v -> quests.addLocked(publicKey,
                                                        questAmounts(expedition, generated)))
                                                .replaceWith(new OpenResult(OpenResult.Status.OK, generated, xp,
                                                        expedition, expedition.gemsFound(), expedition.moneyFound(),
                                                        rewarded)))));
            });
        }));
    }

    /** The items the user receives from the expedition's chest, with their ids. */
    private Uni<List<ItemInfo>> chestItems(String publicKey, String privateKey, Expedition expedition) {
        if (expedition.loot() != null) {
            // an expedition sent by an older engine holds items with texts instead of keys
            return items.storeLocked(publicKey, privateKey, items.withKeys(Tutorial.upToDate(expedition.loot())));
        }
        int found = expedition.itemsFound();
        // a character that comes back with nothing has no chest for its luck charms to fill
        Uni<Integer> lucky = found > 0 ? luckyItems(publicKey, expedition) : Uni.createFrom().item(0);
        return lucky.flatMap(bonus -> items.generateLocked(publicKey, privateKey, found + bonus, lootOf(expedition)));
    }

    /** What an expedition counts for in the quests, once its chest is opened. */
    private static Map<Metric, Integer> questAmounts(Expedition expedition, List<ItemInfo> found) {
        Map<Metric, Integer> amounts = new EnumMap<>(Metric.class);
        amounts.put(Metric.EXPEDITIONS, 1);
        amounts.put(Metric.FLOORS, expedition.completed());
        amounts.put(Metric.CLEARS, expedition.completed() == expedition.difficulty() ? 1 : 0);
        amounts.put(Metric.MONSTERS, expedition.monsters() == null ? 0 : expedition.monsters());
        amounts.put(Metric.ITEMS, found.size());
        amounts.put(Metric.EQUIPMENT, (int) found.stream().filter(ItemInfo::equipable).count());
        return amounts;
    }

    /**
     * The rarity chances of the expedition's location: for an event, those of the location of the story of the same
     * level; the usual ones for a location that no longer exists.
     */
    private List<Integer> lootOf(Expedition expedition) {
        if (expedition.level() != null) {
            List<Integer> loot = rules.lootAtLevel(expedition.level());
            return loot == null ? STANDARD_LOOT : loot;
        }
        String location = rules.locationKey(expedition.location());
        return location == null ? STANDARD_LOOT : rules.loot(location);
    }

    /** Credits the gems and the money the expedition brings back (an event's); the user's balance afterwards. */
    private Uni<UserInfo> reward(String publicKey, Expedition expedition, UserInfo user) {
        int gems = expedition.gemsFound();
        int money = expedition.moneyFound();
        return gems == 0 && money == 0 ? Uni.createFrom().item(user) : users.credit(publicKey, money, gems, true);
    }

    /** The rarity chances of the items found outside an expedition (see ItemCatalog.Rarity#fromRoll(int)). */
    static final List<Integer> STANDARD_LOOT = List.of(650, 200, 140, 9, 1);

    /** How many items the luck charms of the expedition's character add to its chest. */
    private Uni<Integer> luckyItems(String publicKey, Expedition expedition) {
        List<Integer> party = expedition.party();
        if (party.isEmpty()) {
            return Uni.createFrom().item(0);
        }
        // one after the other: the draws of the luck charms follow the order of the party
        Uni<Integer> found = Uni.createFrom().item(0);
        for (int num : party) {
            found = found.flatMap(before -> characters.equippedLocked(publicKey, num).map(worn -> before + (int) worn
                    .stream()
                    .map(item -> Equipment.skill(item.stats(), Skill.Family.LUCK_CHARM))
                    .filter(charm -> charm != null && random.nextInt(100) < charm.value("chance"))
                    .count()));
        }
        return found;
    }

    /**
     * What the expedition brings to each of its characters, in the order of its party: nothing for a character the
     * user lost; an empty list when nobody led it. Each character of a raid earns the whole experience.
     */
    private Uni<List<XpGain>> experience(String publicKey, Expedition expedition) {
        List<Integer> party = expedition.party();
        if (party.isEmpty()) {
            return Uni.createFrom().item(List.of());
        }
        // an expedition sent before the levels existed has no points of its own
        int xp = expedition.xp() != null ? expedition.xp()
                : rules.xp(expedition.location(), expedition.difficulty(), expedition.rarity());
        Uni<List<XpGain>> gains = Uni.createFrom().item(List.of());
        for (int num : party) {
            gains = gains.flatMap(before -> characters.gainXpLocked(publicKey, num, xp).map(gain -> {
                List<XpGain> all = new ArrayList<>(before);
                if (gain != null) {
                    all.add(gain);
                }
                return all;
            }));
        }
        return gains;
    }

    /** The expedition under way of each busy character, by character number. */
    static Map<Integer, CharacterService.Busy> busyCharacters(List<Expedition> underWay) {
        Map<Integer, CharacterService.Busy> busy = new TreeMap<>();
        underWay.forEach(e -> e.party()
                .forEach(num -> busy.put(num, new CharacterService.Busy(e.id(), e.readyAt()))));
        return busy;
    }

    // ---- values

    /**
     * An expedition on its way: it only lives in Redis, until its chest is opened.
     * character is the number of the character leading it (null for an expedition sent before characters existed).
     * xp is what this character earns when the chest is opened (null for an expedition sent before the levels).
     * itemCount is the content of the chest of an expedition that goes to its end. floorsCompleted says how many
     * floors the character finished before it died, or all of them (null for an expedition sent before the fights:
     * all of them), and bonusItems what its skills add to the chest. monsters is how many monsters it fought
     * (null for an expedition sent before the quests): the quests count them when the chest is opened.
     * fastestAt is the earliest its chest can be opened, readyAt when it comes back by itself (ISO-8601, see
     * {@link ExpeditionTiming}); both null for an expedition sent before the durations, whose chest opens at once.
     */
    record Expedition(
            @JsonProperty("id") String id,
            @JsonProperty("location") String location,
            @JsonProperty("difficulty") int difficulty,
            @JsonProperty("rarity") int rarity,
            @JsonProperty("itemCount") int itemCount,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("character") Integer character,
            @JsonProperty("xp") Integer xp,
            @JsonProperty("floorsCompleted") Integer floorsCompleted,
            @JsonProperty("bonusItems") Integer bonusItems,
            @JsonProperty("monsters") Integer monsters,
            @JsonProperty("level") Integer level,
            @JsonProperty("gems") Integer gems,
            @JsonProperty("money") Integer money,
            @JsonProperty("loot") List<ItemInfo> loot,
            @JsonProperty("fastestAt") String fastestAt,
            @JsonProperty("readyAt") String readyAt,
            @JsonProperty("characters") List<Integer> characters,
            @JsonProperty("minRarity") String minRarity) {

        /**
         * An expedition to a location of the story. level, gems and money are only set for an event: its level
         * (a location of the story has its own), and what its chest gives besides the items. loot is what its
         * chests hold, drawn when it is sent, without ids (null for an expedition sent before the chests were drawn:
         * its items are generated when its chest is opened).
         */
        Expedition(String id, String location, int difficulty, int rarity, int itemCount, String createdAt,
                   Integer character, Integer xp, Integer floorsCompleted, Integer bonusItems, Integer monsters) {
            this(id, location, difficulty, rarity, itemCount, createdAt, character, xp, floorsCompleted, bonusItems,
                    monsters, null, null, null, null);
        }

        /** An expedition sent before the durations: its chest opens at once. */
        Expedition(String id, String location, int difficulty, int rarity, int itemCount, String createdAt,
                   Integer character, Integer xp, Integer floorsCompleted, Integer bonusItems, Integer monsters,
                   Integer level, Integer gems, Integer money, List<ItemInfo> loot) {
            this(id, location, difficulty, rarity, itemCount, createdAt, character, xp, floorsCompleted, bonusItems,
                    monsters, level, gems, money, loot, null, null, null, null);
        }

        /**
         * An expedition to an event: like above, with the item of at least minRarity its chest also holds when the
         * end is reached (null: none), and, for a raid, every character of its party (character is the first one).
         */
        Expedition(String id, String location, int difficulty, int rarity, int itemCount, String createdAt,
                   Integer character, Integer xp, Integer floorsCompleted, Integer bonusItems, Integer monsters,
                   Integer level, Integer gems, Integer money, List<Integer> characters, String minRarity) {
            this(id, location, difficulty, rarity, itemCount, createdAt, character, xp, floorsCompleted, bonusItems,
                    monsters, level, gems, money, null, null, null, characters, minRarity);
        }

        /** The same expedition, its chests holding these items. */
        Expedition withLoot(List<ItemInfo> loot) {
            return new Expedition(id, location, difficulty, rarity, itemCount, createdAt, character, xp,
                    floorsCompleted, bonusItems, monsters, level, gems, money, loot, fastestAt, readyAt, characters,
                    minRarity);
        }

        /** The same expedition, sent at createdAt and taking this time. */
        Expedition withTiming(ExpeditionTiming timing, int toleranceMs) {
            // to the millisecond: the client reads no finer
            Instant sent = Instant.parse(createdAt).truncatedTo(ChronoUnit.MILLIS);
            return new Expedition(id, location, difficulty, rarity, itemCount, createdAt, character, xp,
                    floorsCompleted, bonusItems, monsters, level, gems, money, loot,
                    sent.plusMillis(Math.max(0, timing.fastestMs() - toleranceMs)).toString(),
                    sent.plusMillis(timing.nominalMs()).toString(), characters, minRarity);
        }

        /**
         * Every character of the expedition: the party of a raid, otherwise its only character (none for an
         * expedition sent before the characters).
         */
        List<Integer> party() {
            if (characters != null && !characters.isEmpty()) {
                return characters;
            }
            return character == null ? List.of() : List.of(character);
        }

        /** Whether a party fought a boss: one expedition for several characters. */
        boolean raid() {
            return characters != null && !characters.isEmpty();
        }

        /** Whether the chest can be opened at this time: always for an expedition sent before the durations. */
        boolean isBack(Instant now) {
            return fastestAt == null || !now.isBefore(Instant.parse(fastestAt));
        }

        /** The gems the character brings back: the share of the floors it finished. */
        int gemsFound() {
            return gems == null ? 0 : ExpeditionRules.share(gems, completed(), difficulty);
        }

        /** The money the character brings back, likewise. */
        int moneyFound() {
            return money == null ? 0 : ExpeditionRules.share(money, completed(), difficulty);
        }

        /** How many floors the character finished. */
        int completed() {
            return floorsCompleted == null ? difficulty : Math.min(difficulty, Math.max(0, floorsCompleted));
        }

        /** The items the character brings back, before its luck charms. */
        int itemsFound() {
            return ExpeditionRules.share(itemCount, completed(), difficulty) + (bonusItems == null ? 0 : bonusItems);
        }
    }

    /**
     * Money is the balance afterwards (unchanged unless OK or when the case was already dug).
     * noCharacter: nothing was dug because every character is on an expedition.
     */
    record DigResult(SpendResult.Status status, int rarity, int money, boolean noCharacter) {

        static DigResult of(SpendResult.Status status, int rarity, int money) {
            return new DigResult(status, rarity, money, false);
        }
    }

    /**
     * Money is the balance afterwards (unchanged unless OK); the expedition is null unless it was sent.
     * characterBusy: nothing was sent because the character is already on an expedition.
     * unknownCharacter: nothing was sent because the user does not have this character.
     * run is what happens to the character on the way; null unless the expedition was sent.
     */
    record StartResult(SpendResult.Status status, Expedition expedition, int money, boolean characterBusy,
                       boolean unknownCharacter, ExpeditionRun run, boolean limitReached) {

        static StartResult refused(SpendResult.Status status, int money, boolean characterBusy,
                                   boolean unknownCharacter) {
            return new StartResult(status, null, money, characterBusy, unknownCharacter, null, false);
        }
    }

    /**
     * The departure of a raid: like that of an expedition (the expedition is null unless it left), with the boss its
     * party fights, the fight as the server played it, and the best rarity of its chest (null when empty).
     */
    record RaidStart(StartResult result, Boss boss, RaidCombat.Result fight, String chest) {

        static RaidStart refused(StartResult result) {
            return new RaidStart(result, null, null, null);
        }
    }

    /**
     * xps is what each character of the expedition earned, in the order of its party: one character, or the party
     * of a raid; empty when nobody led it.
     * expedition is the expedition whose chest was opened, or that is not back yet (NOT_BACK); null otherwise.
     */
    record OpenResult(Status status, List<ItemInfo> items, List<XpGain> xps, Expedition expedition, int gems,
                      int money, UserInfo balance) {

        enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_BACK }

        static OpenResult of(Status status) {
            return new OpenResult(status, List.of(), List.of(), null, 0, 0, null);
        }

        /** What the character leading the expedition earned (the first of a raid); null when nobody led it. */
        XpGain xp() {
            return xps == null || xps.isEmpty() ? null : xps.get(0);
        }
    }

    // ---- port, implemented by the Redis adapter

    interface Store {
        /** Null when the case was not dug. */
        Uni<Integer> dugRarity(String publicKey, String location, int caseId);

        Uni<Void> putDug(String publicKey, String location, int caseId, int rarity);

        /** Forgets every dug case of the location. */
        Uni<Void> clearDug(String publicKey, String location);

        /** Null when the user has no such expedition. */
        Uni<Expedition> get(String publicKey, String expeditionId);

        /** Every expedition of the user whose chest is not opened yet. */
        Uni<List<Expedition>> list(String publicKey);

        Uni<Void> put(String publicKey, Expedition expedition);

        Uni<Void> remove(String publicKey, String expeditionId);
    }
}
