package org.bogomips.treasureInc.engine.news;

import com.fasterxml.jackson.databind.JsonNode;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * A picture of the news, sent from Maestro and kept in the database (table news_images).
 *
 * @param id   the start of the SHA-256 of its bytes, in hexadecimal: the same picture sent twice is kept once, and the
 *             picture of an id never changes (the API and the clients may keep it)
 * @param mime image/png or image/jpeg, checked against the bytes
 */
public record NewsImage(String id, String mime, byte[] data) {

    public static final Pattern ID = Pattern.compile("[0-9a-f]{32}");
    public static final String PNG = "image/png";
    public static final String JPEG = "image/jpeg";
    public static final int MAX_BYTES = 600 * 1024;
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    /**
     * Reads a picture sent by Maestro: {mime, data (base64)}.
     *
     * @throws IllegalArgumentException with what is wrong
     */
    public static NewsImage parse(JsonNode node) {
        JsonNode mime = node == null ? null : node.get("mime");
        JsonNode data = node == null ? null : node.get("data");
        if (mime == null || !mime.isTextual() || data == null || !data.isTextual() || data.asText().isEmpty()) {
            throw new IllegalArgumentException("mime and data (base64) are required");
        }
        if (!PNG.equals(mime.asText()) && !JPEG.equals(mime.asText())) {
            throw new IllegalArgumentException("mime is " + PNG + " or " + JPEG);
        }
        // 4 characters for 3 bytes: refused before it is decoded
        if (data.asText().length() > (MAX_BYTES + 2) / 3 * 4) {
            throw tooBig();
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data.asText());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("data is not base64");
        }
        if (bytes.length > MAX_BYTES) {
            throw tooBig();
        }
        String actual = format(bytes);
        if (!mime.asText().equals(actual)) {
            throw new IllegalArgumentException(actual == null ? "the picture is neither a PNG nor a JPEG"
                    : "the picture is " + actual + ", not " + mime.asText());
        }
        return new NewsImage(idOf(bytes), actual, bytes);
    }

    private static IllegalArgumentException tooBig() {
        return new IllegalArgumentException("the picture is " + MAX_BYTES / 1024 + " KB at most");
    }

    /** What the bytes are, from how they start, whatever was announced; null when neither a PNG nor a JPEG. */
    static String format(byte[] bytes) {
        return startsWith(bytes, PNG_MAGIC) ? PNG : startsWith(bytes, JPEG_MAGIC) ? JPEG : null;
    }

    private static boolean startsWith(byte[] bytes, byte[] magic) {
        if (bytes.length <= magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (bytes[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    static String idOf(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
