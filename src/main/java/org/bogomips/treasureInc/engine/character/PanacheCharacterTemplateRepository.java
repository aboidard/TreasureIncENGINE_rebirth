package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@ApplicationScoped
class PanacheCharacterTemplateRepository implements CharacterTemplateService.Repository {

    /** The rows this engine cannot read (an unknown rank) are left out. */
    @Override
    public Uni<List<Info>> load() {
        return Panache.withSession(() -> GameCharacterRow.<GameCharacterRow>listAll()
                .map(rows -> rows.stream().map(GameCharacterRow::toInfo).filter(Objects::nonNull).toList()));
    }

    /** Creates or replaces the rows of these characters, in one transaction. */
    @Override
    public Uni<List<Info>> saveAll(List<Info> characters, Instant at) {
        return Panache.withTransaction(() -> {
            Uni<List<Info>> chain = Uni.createFrom().item(new ArrayList<>());
            for (Info info : characters) {
                chain = chain.flatMap(saved -> GameCharacterRow.<GameCharacterRow>findById(info.num())
                        .flatMap(found -> {
                            GameCharacterRow row = found == null ? new GameCharacterRow() : found;
                            row.copy(info, at);
                            Uni<?> stored = found == null ? row.persist() : Uni.createFrom().item(row);
                            return stored.map(v -> {
                                saved.add(row.toInfo());
                                return saved;
                            });
                        }));
            }
            return chain;
        });
    }
}
