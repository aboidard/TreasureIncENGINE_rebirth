package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The tables of the portals and their copy in Redis, in memory; the copy is kept as the JSON Redis would hold. */
class InMemoryPortals implements PortalService.Repository, PortalService.Mirror {

    final Map<String, Portal> database = new LinkedHashMap<>();
    /** Null: Redis has no copy. */
    List<Map<String, Object>> redis;

    @Override
    public Uni<List<Portal>> load() {
        return Uni.createFrom().item(List.copyOf(database.values()));
    }

    @Override
    public Uni<Portal> save(Portal portal) {
        database.put(portal.code(), portal);
        return Uni.createFrom().item(portal);
    }

    @Override
    public Uni<Boolean> delete(String code) {
        return Uni.createFrom().item(database.remove(code) != null);
    }

    @Override
    public Uni<List<Portal>> read() {
        if (redis == null) {
            return Uni.createFrom().nullItem();
        }
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        return Uni.createFrom().item(redis.stream().map(m -> Portal.fromJson(mapper.valueToTree(m))).toList());
    }

    @Override
    public Uni<Void> write(List<Portal> portals) {
        redis = new ArrayList<>(portals.stream().map(Portal::toMap).toList());
        return Uni.createFrom().voidItem();
    }

    /** A service whose portals are already loaded. */
    PortalService service() {
        PortalService service = new PortalService(this, this);
        service.reload().await().indefinitely();
        return service;
    }

    /**
     * The portal of V011__portals.sql: the characters of the catalog at that time (1 to 20, a newer one is not in this
     * portal), the usual chance of a rank shared out equally between the characters of this rank.
     */
    static Portal masterpack() {
        List<Info> characters = CharacterCatalog.all().subList(0, 20);
        Map<Rank, Long> perRank = new LinkedHashMap<>();
        for (Info c : characters) {
            perRank.merge(c.rank(), 1L, Long::sum);
        }
        List<Portal.Entry> entries = characters.stream()
                .map(c -> new Portal.Entry(c.num(),
                        (int) (c.rank().weight() * (long) Portal.TOTAL_WEIGHT / Rank.TOTAL_WEIGHT / perRank.get(c.rank()))))
                .toList();
        return new Portal("masterpack1", "Masterpack vol. 1", null, 100, Currency.GEMS, true, 0, entries, null);
    }
}
