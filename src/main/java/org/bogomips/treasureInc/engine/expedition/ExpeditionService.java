package org.bogomips.treasureInc.engine.expedition;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.story.StoryMap;
import org.bogomips.treasureInc.engine.story.StoryRules;
import org.bogomips.treasureInc.engine.story.StoryStore;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.SpendResult;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Digging the cases of a location, sending an expedition and opening its chest. Each runs under the user's lock.
 * What happens to the character on the way (obstacles, fights) is decided when the expedition is sent, see
 * {@link ExpeditionRun}.
 */
@ApplicationScoped
class ExpeditionService implements UserService.UnderWay {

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
    /**
     * The maps of the story mode; null in the tests that leave it out: an expedition of the story then needs no
     * case, and no map is kept.
     */
    private StoryRules story;
    private StoryStore maps;
    /** The experience bonus of the players; null in the tests that leave it out (no bonus, no potion). */
    private XpBoostService boosts;
    /** Chance, in per mille, that an expedition done to its end brings back a potion of experience. */
    private int potionChance;

    @Inject
    ExpeditionService(Store store, UserService users, ItemService items, UserService.Lock lock, ExpeditionRules rules,
                      CharacterService characters, ExpeditionConfig config, QuestTracker quests,
                      EventService events, StoryRules story, StoryStore maps, XpBoostService boosts,
                      @ConfigProperty(name = "engine.xp-boost.potion-chance", defaultValue = "20") int potionChance) {
        this(store, users, items, lock, rules, characters, config.obstacles(), RandomGenerator.getDefault(), quests);
        this.events = events;
        this.story = story;
        this.maps = maps;
        withXpBoosts(boosts, potionChance);
    }

    /**
     * The experience bonus this service applies, and the chance in per mille that an expedition done to its end
     * brings back a potion of experience (the tests).
     */
    ExpeditionService withXpBoosts(XpBoostService boosts, int potionChance) {
        if (potionChance < 0 || potionChance > 1000) {
            throw new IllegalArgumentException("engine.xp-boost.potion-chance must be from 0 to 1000 (per mille)");
        }
        this.boosts = boosts;
        this.potionChance = potionChance;
        return this;
    }

    /** The maps of the story mode this service keeps (the tests). */
    ExpeditionService withStory(StoryRules story, StoryStore maps) {
        this.story = story;
        this.maps = maps;
        return this;
    }

    /** Where the items of a chest come from, when it is not the case itself (see Expedition#origins). */
    static final String ORIGIN_SCOUT = "scout";
    static final String ORIGIN_CHARACTER = "character";
    static final String ORIGIN_TREASURE_MAP = "treasure_map";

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
                    return Uni.createFrom().item(new DigResult(SpendResult.Status.OK, NO_RARITY, user.money(), true,
                            null));
                }
                return storyRefusal(publicKey, user.id(), location, caseId, underWay).flatMap(refusal -> {
                    if (refusal != null) {
                        return Uni.createFrom().item(new DigResult(SpendResult.Status.OK, NO_RARITY, user.money(),
                                false, refusal));
                    }
                    return store.dugRarity(publicKey, location, caseId).flatMap(known -> known != null
                            ? Uni.createFrom().item(DigResult.of(SpendResult.Status.OK, known, user.money()))
                            : digNewCase(publicKey, privateKey, location, caseId, cost));
                });
            }));
        }));
    }

    /**
     * Why the case of the map of the location cannot be dug nor explored now: hidden by the fog, or explored by an
     * expedition under way; null when it can (and always without the story mode).
     */
    private Uni<Refusal> storyRefusal(String publicKey, int userId, String location, int caseId,
                                      List<Expedition> underWay) {
        if (story == null) {
            return Uni.createFrom().nullItem();
        }
        String region = story.regionOf(location);
        StoryMap.Layout layout = story.layout(region);
        return maps.get(publicKey, userId).map(atlas -> {
            if (!story.isUnlocked(region, atlas)) {
                return Refusal.LOCATION_CLOSED;
            }
            if (!layout.isValid(caseId)) {
                return Refusal.CASE_HIDDEN;
            }
            StoryMap.State state = atlas.map(layout);
            if (!state.isRevealed(caseId)) {
                return Refusal.CASE_HIDDEN;
            }
            return exploring(underWay, region).contains(caseId) ? Refusal.CASE_BUSY : null;
        });
    }

    /** The cases of the map of this region that an expedition under way explores. */
    static Set<Integer> exploring(List<Expedition> underWay, String region) {
        Set<Integer> cases = new TreeSet<>();
        underWay.stream().filter(e -> region.equals(e.region()) && e.caseId() != null)
                .forEach(e -> cases.add(e.caseId()));
        return cases;
    }

    /**
     * The map of the region of a location, for the player: its grid, what it discovered, the cases explored by an
     * expedition under way, and the rarity of the cases of this location dug since. Null on bad credentials;
     * {@link IllegalStateException} without the story mode.
     */
    Uni<MapView> map(String publicKey, String privateKey, String location) {
        if (story == null) {
            return Uni.createFrom().failure(new IllegalStateException("no story mode"));
        }
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().nullItem();
            }
            String region = story.regionOf(location);
            StoryMap.Layout layout = story.layout(region);
            return maps.get(publicKey, user.id()).flatMap(atlas -> store.list(publicKey)
                    .flatMap(underWay -> store.dugRarities(publicKey, location)
                            .map(dug -> new MapView(layout, atlas.map(layout), exploring(underWay, region), dug,
                                    story.isUnlocked(region, atlas), story.unlockAfter(region),
                                    story.unlockProgress(region, atlas), story.unlockCompleted()))));
        }));
    }

    /** The share, in percent, of the base items a case gives after so many passes (see StoryRules#lootPercent). */
    int lootPercent(int passes) {
        return story == null ? 100 : story.lootPercent(passes);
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
        return start(publicKey, privateKey, location, difficulty, caseId, character, null);
    }

    /**
     * Like above, with the story mode: the case is one of the map of the region of the location (see
     * {@link StoryRules#regionOf}), revealed and not explored by an expedition under way; it cannot be left out.
     * The base items of its chest are fewer for each expedition already done to its end there (see
     * {@link StoryRules#baseItems}); those its dug rarity adds (the scout) are not. A treasure map of the inventory
     * may go with it: used up now, it adds an item of its rarity to the chest of the last floor the character
     * finishes.
     *
     * @param treasureMap id of an item of the user's inventory that is a treasure map, or null
     */
    Uni<StartResult> start(String publicKey, String privateKey, String location, int difficulty, Integer caseId,
                           int character, Integer treasureMap) {
        return startWith(publicKey, privateKey, character,
                () -> send(publicKey, privateKey, location, difficulty, caseId, character, treasureMap));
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
                    return drawChests(publicKey, expedition, run).flatMap(drawn -> keep(publicKey, drawn.expedition(), drawn.run())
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
                            raidXp(rules.xpAtLevel(event.level(), RAID_XP_FLOORS, NO_RARITY)
                                    * Boss.xpPercent(event.boss()) / 100, fight, boss),
                            completed, 0, 1, event.level(), event.rewardGems(), event.rewardMoney(),
                            List.copyOf(party), event.rewardMinRarity());
                    ExpeditionConfig.Timing timing = rules.timing();
                    Expedition timed = expedition.withTiming(ExpeditionTiming.ofRaid(fight, timing),
                            timing.toleranceMs());
                    return drawRaidChest(publicKey, timed, Boss.loot(event.boss())).flatMap(drawn -> {
                        RaidStart raid = new RaidStart(new StartResult(SpendResult.Status.OK, drawn, user.money(),
                                false, false, null, false), boss, fight, ItemService.bestRarity(drawn.loot()));
                        return store.put(publicKey, drawn)
                                .flatMap(v -> store.putRun(publicKey, drawn.id(), raid.shown(timing)))
                                .flatMap(v -> events.countRun(publicKey, event.code()))
                                .replaceWith(raid);
                    });
                });
            });
        });
    }

    /**
     * The chest of a raid, drawn when the party leaves: the items of the event, those the luck charms of the
     * characters add, and the item of at least the rarity the event promises. Empty when the boss won.
     *
     * @param bossLoot the chances of each rarity in the chest of this boss (see {@link Boss#loot}); null: those of the
     *                 level of the raid
     */
    private Uni<Expedition> drawRaidChest(String publicKey, Expedition expedition, List<Integer> bossLoot) {
        if (expedition.completed() < RAID_FLOORS) {
            return Uni.createFrom().item(expedition.withLoot(List.of()));
        }
        List<Integer> loot = bossLoot == null ? lootOf(expedition) : bossLoot;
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
    /**
     * The experience a character earns in a raid: that of so many floors of the level of the raid, times
     * {@link Boss#xpPercent} of its boss.
     */
    static final int RAID_XP_FLOORS = 10;
    /** The most a character earns when the boss won, in percent of the experience of a victory. */
    static final int RAID_LOST_XP_PERCENT = 50;

    /**
     * The experience a fight earns, out of that of a victory: a party that lost still learns from it, in proportion to
     * the life it took from the boss, up to {@link #RAID_LOST_XP_PERCENT} %. Hurrying to lose thus earns nearly nothing.
     */
    static int raidXp(int full, RaidCombat.Result fight, Boss boss) {
        if (fight.win()) {
            return full;
        }
        long taken = boss.hp() - fight.bossHp();
        return (int) (full * taken * RAID_LOST_XP_PERCENT / (100L * boss.hp()));
    }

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
                        Expedition sent = timed(new Expedition(UUID.randomUUID().toString(), location, floors,
                                NO_RARITY, loot.size(), now, character, rules.xp(location, floors, NO_RARITY),
                                run.floorsCompleted(), 0, run.monstersFought()), run).withLoot(loot);
                        // the expedition of the tutorial explores the village: done, it reveals the cases around
                        StoryMap.Layout layout = story == null ? null : story.layout(story.regionOf(location));
                        Expedition expedition = layout == null ? sent
                                : sent.withStory(layout.region(), layout.village(), 0, null);
                        Uni<Void> forget = layout == null ? Uni.createFrom().voidItem()
                                : store.clearDug(publicKey, location, layout.village());
                        ExpeditionRun told = run.withChests(chests.stream().map(ItemService::bestRarity).toList());
                        return keep(publicKey, expedition, told).flatMap(v -> forget)
                                .replaceWith(new StartResult(SpendResult.Status.OK, expedition, user.money(), false,
                                        false, told, false));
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
                                  Integer caseId, int character, Integer treasureMap) {
        if (story == null) {
            return sendTo(publicKey, privateKey, location, difficulty, caseId, character, null);
        }
        return users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(StartResult.refused(SpendResult.Status.UNAUTHORIZED, 0, false, false));
            }
            if (caseId == null) {
                return Uni.createFrom().item(StartResult.refused(user.money(), Refusal.CASE_REQUIRED));
            }
            return store.list(publicKey).flatMap(underWay -> storyRefusal(publicKey, user.id(), location, caseId,
                    underWay).flatMap(refusal -> {
                if (refusal != null) {
                    return Uni.createFrom().item(StartResult.refused(user.money(), refusal));
                }
                Uni<ItemInfo> map = treasureMap == null ? Uni.createFrom().nullItem()
                        : items.findLocked(publicKey, treasureMap);
                return map.flatMap(found -> {
                    if (treasureMap != null && !TreasureMaps.isMap(found)) {
                        return Uni.createFrom().item(StartResult.refused(user.money(), Refusal.MAP_NOT_FOUND));
                    }
                    String region = story.regionOf(location);
                    return maps.map(publicKey, user.id(), story.layout(region)).flatMap(state -> sendTo(publicKey,
                            privateKey, location, difficulty, caseId, character,
                            new StoryPlan(user.id(), region, state.passes(caseId), found)));
                });
            }));
        });
    }

    /** What the story mode adds to an expedition: its case was done so many times, a treasure map may go with it. */
    private record StoryPlan(int userId, String region, int passes, ItemInfo treasureMap) {
    }

    private Uni<StartResult> sendTo(String publicKey, String privateKey, String location, int difficulty,
                                    Integer caseId, int character, StoryPlan plan) {
        Uni<Integer> dug = caseId == null ? Uni.createFrom().nullItem() : store.dugRarity(publicKey, location, caseId);
        return dug.flatMap(known -> {
            int rarity = known == null ? NO_RARITY : known;
            return users.spendLocked(publicKey, privateKey, rules.cost(location, difficulty)).flatMap(spent -> {
                if (spent.status() != SpendResult.Status.OK) {
                    return Uni.createFrom().item(StartResult.refused(spent.status(), spent.money(), false, false));
                }
                // the map is used up once the expedition is paid for
                Uni<ItemInfo> used = plan == null || plan.treasureMap() == null ? Uni.createFrom().nullItem()
                        : items.takeLocked(publicKey, plan.userId(), plan.treasureMap().id());
                // the character fights as it is now: its equipment cannot change before it is back
                return used.flatMap(map -> characters.fighterLocked(publicKey, character).flatMap(fighter -> {
                    ExpeditionRun run = ExpeditionRun.plan(fighter, rules.level(location), difficulty, obstacles,
                            random);
                    int count = rules.itemCount(location, difficulty, rarity);
                    int scout = 0;
                    if (plan != null) {
                        // the scout's items are those its rarity adds: a case done again does not make them fewer
                        int plain = rules.itemCount(location, difficulty, NO_RARITY);
                        scout = count - plain;
                        count = story.baseItems(plain, plan.passes()) + scout;
                    }
                    Expedition expedition = timed(new Expedition(UUID.randomUUID().toString(), location,
                            difficulty, rarity, count, clock.instant().toString(), character,
                            ExpeditionRules.share(rules.xp(location, difficulty, rarity), run.floorsCompleted(),
                                    difficulty),
                            run.floorsCompleted(), run.bonusItems(), run.monstersFought()), run);
                    if (plan != null) {
                        expedition = expedition.withStory(plan.region(), caseId, scout,
                                map == null ? null : map.rarity());
                    }
                    // the case may be dug again for the next expedition: the scout goes with this one
                    Uni<Void> forget = caseId == null ? Uni.createFrom().voidItem()
                            : store.clearDug(publicKey, location, caseId);
                    return drawChests(publicKey, expedition, run).flatMap(drawn -> keep(publicKey, drawn.expedition(), drawn.run())
                            .flatMap(v -> forget)
                            .replaceWith(new StartResult(SpendResult.Status.OK, drawn.expedition(), spent.money(),
                                    false, false, drawn.run(), false)));
                }));
            });
        });
    }

    /** Stores an expedition that leaves, with what happens on its way: the client shows it again after a restart. */
    private Uni<Void> keep(String publicKey, Expedition expedition, ExpeditionRun run) {
        return store.put(publicKey, expedition)
                .flatMap(v -> store.putRun(publicKey, expedition.id(), shown(run, rules.timing())));
    }

    /** What the client plays of an expedition besides {@link Expedition#toMap}: its run, and how its character walks. */
    static Map<String, Object> shown(ExpeditionRun run, ExpeditionConfig.Timing timing) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("run", run.toMap());
        m.put("timing", Map.of("walkMs", timing.walkMs(), "maxBoost", timing.maxBoost()));
        m.put("floorsMs", ExpeditionTiming.floors(run, timing));
        return m;
    }

    /**
     * The expeditions whose chest is not opened yet, as the reply to their departure told them (without the money).
     * An expedition sent by an engine that did not keep what happens on the way is left out: the client only waits
     * for its chest. Read without the lock, after the credentials were checked by the caller.
     */
    @Override
    public Uni<List<Map<String, Object>>> underWay(String publicKey) {
        return store.list(publicKey).flatMap(left -> left.isEmpty() ? Uni.createFrom().item(List.of())
                : store.runs(publicKey).map(runs -> {
                    List<Map<String, Object>> all = new ArrayList<>();
                    for (Expedition expedition : left) {
                        Map<String, Object> shown = runs.get(expedition.id());
                        if (shown != null) {
                            Map<String, Object> m = expedition.toMap();
                            m.putAll(shown);
                            all.add(m);
                        }
                    }
                    return all;
                }));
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
        int scout = expedition.scoutItems() == null ? 0 : Math.max(0, expedition.scoutItems());
        int base = Math.max(0, expedition.itemCount() - scout);
        return lucky.map(bonus -> {
            List<ItemInfo> all = new ArrayList<>();
            List<String> origins = new ArrayList<>();
            List<String> chests = new ArrayList<>();
            for (int floor = 1; floor <= completed; floor++) {
                List<ItemInfo> chest = new ArrayList<>();
                add(chest, origins, items.roll(floorShare(base, floor, floors), loot), null);
                add(chest, origins, items.roll(floorShare(scout, floor, floors), loot), ORIGIN_SCOUT);
                // what the skills and the luck charms of the character found
                int found = run.floors().get(floor - 1).looted();
                if (floor == completed) {
                    found += bonus;
                    if (completed < run.floors().size()) {
                        found += run.floors().get(completed).looted();
                    }
                }
                add(chest, origins, items.roll(found, loot), ORIGIN_CHARACTER);
                if (floor == completed && expedition.treasureMap() != null) {
                    add(chest, origins, List.of(items.rollExactly(expedition.treasureMap())), ORIGIN_TREASURE_MAP);
                }
                if (floor == floors && expedition.minRarity() != null) {
                    // the item the event promises to whoever reaches the end
                    add(chest, origins, List.of(items.rollAtLeast(loot, expedition.minRarity())), null);
                }
                if (floor == floors && boosts != null && potionChance > 0 && random.nextInt(1000) < potionChance) {
                    // an expedition done to its end may bring back a potion of experience
                    add(chest, origins, List.of(XpPotion.of(clock.instant().toString())), null);
                }
                if (floor == floors && story != null && expedition.storyCase()) {
                    // an expedition of the story done to its end may bring back a treasure map
                    String drop = story.treasureMapDrop(random);
                    if (drop != null) {
                        add(chest, origins, List.of(TreasureMaps.of(drop, clock.instant().toString())), null);
                    }
                }
                all.addAll(chest);
                chests.add(ItemService.bestRarity(chest));
            }
            boolean bonuses = origins.stream().anyMatch(Objects::nonNull);
            return new Drawn(expedition.withLoot(List.copyOf(all), bonuses ? origins : null), run.withChests(chests));
        });
    }

    /** The items of a full amount the chest of this floor holds: what this floor adds to the share. */
    private static int floorShare(int full, int floor, int floors) {
        return ExpeditionRules.share(full, floor, floors) - ExpeditionRules.share(full, floor - 1, floors);
    }

    /** Adds these items to the chest, and where each comes from (null: the case itself) to the origins. */
    private static void add(List<ItemInfo> chest, List<String> origins, List<ItemInfo> found, String origin) {
        chest.addAll(found);
        found.forEach(item -> origins.add(origin));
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
                                        .flatMap(rewarded -> explored(publicKey, user.id(), expedition)
                                                .flatMap(explored -> store.remove(publicKey, expeditionId)
                                                        .flatMap(v -> quests.addLocked(publicKey,
                                                                questAmounts(expedition, generated)))
                                                        .replaceWith(new OpenResult(OpenResult.Status.OK, generated,
                                                                xp, expedition, expedition.gemsFound(),
                                                                expedition.moneyFound(), rewarded, explored))))));
            });
        }));
    }

    /**
     * What the expedition did to the map of its case, once its chest is opened: done to its end (every floor, the
     * character still standing), the case counts one more pass and reveals its neighbours. Null for an expedition
     * outside the story mode.
     */
    private Uni<Explored> explored(String publicKey, int userId, Expedition expedition) {
        StoryMap.Layout layout = story == null || !expedition.storyCase() ? null : story.layout(expedition.region());
        if (layout == null || !layout.isValid(expedition.caseId())) {
            return Uni.createFrom().nullItem();
        }
        int caseId = expedition.caseId();
        return maps.get(publicKey, userId).flatMap(atlas -> {
            StoryMap.State state = atlas.map(layout);
            if (expedition.completed() < expedition.difficulty()) {
                return Uni.createFrom().item(new Explored(layout.region(), caseId, false, List.of(),
                        state.passes(caseId)));
            }
            StoryMap.Completion done = state.complete(layout, caseId);
            boolean isNew = story.countsAsNew(layout.region(), caseId, atlas);
            return maps.save(publicKey, userId, layout.region(), done.state())
                    .flatMap(v -> users.markDirty(publicKey))
                    .flatMap(v -> !isNew ? Uni.createFrom().voidItem()
                            : quests.addLocked(publicKey, Map.of(Metric.NEW_CASES, 1)))
                    .replaceWith(new Explored(layout.region(), caseId, true, done.revealed(),
                            done.state().passes(caseId)));
        });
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
        amounts.put(Metric.RAIDS, expedition.raid() ? 1 : 0);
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
                    .filter(charm -> charm != null && random.nextInt(100) < charm.itemValue("chance"))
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
        int base = expedition.xp() != null ? expedition.xp()
                : rules.xp(expedition.location(), expedition.difficulty(), expedition.rarity());
        // the experience bonus of the player when the chest is opened
        Uni<Integer> boosted = boosts == null ? Uni.createFrom().item(base) : boosts.boostedLocked(publicKey, base);
        return boosted.flatMap(xp -> {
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
        });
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
     * <p>
     * The story mode: region and caseId are the case of the map it explores (null outside the story, and for an
     * expedition sent before the maps); scoutItems how many of itemCount the dug rarity of the case adds (the
     * scout); treasureMap the rarity of the treasure map that went with it, or null. origins tells, for each item of
     * loot in its order, where it comes from: null for the case itself, {@link #ORIGIN_SCOUT},
     * {@link #ORIGIN_CHARACTER} (its skills and luck charms) or {@link #ORIGIN_TREASURE_MAP}; null when every item
     * comes from the case.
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
            @JsonProperty("minRarity") String minRarity,
            @JsonProperty("region") String region,
            @JsonProperty("case") Integer caseId,
            @JsonProperty("scoutItems") Integer scoutItems,
            @JsonProperty("treasureMap") String treasureMap,
            @JsonProperty("origins") List<String> origins) {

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

        /** An expedition sent before the story mode. */
        Expedition(String id, String location, int difficulty, int rarity, int itemCount, String createdAt,
                   Integer character, Integer xp, Integer floorsCompleted, Integer bonusItems, Integer monsters,
                   Integer level, Integer gems, Integer money, List<ItemInfo> loot, String fastestAt, String readyAt,
                   List<Integer> characters, String minRarity) {
            this(id, location, difficulty, rarity, itemCount, createdAt, character, xp, floorsCompleted, bonusItems,
                    monsters, level, gems, money, loot, fastestAt, readyAt, characters, minRarity, null, null, null,
                    null, null);
        }

        /** The same expedition, its chests holding these items, all from the case. */
        Expedition withLoot(List<ItemInfo> loot) {
            return withLoot(loot, null);
        }

        /** The same expedition, its chests holding these items, coming from there (see origins). */
        Expedition withLoot(List<ItemInfo> loot, List<String> origins) {
            return new Expedition(id, location, difficulty, rarity, itemCount, createdAt, character, xp,
                    floorsCompleted, bonusItems, monsters, level, gems, money, loot, fastestAt, readyAt, characters,
                    minRarity, region, caseId, scoutItems, treasureMap,
                    origins == null ? null : java.util.Collections.unmodifiableList(new ArrayList<>(origins)));
        }

        /** The same expedition, exploring this case of the map of this region, with these bonuses. */
        Expedition withStory(String region, int caseId, int scoutItems, String treasureMap) {
            return new Expedition(id, location, difficulty, rarity, itemCount, createdAt, character, xp,
                    floorsCompleted, bonusItems, monsters, level, gems, money, loot, fastestAt, readyAt, characters,
                    minRarity, region, caseId, scoutItems, treasureMap, origins);
        }

        /** The same expedition, sent at createdAt and taking this time. */
        Expedition withTiming(ExpeditionTiming timing, int toleranceMs) {
            // to the millisecond: the client reads no finer
            Instant sent = Instant.parse(createdAt).truncatedTo(ChronoUnit.MILLIS);
            return new Expedition(id, location, difficulty, rarity, itemCount, createdAt, character, xp,
                    floorsCompleted, bonusItems, monsters, level, gems, money, loot,
                    sent.plusMillis(Math.max(0, timing.fastestMs() - toleranceMs)).toString(),
                    sent.plusMillis(timing.nominalMs()).toString(), characters, minRarity, region, caseId,
                    scoutItems, treasureMap, origins);
        }

        /**
         * What the client is told of it when it leaves, and again when the player logs in: nothing of its chest but
         * the number of its items. The level is that of an event, null for a location of the story.
         */
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("expeditionId", id);
            m.put("character", character);
            m.put("characters", party());
            m.put("itemCount", raid() ? (loot == null ? 0 : loot.size()) : itemCount);
            m.put("xp", xp);
            m.put("floors", difficulty);
            m.put("readyAt", readyAt);
            m.put("fastestAt", fastestAt);
            m.put("location", location);
            m.put("level", level);
            // the story mode: the case explored, and the treasure map that went with it (null: none)
            m.put("region", region);
            m.put("case", caseId);
            m.put("treasureMap", treasureMap);
            return m;
        }

        /** Whether it explores a case of a map of the story. */
        boolean storyCase() {
            return region != null && caseId != null;
        }

        /** Where the item of the loot at this index comes from (see origins); null for the case itself. */
        String origin(int index) {
            return origins == null || index < 0 || index >= origins.size() ? null : origins.get(index);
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

    /** Why the story mode refuses to dig a case or to send an expedition there. */
    enum Refusal {
        /** An expedition of the story needs a case (400). */
        CASE_REQUIRED,
        /** The case is still under the fog (403). */
        CASE_HIDDEN,
        /** An expedition under way explores the case (409). */
        CASE_BUSY,
        /** The treasure map is not an item of the inventory, or not a treasure map (404). */
        MAP_NOT_FOUND,
        /** The region of the location is still locked: not enough cases completed in the one before (403). */
        LOCATION_CLOSED
    }

    /**
     * Money is the balance afterwards (unchanged unless OK or when the case was already dug).
     * noCharacter: nothing was dug because every character is on an expedition.
     * refusal: nothing was dug because of the map of the story; null otherwise.
     */
    record DigResult(SpendResult.Status status, int rarity, int money, boolean noCharacter, Refusal refusal) {

        static DigResult of(SpendResult.Status status, int rarity, int money) {
            return new DigResult(status, rarity, money, false, null);
        }
    }

    /**
     * Money is the balance afterwards (unchanged unless OK); the expedition is null unless it was sent.
     * characterBusy: nothing was sent because the character is already on an expedition.
     * unknownCharacter: nothing was sent because the user does not have this character.
     * run is what happens to the character on the way; null unless the expedition was sent.
     * refusal: nothing was sent because of the map of the story or of the treasure map; null otherwise.
     */
    record StartResult(SpendResult.Status status, Expedition expedition, int money, boolean characterBusy,
                       boolean unknownCharacter, ExpeditionRun run, boolean limitReached, Refusal refusal) {

        StartResult(SpendResult.Status status, Expedition expedition, int money, boolean characterBusy,
                    boolean unknownCharacter, ExpeditionRun run, boolean limitReached) {
            this(status, expedition, money, characterBusy, unknownCharacter, run, limitReached, null);
        }

        static StartResult refused(SpendResult.Status status, int money, boolean characterBusy,
                                   boolean unknownCharacter) {
            return new StartResult(status, null, money, characterBusy, unknownCharacter, null, false);
        }

        static StartResult refused(int money, Refusal refusal) {
            return new StartResult(SpendResult.Status.OK, null, money, false, false, null, false, refusal);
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

        /** What the client plays of the raid besides {@link Expedition#toMap}: its fight, and how long it is shown. */
        Map<String, Object> shown(ExpeditionConfig.Timing timing) {
            List<Integer> party = result.expedition().party();
            Map<String, Object> raid = new LinkedHashMap<>();
            raid.put("boss", boss.toMap());
            List<Map<String, Object>> heroes = new ArrayList<>();
            for (int i = 0; i < party.size(); i++) {
                Map<String, Object> hero = new LinkedHashMap<>();
                hero.put("character", party.get(i));
                hero.putAll(fight.party().get(i).toMap());
                heroes.add(hero);
            }
            raid.put("party", heroes);
            Map<String, Object> played = fight.toMap();
            played.remove("party");
            raid.putAll(played);
            // the best rarity of the chest, null when it is empty: all the client knows of it before it is opened
            raid.put("chest", chest);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("raid", raid);
            m.put("timing", Map.of("introMs", ExpeditionTiming.RAID_INTRO_MS,
                    "endMs", fight.win() ? ExpeditionTiming.RAID_END_MS : timing.deathMs()));
            m.put("floorsMs", List.of(ExpeditionTiming.ofRaid(fight, timing).nominalMs()));
            return m;
        }
    }

    /**
     * What an expedition of the story did to its case, once its chest is opened: done to its end (completed), it
     * revealed these cases, hidden until then; passes is how many expeditions were done to their end there now.
     */
    record Explored(String region, int caseId, boolean completed, List<Integer> revealed, int passes) {

        Map<String, Object> toMap() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("region", region);
            m.put("case", caseId);
            m.put("completed", completed);
            m.put("revealed", revealed);
            m.put("passes", passes);
            return m;
        }
    }

    /**
     * The map of a region for a player (see {@link #map}): what it discovered, the cases an expedition under way
     * explores, the dug rarity of the cases of the location, by case, and whether the region is unlocked: unlockAfter
     * is the region before it (null: none), of which unlockProgress cases out of unlockCompleted are finished.
     */
    record MapView(StoryMap.Layout layout, StoryMap.State state, Set<Integer> exploring, Map<Integer, Integer> dug,
                   boolean unlocked, String unlockAfter, int unlockProgress, int unlockCompleted) {
    }

    /**
     * xps is what each character of the expedition earned, in the order of its party: one character, or the party
     * of a raid; empty when nobody led it.
     * expedition is the expedition whose chest was opened, or that is not back yet (NOT_BACK); null otherwise.
     * explored is what it did to the map of the story; null outside the story mode.
     */
    record OpenResult(Status status, List<ItemInfo> items, List<XpGain> xps, Expedition expedition, int gems,
                      int money, UserInfo balance, Explored explored) {

        enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_BACK }

        OpenResult(Status status, List<ItemInfo> items, List<XpGain> xps, Expedition expedition, int gems,
                   int money, UserInfo balance) {
            this(status, items, xps, expedition, gems, money, balance, null);
        }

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

        /** The rarity of every dug case of the location, by case. */
        Uni<Map<Integer, Integer>> dugRarities(String publicKey, String location);

        Uni<Void> putDug(String publicKey, String location, int caseId, int rarity);

        /** Forgets a dug case of the location: an expedition was sent there. */
        Uni<Void> clearDug(String publicKey, String location, int caseId);

        /** Null when the user has no such expedition. */
        Uni<Expedition> get(String publicKey, String expeditionId);

        /** Every expedition of the user whose chest is not opened yet. */
        Uni<List<Expedition>> list(String publicKey);

        Uni<Void> put(String publicKey, Expedition expedition);

        /** Forgets the expedition and what the client shows of it. */
        Uni<Void> remove(String publicKey, String expeditionId);

        /** Keeps what the client shows of an expedition (see {@link #shown} and {@link RaidStart#shown}). */
        Uni<Void> putRun(String publicKey, String expeditionId, Map<String, Object> shown);

        /** What the client shows of the expeditions of the user, by id; none for those of an older engine. */
        Uni<Map<String, Map<String, Object>>> runs(String publicKey);
    }
}
