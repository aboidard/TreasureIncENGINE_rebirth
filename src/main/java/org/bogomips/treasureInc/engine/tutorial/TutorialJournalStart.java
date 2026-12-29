package org.bogomips.treasureInc.engine.tutorial;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.journal.JournalCatalog;
import org.bogomips.treasureInc.engine.journal.JournalStart;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;

import java.util.Map;

/**
 * The journal of the tutorial of a player whose account is older than the journal: what Marius showed it counts, the
 * rest is to be done, even what it did since. An account past the sale of the tutorial thus starts with its chest, its
 * equipment and its sale done, as many steps as a new player who has just finished the tutorial; an account stopped at
 * the sale starts without it, as it sells in the tutorial; a new one starts with nothing.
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
        return tutorials.step(userId).map(TutorialJournalStart::shown);
    }

    /** What Marius showed before this step. */
    private static Map<Metric, Integer> shown(int step) {
        if (step > Tutorial.SELL) {
            return Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1, Metric.SALES, 1);
        }
        if (step > Tutorial.EQUIP) {
            return Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1);
        }
        return step > Tutorial.CHEST ? Map.of(Metric.EXPEDITIONS, 1) : Map.of();
    }
}
