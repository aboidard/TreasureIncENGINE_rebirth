package org.bogomips.treasureInc.engine.item;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.user.PrivateKeyHash;
import org.bogomips.treasureInc.engine.user.User;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@ApplicationScoped
class PanacheItemRepository implements ItemService.Repository {

    @Override
    public Uni<ItemList> findByPublicKey(String publicKey) {
        return Panache.withSession(() ->
                User.<User>find("publicKey", publicKey).firstResult().flatMap(user -> {
                    if (user == null) {
                        return Uni.createFrom().item(ItemList.unknownUser());
                    }
                    return Item.<Item>list("userId = ?1 order by id", user.id)
                            .map(items -> new ItemList(true, items.stream().map(Item::toInfo).toList()));
                }));
    }

    @Override
    public Uni<List<Integer>> nextIds(int count) {
        return Panache.withSession(() -> Panache.getSession().flatMap(session -> session
                .createNativeQuery("SELECT nextval('public.items_id_seq') FROM generate_series(1, :count)", Long.class)
                .setParameter("count", count)
                .getResultList()))
                .map(values -> values.stream().map(Math::toIntExact).toList());
    }

    @Override
    public Uni<Void> insertAll(int userId, List<ItemInfo> items) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<Item> entities = items.stream().map(i -> {
            Item e = new Item();
            e.id = i.id();
            e.name = i.name();
            e.adjective = i.adjective();
            e.description = ItemCatalog.storedDescription(i.description(), i.rarity());
            e.graphics = i.graphics();
            e.price = i.price();
            e.rarity = i.rarity();
            e.stats = i.stats();
            e.level = i.level();
            e.userId = userId;
            e.createdAt = now;
            e.updatedAt = now;
            return e;
        }).toList();
        if (entities.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        List<Integer> ids = entities.stream().map(e -> e.id).toList();
        // only the user's own rows are skipped: an id held by another user still fails on the primary key
        return Panache.withTransaction(() -> Item.<Item>list("userId = ?1 and id in ?2", userId, ids)
                .flatMap(existing -> {
                    Set<Integer> written = existing.stream().map(e -> e.id).collect(Collectors.toSet());
                    List<Item> missing = entities.stream().filter(e -> !written.contains(e.id)).toList();
                    return missing.isEmpty() ? Uni.createFrom().voidItem() : Item.persist(missing);
                }));
    }

    @Override
    public Uni<Void> updateAll(int userId, List<ItemInfo> items) {
        if (items.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        Map<Integer, ItemInfo> byId = items.stream().collect(Collectors.toMap(ItemInfo::id, i -> i, (a, b) -> b));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        // the rows are loaded in the transaction and changed: Hibernate writes them when it commits
        return Panache.withTransaction(() -> Item.<Item>list("userId = ?1 and id in ?2", userId, List.copyOf(byId.keySet()))
                .invoke(rows -> rows.forEach(row -> {
                    ItemInfo item = byId.get(row.id);
                    row.name = item.name();
                    row.adjective = item.adjective();
                    row.description = ItemCatalog.storedDescription(item.description(), item.rarity());
                    row.graphics = item.graphics();
                    row.price = item.price();
                    row.rarity = item.rarity();
                    row.stats = item.stats();
                    row.level = item.level();
                    row.updatedAt = now;
                }))
                .replaceWithVoid());
    }

    @Override
    public Uni<Void> deleteByIds(int userId, List<Integer> ids) {
        return ids.isEmpty() ? Uni.createFrom().voidItem()
                : Panache.withTransaction(() -> Item.delete("userId = ?1 and id in ?2", userId, ids)).replaceWithVoid();
    }

    @Override
    public Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids, int extraMoney) {
        return Panache.withTransaction(() ->
                // the key is stored hashed and salted: the user is read by its public key, then the key is checked
                User.<User>find("publicKey", publicKey)
                        .withLock(LockModeType.PESSIMISTIC_WRITE)
                        .firstResult()
                        .flatMap(user -> {
                            if (user == null || !PrivateKeyHash.matchesDatabaseValue(privateKey, user.privateKey)) {
                                return Uni.createFrom().item(SellResult.of(SellResult.Status.UNAUTHORIZED));
                            }
                            Uni<List<Item>> found = ids.isEmpty() ? Uni.createFrom().item(List.<Item>of())
                                    : Item.<Item>list("userId = ?1 and id in ?2", user.id, ids);
                            return found.flatMap(items -> {
                                if (items.size() != ids.size()) {
                                    return Uni.createFrom().item(SellResult.of(SellResult.Status.NOT_FOUND));
                                }
                                int total = extraMoney;
                                for (Item item : items) {
                                    total = Math.addExact(total, item.price == null ? 0 : item.price);
                                }
                                int money = Math.addExact(user.money == null ? 0 : user.money, total);
                                user.money = money;
                                user.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
                                int sold = total;
                                Uni<?> deletion = ids.isEmpty() ? Uni.createFrom().voidItem()
                                        : Item.delete("userId = ?1 and id in ?2", user.id, ids);
                                return deletion
                                        .replaceWith(new SellResult(SellResult.Status.OK, sold, money, ids));
                            });
                        }));
    }
}
