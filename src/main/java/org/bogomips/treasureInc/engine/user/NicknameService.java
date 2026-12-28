package org.bogomips.treasureInc.engine.user;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * The nicknames of the players. The engine draws them (see {@link NicknameCatalog}): the first one at login, for free;
 * then the player may draw another one a few times in the whole life of its account. A draw counts even when the
 * player keeps the nickname it had. What it drew waits in the database until it chooses.
 * <p>
 * Two players never have the same nickname: the database refuses it. Unlike the rest of a player, nicknames are never
 * in the Redis session: other players see them.
 */
@ApplicationScoped
public class NicknameService {

    /** How many draws may be taken already before a number is added. */
    static final int PLAIN_ATTEMPTS = 8;
    private static final int ATTEMPTS = 40;

    private final Repository repository;
    private final UserService users;
    private final UserService.Lock lock;
    private final int maxChanges;
    private final RandomGenerator random;

    @Inject
    public NicknameService(Repository repository, UserService users, UserService.Lock lock,
                           @ConfigProperty(name = "engine.nicknames.max-changes", defaultValue = "3") int maxChanges) {
        this(repository, users, lock, maxChanges, new SecureRandom());
    }

    NicknameService(Repository repository, UserService users, UserService.Lock lock, int maxChanges,
                    RandomGenerator random) {
        this.repository = repository;
        this.users = users;
        this.lock = lock;
        this.maxChanges = maxChanges;
        this.random = random;
    }

    /** The nickname of a player, drawn now when it has none. */
    public Uni<Nickname> current(int userId) {
        return repository.find(userId).flatMap(state -> state == null || state.nickname() != null
                ? Uni.createFrom().item(state)
                : withFreeName(1, name -> repository.assign(userId, name)).flatMap(v -> repository.find(userId)))
                .map(this::shown);
    }

    /**
     * Draws another nickname, which the player then takes or not ({@link #choose}). One that it has not chosen about yet
     * is given again, without counting.
     */
    public Uni<DrawResult> draw(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(new DrawResult(DrawResult.Status.UNAUTHORIZED, null));
            }
            return current(user.id()).flatMap(before -> before.proposal() != null
                    ? Uni.createFrom().item(new DrawResult(DrawResult.Status.OK, before))
                    : before.changesLeft() == 0
                    ? Uni.createFrom().item(new DrawResult(DrawResult.Status.NONE_LEFT, before))
                    : withFreeName(1, name -> repository.propose(user.id(), name, maxChanges))
                            .flatMap(v -> current(user.id()))
                            // nothing was proposed when another engine counted the last change meanwhile
                            .map(after -> new DrawResult(after.proposal() == null ? DrawResult.Status.NONE_LEFT
                                    : DrawResult.Status.OK, after)));
        }));
    }

    /**
     * Ends a draw: the player takes what it drew, or keeps the nickname it has. Nothing changes when no draw is
     * waiting (the request was sent twice). Emits null on bad credentials.
     */
    public Uni<Nickname> choose(String publicKey, String privateKey, boolean take) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().nullItem();
            }
            return repository.find(user.id()).flatMap(state -> {
                if (state == null || state.proposal() == null) {
                    return Uni.createFrom().voidItem();
                }
                return take ? take(user.id(), state.proposal(), 1)
                        : repository.keep(user.id(), state.proposal()).replaceWithVoid();
            }).flatMap(v -> current(user.id()));
        }));
    }

    /** Another player may have been given the same name since the draw: a number is then added. */
    private Uni<Void> take(int userId, String proposal, int number) {
        return repository.take(userId, proposal, number == 1 ? proposal : proposal + "." + number).replaceWithVoid()
                .onFailure(e -> e instanceof TakenException && number < ATTEMPTS)
                .recoverWithUni(() -> take(userId, proposal, number + 1));
    }

    /**
     * Gives {@code use} a name that nobody has; drawn again when it is taken. After {@value #PLAIN_ATTEMPTS} draws, a
     * number is added: "comtesse.radis.2".
     */
    private Uni<Void> withFreeName(int attempt, Function<String, Uni<Boolean>> use) {
        String drawn = NicknameCatalog.random(random);
        Uni<String> name = attempt <= PLAIN_ATTEMPTS ? Uni.createFrom().item(drawn)
                : repository.count(drawn).map(n -> n == 0 ? drawn : drawn + "." + (n + attempt - PLAIN_ATTEMPTS));
        return name.flatMap(candidate -> repository.isTaken(candidate).flatMap(taken -> taken
                        ? Uni.createFrom().<Boolean>failure(new TakenException())
                        : use.apply(candidate)))
                .replaceWithVoid()
                .onFailure(e -> e instanceof TakenException && attempt < ATTEMPTS)
                .recoverWithUni(() -> withFreeName(attempt + 1, use));
    }

    private Nickname shown(State state) {
        return state == null ? new Nickname(null, 0, null)
                : new Nickname(state.nickname(), Math.max(0, maxChanges - state.changes()), state.proposal());
    }

    // ---- values

    /**
     * What a player sees of its nickname.
     *
     * @param name        its key: "comtesse.radis"
     * @param changesLeft how many times it may still draw another one
     * @param proposal    the one it drew and has not chosen about yet; null when there is none
     */
    public record Nickname(String name, int changesLeft, String proposal) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nickname", name);
            m.put("nicknameChangesLeft", changesLeft);
            m.put("nicknameProposal", proposal);
            return m;
        }
    }

    public record DrawResult(Status status, Nickname nickname) {

        public enum Status { OK, UNAUTHORIZED, NONE_LEFT }
    }

    /** What the database holds: changes is how many draws the player made. */
    public record State(String nickname, int changes, String proposal) {
    }

    /** Another player has this nickname. */
    public static class TakenException extends RuntimeException {
        public TakenException() {
            super("This nickname is taken");
        }
    }

    // ---- port, implemented by the Panache adapter

    /** Each write is a single statement that checks its own condition: true when it changed the player. */
    public interface Repository {
        /** Null when there is no such player. */
        Uni<State> find(int userId);

        /** Whether a player has this nickname, or drew it and has not chosen yet. */
        Uni<Boolean> isTaken(String nickname);

        /** How many players have this nickname, with or without a number. */
        Uni<Integer> count(String nickname);

        /** Gives its first nickname to a player that has none. Fails with {@link TakenException}. */
        Uni<Boolean> assign(int userId, String nickname);

        /** Counts a change and keeps what was drawn, if a change is left and nothing waits. Fails with {@link TakenException}. */
        Uni<Boolean> propose(int userId, String nickname, int maxChanges);

        /** Replaces the nickname of the player by the one it drew. Fails with {@link TakenException}. */
        Uni<Boolean> take(int userId, String proposal, String nickname);

        /** Forgets what the player drew. */
        Uni<Boolean> keep(int userId, String proposal);
    }
}
