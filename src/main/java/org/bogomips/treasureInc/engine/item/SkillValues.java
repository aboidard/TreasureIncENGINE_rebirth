package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * The numbers of the skills, read from {@code skills.csv} (resources). One line for each family, level and source:
 * <pre>family,level,source,pve,pvp
 * riposte,1,character,chance=10 percent=50,chance=30 percent=100</pre>
 * "source" is where the skill comes from: "character" (its own) or "item" (its equipment). "pve" holds the numbers of
 * the expeditions and of the raids, "pvp" those of the arena; a number that "pvp" does not set is the one of "pve".
 * A skill that only one source can have has one line, used for both.
 * What the numbers mean is said by the class of the family (package combat.skill), their names by {@link Family}.
 */
public final class SkillValues {

    /** Whom the characters fight: monsters or the characters of another player. */
    public enum Mode { PVE, PVP }

    /** Where a skill comes from. */
    public enum Source { CHARACTER, ITEM }

    private static final String RESOURCE = "/skills.csv";
    private static final Map<Skill, Map<Source, Map<Mode, Map<String, Integer>>>> VALUES = load();

    private SkillValues() {
    }

    /**
     * A number of a skill; 0 when this kind of fight does not set it.
     *
     * @throws IllegalArgumentException when the family has no number of this name
     */
    static int of(Skill skill, Mode mode, Source source, String key) {
        if (!skill.family().keys().contains(key)) {
            throw new IllegalArgumentException(skill.family().id() + " has no " + key);
        }
        return VALUES.get(skill).get(source).get(mode).getOrDefault(key, 0);
    }

    private static Map<Skill, Map<Source, Map<Mode, Map<String, Integer>>>> load() {
        Map<Skill, Map<Source, Map<Mode, Map<String, Integer>>>> values = new EnumMap<>(Skill.class);
        try (InputStream in = SkillValues.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line = reader.readLine();
            int number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    read(line, values);
                } catch (IllegalArgumentException e) {
                    throw new IllegalStateException(RESOURCE + " line " + number + ": " + e.getMessage(), e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Skill skill : Skill.values()) {
            Map<Source, Map<Mode, Map<String, Integer>>> sources = values.get(skill);
            if (sources == null) {
                throw new IllegalStateException(RESOURCE + " has no line for " + skill.id());
            }
            Map<Mode, Map<String, Integer>> any = sources.values().iterator().next();
            for (Source source : Source.values()) {
                sources.putIfAbsent(source, any);
            }
        }
        return values;
    }

    private static void read(String line, Map<Skill, Map<Source, Map<Mode, Map<String, Integer>>>> values) {
        String[] c = line.split(",", -1);
        if (c.length != 5) {
            throw new IllegalArgumentException("5 columns expected, " + c.length + " found");
        }
        Family family = Arrays.stream(Family.values()).filter(f -> f.id().equals(c[0].trim())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown skill " + c[0]));
        Skill skill = Skill.of(family, Integer.parseInt(c[1].trim()));
        if (skill == null) {
            throw new IllegalArgumentException(family.id() + " has no level " + c[1]);
        }
        Map<String, Integer> pve = numbers(family, c[3]);
        if (pve.isEmpty()) {
            throw new IllegalArgumentException("the numbers against monsters are missing");
        }
        Map<String, Integer> pvp = new HashMap<>(pve);
        pvp.putAll(numbers(family, c[4]));
        Map<Mode, Map<String, Integer>> modes = new EnumMap<>(Mode.class);
        modes.put(Mode.PVE, pve);
        modes.put(Mode.PVP, pvp);
        Source source = Source.valueOf(c[2].trim().toUpperCase());
        if (values.computeIfAbsent(skill, s -> new EnumMap<>(Source.class)).put(source, modes) != null) {
            throw new IllegalArgumentException("duplicate line");
        }
    }

    /** "chance=10 percent=50" */
    private static Map<String, Integer> numbers(Family family, String cell) {
        Map<String, Integer> numbers = new HashMap<>();
        for (String part : cell.isBlank() ? new String[0] : cell.trim().split("\\s+")) {
            String[] number = part.split("=", 2);
            if (number.length != 2 || !family.keys().contains(number[0])) {
                throw new IllegalArgumentException(part + " is not a number of " + family.id() + " " + family.keys());
            }
            int value = Integer.parseInt(number[1]);
            if (value < 0 || numbers.put(number[0], value) != null) {
                throw new IllegalArgumentException(part + " is negative or there twice");
            }
        }
        return numbers;
    }
}
