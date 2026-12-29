package org.bogomips.treasureInc.engine.journal;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.user.UserInfo;

import java.util.Map;
import java.util.Set;

/**
 * What is true of a player now and cannot be done again for a while, so that a step does not wait for it (a team already
 * enrolled for the week). Read again each time the player reads its journals; implemented by CDI beans.
 */
public interface JournalFacts {

    /** The metrics it may tell something of: it is not asked when no open step counts them. */
    Set<Metric> metrics();

    /** Call it inside the user's lock. */
    Uni<Map<Metric, Integer>> nowLocked(UserInfo user);
}
