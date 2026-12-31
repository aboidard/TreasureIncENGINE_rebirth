package org.bogomips.treasureInc.engine.story;

import io.smallrye.mutiny.Uni;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The story mode of the tests: the mine of application.yml, its maps kept in memory. */
public class InMemoryStory {

    /** The maps in the "database", by user id then region. */
    public final Map<Integer, Map<String, StoryMap.State>> saved = new HashMap<>();
    /** The maps in "Redis", by public key. */
    public final Map<String, StoryStore.Atlas> cached = new HashMap<>();

    private final StoryRules rules;
    private final StoryStore store;

    /** @param mapChances the chances of a treasure map of each rarity, per mille */
    public InMemoryStory(Integer... mapChances) {
        this.rules = new StoryRules(config(List.of(mapChances)));
        this.store = new StoryStore(new StoryStore.Repository() {
            public Uni<Map<String, StoryMap.State>> load(int userId) {
                return Uni.createFrom().item(saved.getOrDefault(userId, Map.of()));
            }

            public Uni<Void> save(int userId, Map<String, StoryMap.State> maps) {
                saved.put(userId, Map.copyOf(maps));
                return Uni.createFrom().voidItem();
            }
        }, new StoryStore.Cache() {
            public Uni<StoryStore.Atlas> get(String publicKey) {
                return Uni.createFrom().item(cached.get(publicKey));
            }

            public Uni<Void> put(String publicKey, StoryStore.Atlas atlas) {
                cached.put(publicKey, atlas);
                return Uni.createFrom().voidItem();
            }

            public Uni<Void> persist(String publicKey, StoryStore.Atlas atlas) {
                return put(publicKey, atlas);
            }

            public Uni<Void> evict(String publicKey) {
                cached.remove(publicKey);
                return Uni.createFrom().voidItem();
            }
        });
    }

    public StoryRules rules() {
        return rules;
    }

    public StoryStore store() {
        return store;
    }

    /**
     * The maps of application.yml: one per location, each 6 x 4, its village at column 2, row 1 (case 8), with its
     * own fog of war.
     */
    public static StoryConfig config(List<Integer> mapChances) {
        return new StoryConfig() {
            public Map<String, Region> regions() {
                return Map.of("mordak", region("mordak", null), "gardakan", region("gardakan", "mordak"),
                        "ondrakar", region("ondrakar", "gardakan"), "vulkarak", region("vulkarak", "ondrakar"));
            }

            private Region region(String location, String after) {
                return new Region() {
                    public java.util.Optional<String> unlockAfter() { return java.util.Optional.ofNullable(after); }
                    public int columns() { return 6; }
                    public int rows() { return 4; }
                    public int villageColumn() { return 2; }
                    public int villageRow() { return 1; }
                    public List<String> locations() { return List.of(location); }
                };
            }

            public String defaultRegion() { return "mordak"; }
            public int lootStepPercent() { return 20; }
            public int minLootPercent() { return 20; }
            public int unlockCompleted() { return 24; }
            public List<Integer> treasureMapChances() { return mapChances; }
            public long cacheTtlSeconds() { return 300; }
        };
    }
}
