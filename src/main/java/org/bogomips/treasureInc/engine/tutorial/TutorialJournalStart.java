package org.bogomips.treasureInc.engine.tutorial;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.journal.JournalCatalog;
import org.bogomips.treasureInc.engine.journal.JournalStart;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;

import java.util.Map;

/**
 * The journal of the tutorial of a player whose account is older than the journal: what Marius showed it counts, the
 * rest is to be done, even what it did since. An account past the tutorial thus starts with its chest and its equipment
 * done; a new one with nothing.
 */
@ApplicationScoped
class TutorialJournalStart implements JournalStart {

    private final TutorialService tutorials;

    TutorialJournalStart(TutorialService tutorials) {
        this.tutorials = tutorials;
    }

    @Override
    public String journal() {
        return JournalCatalog.TUTORIAL;
    }

    @Override
    public Uni<Map<Metric, Integer>> done(int userId) {
        return tutorials.step(userId).map(step -> step > Tutorial.EQUIP
                ? Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1)
                : step == Tutorial.EQUIP ? Map.of(Metric.EXPEDITIONS, 1) : Map.of());
    }
}
