package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.Equipment.Kind;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The stats a generated equipment gets, by kind, item level and rarity: the "bible" of the items, read from
 * {@code item-stats.csv} (resources). One line per kind, level and rarity:
 * <pre>kind,level,rarity,min,max,luck_chance,skill_chance,second_skill_chance</pre>
 * min and max bound the main stat of the kind; luck_chance is the chance, in percent, of some extra luck (never
 * on a kind whose main stat is luck); skill_chance the chance of a skill and second_skill_chance the chance, once
 * there is one, of a second. The file is the export of the sheet of the items, as it is: replace it whole.
 * Only items generated afterwards are concerned, an item keeps the stats it was drawn with.
 * A level that has no line (an item of level 3 when the file stops at 2) uses the highest level below it.
 */
final class ItemStatsTable {

    /** The numbers of one kind, level and rarity. */
    record Row(int min, int max, int luckChance, int skillChance, int secondSkillChance) {
    }

    private static final String RESOURCE = "/item-stats.csv";
    private static final Map<Kind, Map<Rarity, TreeMap<Integer, Row>>> ROWS = load();

    private ItemStatsTable() {
    }

    /** The numbers for an item of this level: those of the highest level that has a line, up to this one. */
    static Row of(Kind kind, Rarity rarity, int level) {
        TreeMap<Integer, Row> levels = ROWS.get(kind).get(rarity);
        var entry = levels.floorEntry(Math.max(1, level));
        return entry != null ? entry.getValue() : levels.firstEntry().getValue();
    }

    private static Map<Kind, Map<Rarity, TreeMap<Integer, Row>>> load() {
        Map<Kind, Map<Rarity, TreeMap<Integer, Row>>> rows = new EnumMap<>(Kind.class);
        try (InputStream in = ItemStatsTable.class.getResourceAsStream(RESOURCE)) {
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
                    String[] c = line.split(",", -1);
                    if (c.length != 8) {
                        throw new IllegalArgumentException("8 columns expected, " + c.length + " found");
                    }
                    Kind kind = Kind.valueOf(c[0].trim().toUpperCase());
                    int level = Integer.parseInt(c[1].trim());
                    Rarity rarity = Rarity.valueOf(c[2].trim().toUpperCase());
                    Row row = new Row(Integer.parseInt(c[3].trim()), Integer.parseInt(c[4].trim()),
                            Integer.parseInt(c[5].trim()), Integer.parseInt(c[6].trim()), Integer.parseInt(c[7].trim()));
                    if (level < 1 || row.min < 1 || row.max < row.min || percent(row.luckChance)
                            || percent(row.skillChance) || percent(row.secondSkillChance)) {
                        throw new IllegalArgumentException("level >= 1, 1 <= min <= max and chances in 0..100 expected");
                    }
                    if (rows.computeIfAbsent(kind, k -> new EnumMap<>(Rarity.class))
                            .computeIfAbsent(rarity, r -> new TreeMap<>()).put(level, row) != null) {
                        throw new IllegalArgumentException("duplicate line");
                    }
                } catch (IllegalArgumentException e) {
                    throw new IllegalStateException(RESOURCE + " line " + number + ": " + e.getMessage(), e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Kind kind : Kind.values()) {
            for (Rarity rarity : Rarity.values()) {
                TreeMap<Integer, Row> levels = rows.getOrDefault(kind, Map.of()).get(rarity);
                if (levels == null || !levels.containsKey(1)) {
                    throw new IllegalStateException(RESOURCE + " has no level 1 for " + kind + " " + rarity);
                }
            }
        }
        return rows;
    }

    private static boolean percent(int value) {
        return value < 0 || value > 100;
    }
}
