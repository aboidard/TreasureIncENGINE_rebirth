package org.bogomips.treasureInc.engine.user;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * The titles and the words nicknames are made of, read from {@code pseudos.csv} (resources, UTF-8 with a BOM):
 * <pre>type,cle,fr,en,pt
 * titre,comtesse,Comtesse,Countess,Condessa
 * mot,radis,Radis,Radish,Rabanete</pre>
 * The engine only knows the keys: a nickname is "comtesse.radis", which the client translates. A key that players
 * already have must stay in the file.
 */
final class NicknameCatalog {

    private static final String RESOURCE = "/pseudos.csv";
    private static final List<String> TITLES = new ArrayList<>();
    private static final List<String> WORDS = new ArrayList<>();

    static {
        load();
    }

    private NicknameCatalog() {
    }

    static List<String> titles() {
        return List.copyOf(TITLES);
    }

    static List<String> words() {
        return List.copyOf(WORDS);
    }

    /** Any title followed by any word. */
    static String random(RandomGenerator random) {
        return TITLES.get(random.nextInt(TITLES.size())) + "." + WORDS.get(random.nextInt(WORDS.size()));
    }

    private static void load() {
        try (InputStream in = NicknameCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            // the first line holds the names of the columns (and the BOM)
            String line = reader.readLine();
            Set<String> seen = new HashSet<>();
            int number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank()) {
                    continue;
                }
                String[] c = line.split(",", -1);
                if (c.length != 5 || !c[1].matches("[a-z0-9]{1,24}") || !seen.add(c[0] + "." + c[1])) {
                    throw new IllegalStateException(RESOURCE + " line " + number
                            + ": 5 columns and a key of its own, in small letters, expected");
                }
                switch (c[0]) {
                    case "titre" -> TITLES.add(c[1]);
                    case "mot" -> WORDS.add(c[1]);
                    default -> throw new IllegalStateException(RESOURCE + " line " + number + ": unknown type " + c[0]);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (TITLES.isEmpty() || WORDS.isEmpty()) {
            throw new IllegalStateException(RESOURCE + " needs titles and words");
        }
    }
}
