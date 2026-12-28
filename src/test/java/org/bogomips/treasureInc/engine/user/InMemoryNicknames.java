package org.bogomips.treasureInc.engine.user;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.user.NicknameService.State;
import org.bogomips.treasureInc.engine.user.NicknameService.TakenException;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Nicknames kept in memory, with the constraints of the database. */
public class InMemoryNicknames implements NicknameService.Repository {

    public final Map<Integer, State> states = new HashMap<>();

    /** Every name is taken while it is positive: counts the refusals left. */
    public int refusals;

    @Override
    public Uni<State> find(int userId) {
        return Uni.createFrom().item(states.computeIfAbsent(userId, id -> new State(null, 0, null)));
    }

    @Override
    public Uni<Boolean> isTaken(String name) {
        if (refusals > 0) {
            refusals--;
            return Uni.createFrom().item(true);
        }
        return Uni.createFrom().item(states.values().stream()
                .anyMatch(s -> name.equals(s.nickname()) || name.equals(s.proposal())));
    }

    @Override
    public Uni<Integer> count(String name) {
        return Uni.createFrom().item((int) states.values().stream().map(State::nickname).filter(Objects::nonNull)
                .filter(n -> n.equals(name) || n.startsWith(name + ".")).count());
    }

    @Override
    public Uni<Boolean> assign(int userId, String name) {
        State s = states.get(userId);
        return s.nickname() != null ? no() : unique(userId, name, new State(name, s.changes(), s.proposal()));
    }

    @Override
    public Uni<Boolean> propose(int userId, String name, int maxChanges) {
        State s = states.get(userId);
        return s.proposal() != null || s.changes() >= maxChanges ? no()
                : unique(userId, null, new State(s.nickname(), s.changes() + 1, name));
    }

    @Override
    public Uni<Boolean> take(int userId, String proposal, String name) {
        State s = states.get(userId);
        return !proposal.equals(s.proposal()) ? no() : unique(userId, name, new State(name, s.changes(), null));
    }

    @Override
    public Uni<Boolean> keep(int userId, String proposal) {
        State s = states.get(userId);
        states.put(userId, new State(s.nickname(), s.changes(), null));
        return Uni.createFrom().item(true);
    }

    private Uni<Boolean> unique(int userId, String nickname, State state) {
        if (nickname != null && states.entrySet().stream()
                .anyMatch(e -> e.getKey() != userId && nickname.equals(e.getValue().nickname()))) {
            return Uni.createFrom().failure(new TakenException());
        }
        states.put(userId, state);
        return Uni.createFrom().item(true);
    }

    private static Uni<Boolean> no() {
        return Uni.createFrom().item(false);
    }
}
