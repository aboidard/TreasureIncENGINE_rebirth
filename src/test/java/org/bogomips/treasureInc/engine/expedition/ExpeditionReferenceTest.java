package org.bogomips.treasureInc.engine.expedition;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Reference;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.bogomips.treasureInc.engine.expedition.ExpeditionRulesTest.obstacles;

/**
 * The expeditions are those they were before the skills became classes of their own: what the skills do between the
 * fights (barricades, monsters beaten, ends of floors) included (see {@link Reference}).
 */
class ExpeditionReferenceTest {

    @Test
    void theExpeditionsAreThoseOfTheReference() {
        Reference reference = new Reference("expeditions.txt");
        for (Skill skill : Skill.values()) {
            for (int source = 0; source < 3; source++) {
                List<Set<Skill>> worn = new ArrayList<>();
                for (int item = 0; item < source * 2 - (source == 2 ? 1 : 0); item++) {
                    worn.add(Set.of(skill));
                }
                Fighter fighter = Fighter.of(16, 40, 14, 12, source == 1 ? Set.of() : Set.of(skill), worn);
                for (int seed = 1; seed <= 4; seed++) {
                    Random random = new Random(seed);
                    ExpeditionRun run = ExpeditionRun.plan(fighter, seed % 2 + 1, 8, obstacles(3, 30, 45, 40), random);
                    reference.add(skill.id() + "/" + List.of("own", "items", "stacked").get(source) + "/" + seed,
                            "floors " + run.floorsCompleted() + " dead " + run.dead() + " bonus " + run.bonusItems(),
                            List.of(run.toMap(), random.nextLong()));
                }
            }
        }
        reference.check();
    }
}
