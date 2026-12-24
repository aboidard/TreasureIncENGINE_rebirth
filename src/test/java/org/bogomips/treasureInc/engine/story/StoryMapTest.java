package org.bogomips.treasureInc.engine.story;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StoryMapTest {

    private final StoryRules rules = new StoryRules(InMemoryStory.config(List.of(60, 25, 8, 2)));
    private final StoryMap.Layout mine = rules.layout("mordak");

    @Test
    void theMineIsSixByFourWithItsVillageAtColumnTwoRowOne() {
        assertEquals(6, mine.columns());
        assertEquals(4, mine.rows());
        assertEquals(24, mine.size());
        assertEquals(8, mine.village());
        assertEquals(Set.of(8), mine.start().revealed(), "only the village at first");
        assertEquals("gardakan", rules.regionOf("Gardakan"), "each location has its own map");
        assertEquals("mordak", rules.regionOf("mordak"));
        assertEquals("mordak", rules.regionOf("unknown"), "the default region");
    }

    @Test
    void aCaseHasItsNeighboursAboveBelowLeftAndRightOnly() {
        assertEquals(List.of(2, 14, 7, 9), mine.neighbours(8));
        assertEquals(List.of(6, 1), mine.neighbours(0), "a corner");
        assertEquals(List.of(17, 22), mine.neighbours(23), "the other corner");
        assertEquals(List.of(13, 18, 20), mine.neighbours(19));
    }

    @Test
    void aCompletedCaseRevealsItsNeighboursAndCountsAPass() {
        StoryMap.Completion first = mine.start().complete(mine, 8);
        assertEquals(List.of(2, 14, 7, 9), first.revealed());
        assertEquals(Set.of(2, 7, 8, 9, 14), first.state().revealed());
        assertEquals(1, first.state().passes(8));
        assertTrue(first.state().isCompleted(8));
        assertFalse(first.state().isCompleted(9));

        StoryMap.Completion again = first.state().complete(mine, 8);
        assertEquals(List.of(), again.revealed(), "nothing new");
        assertEquals(2, again.state().passes(8));

        StoryMap.Completion next = again.state().complete(mine, 9);
        assertEquals(List.of(3, 15, 10), next.revealed(), "8 was revealed already");
    }

    @Test
    void theBaseItemsGoDownByAFifthEachPassToAFifth() {
        assertEquals(List.of(100, 80, 60, 40, 20, 20, 20),
                List.of(0, 1, 2, 3, 4, 5, 50).stream().map(rules::lootPercent).toList());
        assertEquals(10, rules.baseItems(10, 0));
        assertEquals(8, rules.baseItems(10, 1));
        assertEquals(2, rules.baseItems(10, 9));
        assertEquals(6, rules.baseItems(8, 1), "6.4 rounds to 6");
        assertEquals(1, rules.baseItems(2, 4), "at least one");
        assertEquals(0, rules.baseItems(0, 0));
    }

    @Test
    void aCaseIsFinishedOnceItsBaseItemsAreDownToTheFloor() {
        assertEquals(List.of(false, false, false, false, true, true),
                List.of(0, 1, 2, 3, 4, 5).stream().map(rules::isFinished).toList());
    }

    @Test
    void theTreasureMapsAreRareAndTheRarerTheMore() {
        Random random = new Random(42);
        Map<String, Integer> found = new java.util.HashMap<>();
        int none = 0;
        for (int i = 0; i < 100_000; i++) {
            String drop = rules.treasureMapDrop(random);
            if (drop == null) {
                none++;
            } else {
                found.merge(drop, 1, Integer::sum);
            }
        }
        assertTrue(none > 89_000 && none < 92_000, "about one expedition in ten: " + none);
        assertTrue(found.get("uncommon") > found.get("rare"));
        assertTrue(found.get("rare") > found.get("epic"));
        assertTrue(found.get("epic") > found.get("legendary"));
        assertNull(new StoryRules(InMemoryStory.config(List.of(0, 0, 0, 0))).treasureMapDrop(random));
    }

    @Test
    void theConfigurationIsChecked() {
        assertThrows(IllegalArgumentException.class,
                () -> new StoryRules(InMemoryStory.config(List.of(600, 500, 0, 0))), "more than 1000");
        assertThrows(IllegalArgumentException.class,
                () -> new StoryRules(InMemoryStory.config(List.of(10, 10, 10))), "four rarities");
    }

    @Test
    void aMapIsKeptAsJsonInRedisAndInTheDatabase() throws Exception {
        StoryMap.State state = mine.start().complete(mine, 8).state();
        ObjectMapper mapper = new ObjectMapper();
        StoryStore.Atlas atlas = new StoryStore.Atlas(Map.of("mordak", state), true);
        assertEquals(atlas, mapper.readValue(mapper.writeValueAsString(atlas), StoryStore.Atlas.class));
        // the database reads JSON numbers back as any Number
        Map<String, Object> json = mapper.readValue(mapper.writeValueAsString(PanacheStoryRepository.json(state)),
                Map.class);
        assertEquals(state, PanacheStoryRepository.state(json));
    }
}
