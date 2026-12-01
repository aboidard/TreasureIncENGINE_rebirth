package org.bogomips.treasureInc.engine.user;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * How a private key is stored: never in clear, as {@code sha256$<salt>$<hash>}, where salt is 16 random bytes drawn
 * for each hash and hash is SHA-256(salt || UTF-8 key), both in lowercase hex (104 characters in all).
 * <p>
 * A fast salted hash is enough here: the private key is not a password but 30 random characters out of 62 drawn by
 * a {@link SecureRandom} (about 178 bits), which no brute force can reach, slow hash or not; the salt makes every
 * stored value unique (no precomputed table, no way to tell two equal keys apart, nothing in common between the
 * database and Redis). A slow hash (PBKDF2, bcrypt...) would only cost CPU on each authentication.
 * <p>
 * The same format is used in the users table ({@code users.private_key}) and in the Redis sessions
 * ({@code CachedSession.keyHash}). Every comparison is made in constant time.
 */
public final class PrivateKeyHash {

    public static final String PREFIX = "sha256$";
    private static final int SALT_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private PrivateKeyHash() {
    }

    /** A new stored form of {@code privateKey}, with a fresh random salt. */
    public static String hash(String privateKey) {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        return PREFIX + HEX.formatHex(salt) + "$" + HEX.formatHex(digest(salt, privateKey));
    }

    /** True when {@code stored} has the salted format of this class. */
    public static boolean isSalted(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** Whether {@code privateKey} is the key behind {@code stored}, a value of {@link #hash}. False for a malformed value. */
    public static boolean matches(String privateKey, String stored) {
        if (privateKey == null || !isSalted(stored)) {
            return false;
        }
        String[] parts = stored.substring(PREFIX.length()).split("[$]", -1);
        if (parts.length != 2) {
            return false;
        }
        byte[] salt;
        byte[] expected;
        try {
            salt = HEX.parseHex(parts[0]);
            expected = HEX.parseHex(parts[1]);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(digest(salt, privateKey), expected);
    }

    /**
     * {@link #matches} for a value of {@code users.private_key}, which may still be the key in clear until
     * update_010_private_key_hash.sql has run (or the player logged in again, see the repository).
     */
    public static boolean matchesDatabaseValue(String privateKey, String stored) {
        if (privateKey == null || stored == null) {
            return false;
        }
        return isSalted(stored) ? matches(privateKey, stored) : constantTimeEquals(privateKey, stored);
    }

    /**
     * {@link #matches} for the keyHash of a Redis session, which may still be the unsalted hex SHA-256 of the key in
     * a session opened by an older engine (a session lasts 1 hour of inactivity at most).
     * Only the hash of the given key is compared with such a value: knowing the value is not enough to log in.
     */
    public static boolean matchesSessionValue(String privateKey, String stored) {
        if (privateKey == null || stored == null) {
            return false;
        }
        return isSalted(stored) ? matches(privateKey, stored) : constantTimeEquals(unsaltedHex(privateKey), stored);
    }

    /** The keyHash of the sessions written before the keys were salted: hex SHA-256 of the key. */
    static String unsaltedHex(String privateKey) {
        return HEX.formatHex(digest(new byte[0], privateKey));
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] digest(byte[] salt, String privateKey) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt);
            return sha.digest(privateKey.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
