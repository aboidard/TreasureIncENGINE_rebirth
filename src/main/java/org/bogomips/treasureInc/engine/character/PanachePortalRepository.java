package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@ApplicationScoped
class PanachePortalRepository implements PortalService.Repository {

    /** Both tables one after the other: a reactive session does not run two queries at once. */
    @Override
    public Uni<List<Portal>> load() {
        return Panache.withSession(() -> PortalRow.<PortalRow>listAll()
                .flatMap(portals -> PortalCharacterRow.<PortalCharacterRow>listAll().map(characters -> {
                    Map<String, List<PortalCharacterRow>> byPortal = characters.stream()
                            .collect(Collectors.groupingBy(c -> c.portal));
                    return portals.stream()
                            .map(p -> p.toPortal(byPortal.getOrDefault(p.code, List.of())))
                            .toList();
                })));
    }

    /** The portal and its characters in one transaction: the characters it had are replaced. */
    @Override
    public Uni<Portal> save(Portal portal) {
        List<PortalCharacterRow> characters = portal.characters().stream()
                .map(e -> PortalCharacterRow.of(portal.code(), e))
                .toList();
        return Panache.withTransaction(() -> PortalRow.<PortalRow>findById(portal.code()).flatMap(found -> {
            PortalRow row = found == null ? new PortalRow() : found;
            row.copy(portal);
            Uni<?> stored = found == null ? row.persist() : Uni.createFrom().item(row);
            return stored
                    // an insert before the characters, which refer to it
                    .call(() -> Panache.flush())
                    .call(() -> PortalCharacterRow.delete("portal", portal.code()))
                    .call(() -> PortalCharacterRow.persist(characters))
                    .map(v -> row.toPortal(characters));
        }));
    }

    /** The characters of the portal go with it (ON DELETE CASCADE). */
    @Override
    public Uni<Boolean> delete(String code) {
        return Panache.withTransaction(() -> PortalCharacterRow.delete("portal", code)
                .flatMap(n -> PortalRow.deleteById(code)));
    }
}
