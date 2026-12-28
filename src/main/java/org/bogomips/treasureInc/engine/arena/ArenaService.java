package org.bogomips.treasureInc.engine.arena;

import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Opponent;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Draw;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Entry;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Fight;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Outcome;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Place;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Chosen;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Member;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CharacterService.Contender;
import org.bogomips.treasureInc.engine.combat.ArenaCombat;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.bogomips.treasureInc.engine.journal.JournalFacts;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.user.NicknameService;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * The arena: teams of five characters fight those of other players, who need not be there. A player enrols one team for
 * the week, which attacks and defends itself; its victories bring points, the points of the week chests, and its rank a
 * prize on Monday. Nobody ever loses anything.
 * <p>
 * The power of a team stays in the engine: neither a reply nor a log says it, for any team.
 */
@ApplicationScoped
public class ArenaService implements UserService.AtLogin, JournalFacts {

    private static final Logger LOG = Logger.getLogger(ArenaService.class);
    static final int MAX_SKILLS = 2;

    private final ArenaStore store;
    private final CharacterService characters;
    private final UserService users;
    private final UserService.Lock lock;
    private final ItemService items;
    private final NicknameService nicknames;
    private final ArenaConfig config;
    private final Worker worker;
    private final TrainingLimit trainings;
    private final Clock clock;
    private final RandomGenerator random;
    private final ArenaMatchmaker matchmaker;
    private final ArenaPrizes prizes;
    private final QuestTracker quests;

    /** @param zone the time zone whose midnight starts a day, and a week on Monday: that of the quests and of the shop */
    @Inject
    ArenaService(ArenaStore store, CharacterService characters, UserService users, UserService.Lock lock,
                 ItemService items, NicknameService nicknames, ArenaConfig config, Worker worker,
                 TrainingLimit trainings, QuestTracker quests,
                 @ConfigProperty(name = "engine.quests.zone", defaultValue = "Europe/Paris") String zone) {
        this(store, characters, users, lock, items, nicknames, config, worker, trainings,
                Clock.system(ZoneId.of(zone)), new SecureRandom(), quests);
    }

    ArenaService(ArenaStore store, CharacterService characters, UserService users, UserService.Lock lock,
                 ItemService items, NicknameService nicknames, ArenaConfig config, Worker worker,
                 TrainingLimit trainings, Clock clock, RandomGenerator random) {
        this(store, characters, users, lock, items, nicknames, config, worker, trainings, clock, random,
                QuestTracker.NONE);
    }

    ArenaService(ArenaStore store, CharacterService characters, UserService users, UserService.Lock lock,
                 ItemService items, NicknameService nicknames, ArenaConfig config, Worker worker,
                 TrainingLimit trainings, Clock clock, RandomGenerator random, QuestTracker quests) {
        check(config);
        this.quests = quests;
        this.store = store;
        this.characters = characters;
        this.users = users;
        this.lock = lock;
        this.items = items;
        this.nicknames = nicknames;
        this.config = config;
        this.worker = worker;
        this.trainings = trainings;
        this.clock = clock;
        this.random = random;
        this.matchmaker = new ArenaMatchmaker(config);
        this.prizes = new ArenaPrizes(config);
    }

    boolean open() {
        return config.enabled();
    }

    ArenaConfig config() {
        return config;
    }

    ArenaPrizes prizes() {
        return prizes;
    }

    // ---- the arena of a player

    /** What the player sees when it enters: its opponents are looked for if need be. */
    Uni<Result<View>> view(String publicKey, String privateKey) {
        return asUser(publicKey, privateKey, user -> viewLocked(user).map(Result::ok));
    }

    /**
     * Enrols a team until Monday: these characters, the two in front first, with these skills. Refused when the player
     * already chose its team this week, or attacked with that of the week before.
     */
    Uni<Result<View>> enrol(String publicKey, String privateKey, List<Choice> choices) {
        return asUser(publicKey, privateKey, user -> characters.contendersLocked(publicKey).flatMap(contenders -> {
            ArenaTeam team = team(choices, contenders);
            if (team == null) {
                return refused(Status.INVALID_TEAM);
            }
            return store.enrol(user.id(), week(), team, team.power()).flatMap(done -> done
                    // the other players see its nickname from now on: it has one, even if it never logged in since
                    ? nicknames.current(user.id())
                            .flatMap(name -> quests.addLocked(publicKey, Map.of(Metric.ARENA_TEAMS, 1)))
                            .flatMap(name -> viewLocked(user)).map(Result::ok)
                    : refused(Status.LOCKED));
        }));
    }

    private Uni<View> viewLocked(UserInfo user) {
        LocalDate week = week();
        LocalDate day = today();
        return entry(user).flatMap(entry -> store.score(user.id(), week)
                .flatMap(score -> store.place(user.id(), week, config.ranking().minAttacks())
                        .flatMap(place -> store.unseen(user.id())
                                .flatMap(unseen -> opponents(user.id(), entry, score, day)
                                        .map(draw -> new View(entry == null ? null : entry.team(),
                                                locked(entry, score, week),
                                                score, Math.max(0, config.attacksPerDay() - score.attacksOn(day)),
                                                place, unseen, draw, secondsTo(week.plusWeeks(1)),
                                                secondsTo(day.plusDays(1))))))));
    }

    /** The team of the player with its stats of today; null when it has none. */
    private Uni<Entry> entry(UserInfo user) {
        return store.team(user.id()).flatMap(entry -> entry == null ? Uni.createFrom().<Entry>nullItem()
                : characters.contendersLocked(user.publicKey()).flatMap(contenders -> {
            ArenaTeam now = entry.team().refreshed(contenders);
            return now.equals(entry.team()) ? Uni.createFrom().item(entry)
                    : store.refresh(user.id(), now, now.power()).replaceWith(new Entry(now, entry.week()));
        }));
    }

    /** Those of today, found now when there are none or when one of them was attacked. */
    private Uni<Draw> opponents(int userId, Entry entry, ArenaScore score, LocalDate day) {
        if (entry == null || score.attacksOn(day) >= config.attacksPerDay()) {
            return Uni.createFrom().nullItem();
        }
        return store.draw(userId).flatMap(last -> {
            if (last != null && !last.used() && day.equals(last.day())) {
                return Uni.createFrom().item(last);
            }
            Set<Integer> before = last == null ? Set.of() : last.opponents().stream().map(Opponent::userId)
                    .filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
            double power = entry.team().power();
            double margin = config.matching().powerPercent() / 100.0;
            long seed = random.nextLong();
            return store.candidates(userId, power * (1 - margin), power * (1 + margin), config.matching().candidates())
                    .flatMap(found -> worker.run(() -> matchmaker.opponents(entry.team(), found, before, seed)))
                    .map(found -> new Draw(UUID.randomUUID().toString(), day, false, found))
                    .flatMap(draw -> store.saveDraw(userId, draw).replaceWith(draw));
        });
    }

    /** One of the opponents proposed today, with its skills. */
    Uni<Result<Opponent>> opponent(String publicKey, String privateKey, String token) {
        return asUser(publicKey, privateKey, user -> store.draw(user.id()).map(draw -> {
            Opponent opponent = find(draw, token);
            return opponent == null ? Result.<Opponent>refused(Status.STALE) : Result.ok(opponent);
        }));
    }

    /** The opaque name of an opponent for the client: nothing in it says who it is. */
    static String token(Draw draw, Opponent opponent) {
        return draw.id() + "." + opponent.level().ordinal();
    }

    private Opponent find(Draw draw, String token) {
        return draw == null || draw.used() || !today().equals(draw.day()) ? null
                : draw.opponents().stream().filter(o -> token(draw, o).equals(token)).findFirst().orElse(null);
    }

    // ---- the fights

    /**
     * Attacks an opponent. The same request received twice (an impatient finger, a network that failed after the fight)
     * gives the same fight again, and counts once.
     */
    Uni<Result<Attack>> attack(String publicKey, String privateKey, String token) {
        return asUser(publicKey, privateKey, user -> store.fight(token).flatMap(done -> {
            if (done != null) {
                return done.attackerId() == user.id() ? told(user, done, null).map(Result::ok) : refused(Status.STALE);
            }
            return entry(user).flatMap(entry -> store.draw(user.id()).flatMap(draw -> {
                Opponent opponent = entry == null ? null : find(draw, token);
                if (opponent == null) {
                    return refused(Status.STALE);
                }
                return fight(user, entry.team(), draw, opponent, token);
            }));
        }));
    }

    private Uni<Result<Attack>> fight(UserInfo user, ArenaTeam team, Draw draw, Opponent opponent, String token) {
        LocalDate week = week();
        long seed = random.nextLong();
        return store.place(user.id(), week, config.ranking().minAttacks())
                .flatMap(before -> worker.run(() -> play(team, opponent.team(), seed)).flatMap(result -> {
                    Fight fight = new Fight(token, user.id(), opponent.userId(), week, clock.instant(),
                            opponent.level(), result.win(),
                            result.win() ? config.levels().get(opponent.level().id()).points() : 0,
                            result.win() || opponent.userId() == null ? 0 : config.defense().points(),
                            team, opponent.team(), seed);
                    return store.attack(fight, draw.id(), today(), config.attacksPerDay(), config.defense().maxPerDay())
                            .flatMap(outcome -> switch (outcome) {
                                case NONE_LEFT -> refused(Status.NONE_LEFT);
                                // another phone of the player attacked meanwhile
                                case STALE -> refused(Status.STALE);
                                case OK -> told(user, fight, before.rank()).map(Result::ok);
                            });
                }));
    }

    private ArenaCombat.Result play(ArenaTeam attackers, ArenaTeam defenders, long seed) {
        return ArenaCombat.fight(attackers.fighters(), defenders.fighters(), matchmaker.rules(),
                new SplittableRandom(seed));
    }

    private Uni<Attack> told(UserInfo user, Fight fight, Integer rankBefore) {
        LocalDate week = week();
        return worker.run(() -> play(fight.attackers(), fight.defenders(), fight.seed()))
                .flatMap(result -> store.score(user.id(), week)
                        .flatMap(score -> store.place(user.id(), week, config.ranking().minAttacks())
                                .map(place -> new Attack(fight, result, score,
                                        Math.max(0, config.attacksPerDay() - score.attacksOn(today())), place,
                                        rankBefore))));
    }

    /** A fight against dummies: it counts for nothing, with any team of the player. */
    Uni<Result<Training>> train(String publicKey, String privateKey, List<Choice> choices, Level level) {
        return asUser(publicKey, privateKey, user -> characters.contendersLocked(publicKey).flatMap(contenders -> {
            ArenaTeam team = team(choices, contenders);
            if (team == null) {
                return refused(Status.INVALID_TEAM);
            }
            return trainings.count(publicKey).flatMap(count -> {
                if (count > config.training().maxPerMinute()) {
                    return refused(Status.TOO_MANY);
                }
                Map<Integer, Map<Skill, Source>> usable = team.heroes().stream()
                        .collect(Collectors.toMap(Member::num, m -> contenders.get(m.num()).skills()));
                long seed = random.nextLong();
                return worker.run(() -> {
                    ArenaTeam dummies = matchmaker.dummies(team, level, usable);
                    return Result.ok(new Training(level, team, dummies, play(team, dummies, seed)));
                });
            });
        }));
    }

    /**
     * The team of these choices; null when it is not five different characters of the player, or when one has more than
     * two skills, twice the same, or one that neither it nor its items have.
     */
    private static ArenaTeam team(List<Choice> choices, Map<Integer, Contender> contenders) {
        if (choices.size() != ArenaCombat.TEAM
                || choices.stream().map(Choice::num).distinct().count() != choices.size()) {
            return null;
        }
        List<Member> members = new ArrayList<>();
        for (Choice choice : choices) {
            Contender contender = contenders.get(choice.num());
            if (contender == null || choice.skills().size() > MAX_SKILLS) {
                return null;
            }
            List<Chosen> skills = new ArrayList<>();
            for (String id : choice.skills()) {
                Skill skill = Skill.fromId(id);
                if (skill == null || !contender.skills().containsKey(skill)) {
                    return null;
                }
                Chosen chosen = new Chosen(skill.id(), contender.skills().get(skill));
                if (skills.contains(chosen)) {
                    return null;
                }
                skills.add(chosen);
            }
            members.add(ArenaTeam.member(contender, skills));
        }
        return new ArenaTeam(members);
    }

    // ---- the chests, the log and the ranking

    /** Opens a chest of the week: marked in the database first, so that it can never be opened twice. */
    Uni<Result<Opened>> openChest(String publicKey, String privateKey, int chest) {
        if (chest < 0 || chest >= config.chests().size()) {
            return refused(Status.NOT_FOUND);
        }
        ArenaConfig.Chest opened = config.chests().get(chest);
        return asUser(publicKey, privateKey, user -> store.openChest(user.id(), week(), chest, opened.points())
                .flatMap(done -> !done ? refused(Status.NOT_FOUND)
                        : items.generateLocked(publicKey, privateKey, 1, opened.rarity())
                        .flatMap(given -> store.score(user.id(), week())
                                .map(score -> Result.ok(new Opened(given, score))))));
    }

    /** The attacks the player suffered; they are seen from now on. */
    Uni<Result<Journal>> journal(String publicKey, String privateKey) {
        return asUser(publicKey, privateKey, user -> store.unseen(user.id())
                .flatMap(unseen -> store.journal(user.id(), config.journalLimit())
                        .flatMap(fights -> store.markSeen(user.id()).replaceWith(Result.ok(new Journal(unseen, fights))))));
    }

    Uni<Result<Ranking>> ranking(String publicKey, String privateKey) {
        LocalDate week = week();
        int minAttacks = config.ranking().minAttacks();
        return asUser(publicKey, privateKey, user -> store.ranking(week, minAttacks, config.ranking().shown())
                .flatMap(rows -> store.place(user.id(), week, minAttacks)
                        .flatMap(place -> store.score(user.id(), week)
                                .map(score -> Result.ok(new Ranking(user.id(), rows, place, score,
                                        secondsTo(week.plusWeeks(1))))))));
    }

    // ---- the end of the week

    /**
     * Closes the weeks that are over. Every engine does it from time to time: the database lets one of them close a
     * week, with all its gifts or none (see {@link ArenaStore#close}). A week missed by engines that were stopped is
     * closed later.
     */
    @Scheduled(every = "{engine.arena.close-every}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            identity = "arena-close")
    Uni<Void> closeWeeks() {
        // an attack started just before midnight has the time to be written
        LocalDate current = week(clock.instant().minus(config.ranking().closeAfter()));
        return store.weeksToClose(current)
                .flatMap(weeks -> Multi.createFrom().iterable(weeks)
                        .onItem().transformToUniAndConcatenate(this::close)
                        .collect().asList())
                .onFailure().invoke(e -> LOG.errorf("event=arena_close_failed reason=%s", e.toString()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }

    private Uni<Boolean> close(LocalDate week) {
        Instant now = clock.instant();
        return store.close(week, now, config.ranking().minAttacks(), standings -> prizes.parcels(week, standings),
                now.minus(config.keepFights())).map(sent -> {
            if (sent != null) {
                LOG.infof("event=arena_week_closed week=%s gifts=%d", week, sent);
            }
            return sent != null;
        });
    }

    // ---- the login

    /** Tells the client whether the arena is open, and renews the copy of the team of the player. */
    @Override
    public Uni<Map<String, Object>> onLogin(UserInfo user) {
        Map<String, Object> shown = Map.of("arena", open());
        return !open() ? Uni.createFrom().item(shown)
                : lock.withLock(user.publicKey(), () -> entry(user)).replaceWith(shown)
                .onFailure().recoverWithItem(e -> {
                    LOG.warnf("Arena team of %s not renewed: %s", user.publicKey(), e.getMessage());
                    return shown;
                });
    }

    // ---- the journals

    @Override
    public Set<Metric> metrics() {
        return Set.of(Metric.ARENA_TEAMS);
    }

    /** A team that cannot be chosen again before Monday counts as enrolled. */
    @Override
    public Uni<Map<Metric, Integer>> nowLocked(UserInfo user) {
        LocalDate week = week();
        return !open() ? Uni.createFrom().item(Map.of()) : store.team(user.id()).flatMap(entry -> entry == null
                ? Uni.createFrom().item(Map.<Metric, Integer>of())
                : store.score(user.id(), week).map(score -> locked(entry, score, week)
                        ? Map.of(Metric.ARENA_TEAMS, 1) : Map.<Metric, Integer>of()));
    }

    /** Whether this team is the one of the week for good. */
    private static boolean locked(Entry entry, ArenaScore score, LocalDate week) {
        return entry != null && (week.equals(entry.week()) || score.attacks() > 0);
    }

    // ---- the time

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /** The Monday of this week. */
    private LocalDate week() {
        return week(clock.instant());
    }

    private LocalDate week(Instant at) {
        return LocalDate.ofInstant(at, clock.getZone()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private long secondsTo(LocalDate day) {
        return Math.max(1, Duration.between(ZonedDateTime.now(clock), day.atStartOfDay(clock.getZone())).getSeconds());
    }

    // ---- requests

    private <T> Uni<Result<T>> asUser(String publicKey, String privateKey, Function<UserInfo, Uni<Result<T>>> action) {
        if (!open()) {
            return refused(Status.CLOSED);
        }
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey)
                .flatMap(user -> user == null ? refused(Status.UNAUTHORIZED) : action.apply(user)));
    }

    private static <T> Uni<Result<T>> refused(Status status) {
        return Uni.createFrom().item(Result.refused(status));
    }

    /** Checked when the engine starts: a wrong setting must not wait for Monday. */
    private static void check(ArenaConfig config) {
        for (Level level : Level.values()) {
            if (!config.levels().containsKey(level.id()) || !config.training().powerPercent().containsKey(level.id())) {
                throw new IllegalArgumentException("engine.arena: the level " + level.id() + " is missing");
            }
        }
        List<ArenaConfig.Prize> prizes = new ArrayList<>(config.ranking().tops());
        prizes.add(config.ranking().first());
        prizes.add(config.ranking().firstOfFew());
        prizes.forEach(prize -> checkRarity(prize.rarity()));
        config.chests().forEach(chest -> checkRarity(chest.rarity()));
        if (config.chests().size() > 30 || config.attacksPerDay() < 1) {
            throw new IllegalArgumentException("engine.arena: too many chests, or no attack");
        }
    }

    private static void checkRarity(String rarity) {
        if (!ItemService.isRarity(rarity)) {
            throw new IllegalArgumentException("engine.arena: unknown rarity " + rarity);
        }
    }

    // ---- values

    /** A character chosen for a team, with the ids of its skills. */
    record Choice(int num, List<String> skills) {
    }

    enum Status {
        OK, UNAUTHORIZED,
        /** The arena is not open. */
        CLOSED, INVALID_TEAM,
        /** The team of the week cannot change any more. */
        LOCKED,
        /** This opponent is not proposed any more. */
        STALE,
        /** No attack is left today. */
        NONE_LEFT, NOT_FOUND, TOO_MANY
    }

    /** @param value null unless OK */
    record Result<T>(Status status, T value) {

        static <T> Result<T> ok(T value) {
            return new Result<>(Status.OK, value);
        }

        static <T> Result<T> refused(Status status) {
            return new Result<>(status, null);
        }
    }

    /**
     * @param team   null when the player never enrolled one
     * @param locked whether it is the one of the week for good; else it can still be changed
     * @param draw   its opponents; null without a team, or without an attack left
     */
    record View(ArenaTeam team, boolean locked, ArenaScore score, int attacksLeft, Place place, int unseen, Draw draw,
                long weekEndsIn, long dayEndsIn) {
    }

    /** @param rankBefore null when the player was not ranked, or when the fight is told again */
    record Attack(Fight fight, ArenaCombat.Result result, ArenaScore score, int attacksLeft, Place place,
                  Integer rankBefore) {
    }

    record Training(Level level, ArenaTeam team, ArenaTeam dummies, ArenaCombat.Result result) {
    }

    record Opened(List<ItemInfo> items, ArenaScore score) {
    }

    record Journal(int unseen, List<ArenaStore.Suffered> fights) {
    }

    record Ranking(int userId, List<ArenaStore.Row> rows, Place place, ArenaScore score, long weekEndsIn) {
    }

    // ---- ports

    /** Computes away from the event loop. */
    interface Worker {
        <T> Uni<T> run(Supplier<T> work);
    }

    interface TrainingLimit {
        /** Counts one more training of this player; emits how many it did in the minute. */
        Uni<Integer> count(String publicKey);
    }
}
