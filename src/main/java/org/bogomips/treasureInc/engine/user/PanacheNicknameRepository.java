package org.bogomips.treasureInc.engine.user;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import io.vertx.pgclient.PgException;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.NicknameService.State;
import org.bogomips.treasureInc.engine.user.NicknameService.TakenException;
import org.hibernate.JDBCException;

import java.sql.SQLException;
import java.util.Map;

/**
 * The nicknames, columns of the table users. They are not fields of {@link User}: Hibernate writes every field of an
 * entity it updates, and the synchronization of the balances would put an old nickname back.
 */
@ApplicationScoped
class PanacheNicknameRepository implements NicknameService.Repository {

    private static final String UNIQUE_VIOLATION = "23505";

    @Override
    public Uni<State> find(int userId) {
        return Panache.withSession(() -> Panache.getSession().flatMap(session -> session
                .createNativeQuery("SELECT nickname, nickname_changes, nickname_proposal FROM public.users WHERE id = :id",
                        Object[].class)
                .setParameter("id", userId).getSingleResultOrNull()))
                .map(row -> row == null ? null
                        : new State((String) row[0], ((Number) row[1]).intValue(), (String) row[2]));
    }

    @Override
    public Uni<Boolean> isTaken(String nickname) {
        return number("SELECT count(*) FROM public.users WHERE nickname = :name OR nickname_proposal = :name",
                Map.of("name", nickname)).map(n -> n > 0);
    }

    @Override
    public Uni<Integer> count(String nickname) {
        // the keys only hold small letters, digits and dots: nothing to escape
        return number("SELECT count(*) FROM public.users WHERE nickname = :name OR nickname LIKE :numbered",
                Map.of("name", nickname, "numbered", nickname + ".%")).map(Long::intValue);
    }

    @Override
    public Uni<Boolean> assign(int userId, String nickname) {
        return update("UPDATE public.users SET nickname = :name WHERE id = :id AND nickname IS NULL",
                Map.of("name", nickname, "id", userId));
    }

    @Override
    public Uni<Boolean> propose(int userId, String nickname, int maxChanges) {
        return update("UPDATE public.users SET nickname_proposal = :name, nickname_changes = nickname_changes + 1"
                        + " WHERE id = :id AND nickname_proposal IS NULL AND nickname_changes < :max",
                Map.of("name", nickname, "id", userId, "max", maxChanges));
    }

    @Override
    public Uni<Boolean> take(int userId, String proposal, String nickname) {
        return update("UPDATE public.users SET nickname = :name, nickname_proposal = NULL"
                + " WHERE id = :id AND nickname_proposal = :proposal",
                Map.of("name", nickname, "id", userId, "proposal", proposal));
    }

    @Override
    public Uni<Boolean> keep(int userId, String proposal) {
        return update("UPDATE public.users SET nickname_proposal = NULL WHERE id = :id AND nickname_proposal = :proposal",
                Map.of("id", userId, "proposal", proposal));
    }

    private static Uni<Long> number(String sql, Map<String, Object> params) {
        return Panache.withSession(() -> Panache.getSession().flatMap(session -> {
            var query = session.createNativeQuery(sql, Long.class);
            params.forEach(query::setParameter);
            return query.getSingleResult();
        }));
    }

    private static Uni<Boolean> update(String sql, Map<String, Object> params) {
        return Panache.withTransaction(() -> Panache.getSession().flatMap(session -> {
            var query = session.createNativeQuery(sql);
            params.forEach(query::setParameter);
            return query.executeUpdate();
        })).map(changed -> changed > 0).onFailure(PanacheNicknameRepository::isUniqueViolation)
                .transform(e -> new TakenException());
    }

    /** Hibernate wraps the error of PostgreSQL in its own one, which may or may not keep it as its cause. */
    static boolean isUniqueViolation(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof JDBCException jdbc && UNIQUE_VIOLATION.equals(jdbc.getSQLState())
                    || cause instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())
                    || cause instanceof PgException pg && UNIQUE_VIOLATION.equals(pg.getSqlState())) {
                return true;
            }
        }
        return false;
    }
}
