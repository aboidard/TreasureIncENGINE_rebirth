package org.bogomips.treasureInc.engine.material;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.Map;

/**
 * The forge making ingots of ore and cloth of plants: {@value Materials#REFINING} units of a raw material make one
 * unit of what it becomes (see {@link Materials#refined}), for no gold.
 */
@ApplicationScoped
public class Refinery {

    private final UserService users;
    private final MaterialStore materials;
    private final UserService.Lock lock;

    public Refinery(UserService users, MaterialStore materials, UserService.Lock lock) {
        this.users = users;
        this.materials = materials;
        this.lock = lock;
    }

    /**
     * Makes {@code count} units of what the material becomes, from {@code count * REFINING} units of it. The
     * material must be an ore or a plant (NOT_REFINABLE otherwise), and the player must own enough of it
     * (NOT_ENOUGH, with what it owns then).
     */
    public Uni<Result> refine(String publicKey, String privateKey, String material, int count) {
        String made = Materials.refined(material);
        if (made == null || count < 1 || count > Integer.MAX_VALUE / Materials.REFINING) {
            return Uni.createFrom().item(new Result(Status.NOT_REFINABLE, null, null, 0));
        }
        int needed = count * Materials.REFINING;
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(new Result(Status.UNAUTHORIZED, null, null, 0));
            }
            return materials.exchangeLocked(publicKey, user.id(), Map.of(material, needed), Map.of(made, count))
                    .flatMap(after -> after != null
                            ? Uni.createFrom().item(new Result(Status.OK, after, made, count))
                            : materials.getLocked(publicKey, user.id())
                                    .map(owned -> new Result(Status.NOT_ENOUGH, owned, made, 0)));
        }));
    }

    public enum Status { OK, UNAUTHORIZED, NOT_REFINABLE, NOT_ENOUGH }

    /** materials: all the player's materials after; made and count: what was made (count 0 when nothing was). */
    public record Result(Status status, Materials materials, String made, int count) {
    }
}
