package org.bogomips.treasureInc.engine.journal;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;

import java.util.Map;

/** What a player already did when a journal is opened for it; implemented by the domain that knows (a CDI bean). */
public interface JournalStart {

    /** The id of the journal. */
    String journal();

    /** What counts already, once, when the player gets the journal. */
    Uni<Map<Metric, Integer>> done(int userId);
}
