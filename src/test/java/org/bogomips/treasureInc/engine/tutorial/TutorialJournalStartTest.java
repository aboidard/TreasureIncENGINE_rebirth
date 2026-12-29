package org.bogomips.treasureInc.engine.tutorial;

import org.bogomips.treasureInc.engine.journal.JournalCatalog;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TutorialJournalStartTest {

    private final InMemoryTutorials tutorials = new InMemoryTutorials();
    private final TutorialJournalStart start = new TutorialJournalStart(tutorials.service());

    private Map<Metric, Integer> at(Integer step) {
        tutorials.steps.put(1, step);
        return start.done(1).await().indefinitely();
    }

    @Test
    void whatMariusShowedCounts() {
        assertEquals(JournalCatalog.TUTORIAL, start.journal());
        for (int step = Tutorial.WELCOME; step <= Tutorial.CHEST; step++) {
            assertEquals(Map.of(), at(step), "step " + step);
        }
        assertEquals(Map.of(Metric.EXPEDITIONS, 1), at(Tutorial.EQUIP));
        assertEquals(Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1), at(Tutorial.SELL), "its sale is still to be made");
        Map<Metric, Integer> three = Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1, Metric.SALES, 1);
        // stopped after the sale in the tutorial of before, or past it
        for (int step = Tutorial.SUMMON; step <= Tutorial.DONE; step++) {
            assertEquals(three, at(step), "step " + step);
        }
        assertEquals(three, at(null), "an account older than the tutorial");
    }
}
