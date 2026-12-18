package org.bogomips.treasureInc.engine.shop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

/** The shops of the day in PostgreSQL (table user_shops). */
@ApplicationScoped
class PanacheShopRepository implements ShopStore.Repository {

    private final ObjectMapper mapper;

    PanacheShopRepository(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Uni<ShopState> load(int userId) {
        return Panache.withSession(() -> UserShop.<UserShop>findById(userId))
                .map(row -> row == null ? null : mapper.convertValue(row.state, ShopState.class));
    }

    @Override
    public Uni<Void> save(int userId, ShopState state) {
        Map<String, Object> json = mapper.convertValue(state, new TypeReference<Map<String, Object>>() { });
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return Panache.withTransaction(() -> UserShop.<UserShop>findById(userId).flatMap(row -> {
            if (row != null) {
                row.state = json;
                row.updatedAt = now;
                return Uni.createFrom().voidItem();
            }
            UserShop created = new UserShop();
            created.userId = userId;
            created.state = json;
            created.updatedAt = now;
            return created.persist().replaceWithVoid();
        }));
    }
}
