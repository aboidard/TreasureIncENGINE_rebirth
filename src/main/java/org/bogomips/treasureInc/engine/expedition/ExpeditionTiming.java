package org.bogomips.treasureInc.engine.expedition;

import java.util.List;

/**
 * How long an expedition takes in the client, computed when it is sent from what happens on the way
 * ({@link ExpeditionRun}). On each floor the character walks to the chest, stopping at each obstacle for as long as
 * the server decided; the walk is the only part the player hurries, by touching the screen.
 *
 * @param fastestMs the shortest time a player can take, touching the screen all the time: the chest cannot be opened
 *                  before (less the tolerance of the configuration)
 * @param nominalMs the time without touching the screen: when the expedition comes back by itself
 */
record ExpeditionTiming(long fastestMs, long nominalMs) {

    /**
     * The client stops the character at an obstacle placed at this position of the floor (0 to 100), clamped as
     * ExpeditionRunPanel does; the guardian stands on the chest.
     */
    private static final int FIRST_POSITION = 5;
    private static final int LAST_POSITION = 95;

    /** How long the client shows the party arriving before the fight of a raid, in ms. */
    static final int RAID_INTRO_MS = 3000;
    /** How long the client shows the end of the fight of a raid, when the boss fell, in ms. */
    static final int RAID_END_MS = 2500;

    /**
     * A raid: the party arrives, fights, then the client shows the end of the fight; nothing the player can hurry.
     */
    static ExpeditionTiming ofRaid(org.bogomips.treasureInc.engine.combat.RaidCombat.Result fight,
                                   ExpeditionConfig.Timing timing) {
        long total = RAID_INTRO_MS + fight.duration() + (fight.win() ? RAID_END_MS : timing.deathMs());
        return new ExpeditionTiming(total, total);
    }

    static ExpeditionTiming of(ExpeditionRun run, ExpeditionConfig.Timing timing) {
        return of(run.floors(), timing);
    }

    /** The time each floor of the run takes without touching the screen, in ms: the client resumes at the right one. */
    static List<Long> floors(ExpeditionRun run, ExpeditionConfig.Timing timing) {
        return run.floors().stream().map(floor -> of(List.of(floor), timing).nominalMs()).toList();
    }

    private static ExpeditionTiming of(List<ExpeditionRun.Floor> floors, ExpeditionConfig.Timing timing) {
        double walk = 0;
        long fixed = 0;
        for (ExpeditionRun.Floor floor : floors) {
            boolean died = false;
            int reached = 100;
            for (ExpeditionRun.Encounter encounter : floor.encounters()) {
                fixed += encounter.duration();
                if (encounter.fight() != null && !encounter.fight().win()) {
                    died = true;
                    reached = ExpeditionRun.GUARDIAN.equals(encounter.type()) ? 100
                            : Math.max(FIRST_POSITION, Math.min(LAST_POSITION, encounter.position()));
                    fixed += timing.deathMs();
                    break;
                }
                fixed += timing.encounterEndMs();
            }
            walk += timing.walkMs() * reached / 100.0;
            if (!died) {
                fixed += timing.floorEndMs();
            }
        }
        double boost = Math.max(1, timing.maxBoost());
        return new ExpeditionTiming(fixed + Math.round(walk / boost), fixed + Math.round(walk));
    }
}
