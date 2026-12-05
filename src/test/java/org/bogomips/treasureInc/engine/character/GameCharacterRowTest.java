package org.bogomips.treasureInc.engine.character;

import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GameCharacterRowTest {

    /** Hibernate Reactive maps every JSON column as a map: a top-level array makes the engine fail with a 502. */
    @Test
    void everyJsonColumnIsAnObject() {
        for (Info info : CharacterCatalog.all()) {
            GameCharacterRow row = new GameCharacterRow();
            row.copy(info, Instant.now());
            assertInstanceOf(Map.class, row.skills);
            assertInstanceOf(Map.class, row.baseStats);
            assertInstanceOf(Map.class, row.duplicates);
            assertEquals(info, row.toInfo());
        }
    }
}
