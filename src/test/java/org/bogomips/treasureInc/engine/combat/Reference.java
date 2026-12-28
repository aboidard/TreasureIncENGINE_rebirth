package org.bogomips.treasureInc.engine.combat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fights recorded before a change of the code, to prove that it changes none of them: one line for each scenario,
 * "name=result". The files of the resources were written by the code they protect: never write them again to make a
 * test pass, only when a rule of the game is meant to change (and then check that only the scenarios concerned did).
 * <pre>./mvnw test -Dtest='*ReferenceTest' -Dreference.write=true</pre>
 */
public final class Reference {

    private static final Path FOLDER = Path.of("src", "test", "resources", "reference");

    private final String file;
    private final Map<String, String> played = new LinkedHashMap<>();

    public Reference(String file) {
        this.file = file;
    }

    /** What a scenario gave, whole. */
    public void add(String scenario, String result) {
        if (played.put(scenario, result) != null) {
            throw new IllegalArgumentException("the scenario " + scenario + " is there twice");
        }
    }

    /** What a scenario gave: a summary to read and the hash of everything that happened. */
    public void add(String scenario, String summary, Object everything) {
        add(scenario, summary + " " + hash(everything.toString()));
    }

    /** Compares with the file; with -Dreference.write=true, writes it instead. */
    public void check() {
        if (Boolean.getBoolean("reference.write")) {
            write();
            return;
        }
        Map<String, String> expected = read();
        assertEquals(expected.keySet(), played.keySet(), "the scenarios of " + file);
        List<String> changed = new ArrayList<>();
        expected.forEach((scenario, result) -> {
            if (!result.equals(played.get(scenario))) {
                changed.add(scenario + "\n  before: " + result + "\n  now:    " + played.get(scenario));
            }
        });
        assertTrue(changed.isEmpty(), () -> changed.size() + " of " + expected.size() + " scenarios changed:\n"
                + String.join("\n", changed.subList(0, Math.min(10, changed.size()))));
    }

    private Map<String, String> read() {
        try (InputStream in = Reference.class.getResourceAsStream("/reference/" + file)) {
            if (in == null) {
                throw new IllegalStateException("the reference " + file + " is missing");
            }
            Map<String, String> lines = new LinkedHashMap<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\r?\n")) {
                int equal = line.indexOf('=');
                lines.put(line.substring(0, equal), line.substring(equal + 1));
            }
            return lines;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void write() {
        StringBuilder text = new StringBuilder();
        played.forEach((scenario, result) -> text.append(scenario).append('=').append(result).append('\n'));
        try {
            Files.createDirectories(FOLDER);
            Files.writeString(FOLDER.resolve(file), text.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String hash(String text) {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sum, 0, 10);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
