package org.bogomips.treasureInc.engine.character;

import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.character.CrewStore.Crew;
import org.bogomips.treasureInc.engine.character.CrewStore.Summons;

import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The duplicates of a character whose tiers are all reached: one more would bring nothing, so it gives tokens instead of a
 * copy. Off ({@link #OFF}) until it is switched on in the configuration, the copies are then counted without a limit.
 */
final class ExtraDuplicates {

    static final ExtraDuplicates OFF = new ExtraDuplicates(Map.of());

    private final Map<Rank, Integer> tokens = new EnumMap<>(Rank.class);

    static ExtraDuplicates of(SummonConfig config) {
        ExtraDuplicates read = new ExtraDuplicates(config.duplicateTokens());
        return config.convertDuplicates() ? read : OFF;
    }

    private ExtraDuplicates(Map<String, Integer> byRank) {
        byRank.forEach((name, value) -> {
            Rank rank = Rank.of(name);
            if (rank == null || value == null || value < 1) {
                throw new IllegalArgumentException("engine.summons.duplicate-tokens: " + name + " = " + value);
            }
            tokens.put(rank, value);
        });
    }

    boolean on() {
        return !tokens.isEmpty();
    }

    /** What one more copy of the character gives to this crew instead of a duplicate; 0 when it is a copy like the others. */
    int tokens(Info character, Crew crew) {
        return crew.copies(character.num()) >= character.maxCopies() && crew.owns(character.num())
                ? tokens.getOrDefault(character.rank(), 0) : 0;
    }

    /**
     * The crew once the duplicates it had in excess before this rule are tokens, marked so that it is done only once,
     * even if the tiers are lowered later. The summons of the crew must be known.
     */
    Crew convertOld(Crew crew) {
        Map<Integer, Integer> copies = new TreeMap<>(crew.copies());
        int earned = 0;
        for (int num : crew.characters().keySet()) {
            Info info = CharacterCatalog.get(num);
            int value = info == null ? 0 : tokens.getOrDefault(info.rank(), 0);
            if (value > 0 && crew.copies(num) > info.maxCopies()) {
                earned = Math.addExact(earned, Math.multiplyExact(value, crew.copies(num) - info.maxCopies()));
                copies.put(num, info.maxCopies());
            }
        }
        Summons summons = crew.summons();
        return new Crew(crew.characters(), copies, crew.xp(), crew.dirty(),
                summons.withTokens(Math.addExact(summons.tokens(), earned)).withConversion(true, earned));
    }
}
