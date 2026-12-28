package org.bogomips.treasureInc.engine.showcase;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The showcase of the hideout: {@link #PLACES} places where the player shows its finest items, for no bonus. Like an
 * equipped item, a shown one stays an item of the user but leaves the inventory (see {@link ItemService#page}): it can
 * be neither sold, forged, used nor equipped until it is taken back. Every change is made in Redis under the user's
 * lock; the database is written by the next synchronization.
 */
@ApplicationScoped
public class ShowcaseService {

    /** The places are numbered from 1 to this. */
    public static final int PLACES = 10;

    private final ShowcaseStore store;
    private final ItemService items;
    private final UserService users;
    private final UserService.Lock lock;

    public ShowcaseService(ShowcaseStore store, ItemService items, UserService users, UserService.Lock lock) {
        this.store = store;
        this.items = items;
        this.users = users;
        this.lock = lock;
    }

    static boolean isPlace(Integer place) {
        return place != null && place >= 1 && place <= PLACES;
    }

    /** What can be shown: the equipments and the treasures, not what is used up (treasure maps, potions). */
    static boolean isShowable(ItemInfo item) {
        return !TreasureMaps.isMap(item) && !XpPotion.isPotion(item);
    }

    public Uni<Result> list(String publicKey, String privateKey) {
        return locked(publicKey, privateKey, places -> view(publicKey, places));
    }

    /**
     * Shows an item of the inventory in a place; the item that was there goes back to the inventory. An item that is
     * equipped, or in another place, is not in the inventory. Asking again for what is already there changes nothing.
     */
    public Uni<Result> expose(String publicKey, String privateKey, int place, int itemId) {
        return locked(publicKey, privateKey, places -> {
            if (Integer.valueOf(itemId).equals(places.get(place))) {
                return view(publicKey, places);
            }
            return items.findLocked(publicKey, itemId).flatMap(item -> {
                if (item == null) {
                    return Uni.createFrom().item(Result.of(Status.NOT_FOUND));
                }
                if (!isShowable(item)) {
                    return Uni.createFrom().item(Result.of(Status.NOT_SHOWABLE));
                }
                Map<Integer, Integer> changed = new TreeMap<>(places);
                changed.put(place, itemId);
                return save(publicKey, changed);
            });
        });
    }

    /** Empties a place: its item goes back to the inventory. Nothing happens if the place is empty. */
    public Uni<Result> remove(String publicKey, String privateKey, int place) {
        return locked(publicKey, privateKey, places -> {
            if (!places.containsKey(place)) {
                return view(publicKey, places);
            }
            Map<Integer, Integer> changed = new TreeMap<>(places);
            changed.remove(place);
            return save(publicKey, changed);
        });
    }

    private Uni<Result> locked(String publicKey, String privateKey, Function<Map<Integer, Integer>, Uni<Result>> action) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Result.of(Status.UNAUTHORIZED))
                : store.get(publicKey).flatMap(action::apply)));
    }

    private Uni<Result> save(String publicKey, Map<Integer, Integer> places) {
        return store.save(publicKey, places)
                .flatMap(v -> users.markDirty(publicKey))
                .flatMap(v -> view(publicKey, places));
    }

    /** The items by place; a place whose item no longer exists is shown empty, and can be filled again. */
    private Uni<Result> view(String publicKey, Map<Integer, Integer> places) {
        return items.list(publicKey).map(list -> {
            Map<Integer, ItemInfo> shown = new TreeMap<>();
            places.forEach((place, id) -> list.items().stream().filter(item -> item.id() == id).findFirst()
                    .ifPresent(item -> shown.put(place, item)));
            return new Result(Status.OK, shown);
        });
    }

    /** NOT_FOUND: the item is not in the inventory. NOT_SHOWABLE: neither an equipment nor a treasure. */
    public enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_SHOWABLE }

    /** The items by place, after the change if there was one; empty unless OK. */
    public record Result(Status status, Map<Integer, ItemInfo> items) {

        static Result of(Status status) {
            return new Result(status, Map.of());
        }
    }
}
