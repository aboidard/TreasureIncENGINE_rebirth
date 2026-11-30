package org.bogomips.treasureInc.engine.user;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrivateKeyHashTest {

    private static final String KEY = "Ab3dEfGh1jKlMn0pQrStUvWxYz0123";

    @Test
    void hashIsSaltedAndNeverTheKey() {
        String stored = PrivateKeyHash.hash(KEY);
        assertTrue(stored.matches("sha256[$][0-9a-f]{32}[$][0-9a-f]{64}"), stored);
        assertEquals(104, stored.length());
        assertFalse(stored.contains(KEY));
        // a new salt each time: two hashes of the same key differ
        assertNotEquals(stored, PrivateKeyHash.hash(KEY));
    }

    @Test
    void matchesOnlyTheRightKey() {
        String stored = PrivateKeyHash.hash(KEY);
        assertTrue(PrivateKeyHash.matches(KEY, stored));
        assertFalse(PrivateKeyHash.matches(KEY.substring(1), stored));
        assertFalse(PrivateKeyHash.matches("", stored));
        assertFalse(PrivateKeyHash.matches(null, stored));
        // the stored value itself is not a key
        assertFalse(PrivateKeyHash.matches(stored, stored));
    }

    @Test
    void readsTheValuesWrittenByTheMigrationScript() {
        // written by update_010_private_key_hash.sql (PostgreSQL 18, pgcrypto) for KEY
        String fromSql = "sha256$7f96c7fd0fb3f7986bd251ca2b64fb2e$847c1f229410b7142c60d6c85362673d6fdae7b2604fdc55ef6c05acbc0f32fc";
        assertTrue(PrivateKeyHash.matches(KEY, fromSql));
        assertTrue(PrivateKeyHash.matchesDatabaseValue(KEY, fromSql));
        assertFalse(PrivateKeyHash.matches("abc", fromSql));
    }

    @Test
    void malformedValuesNeverMatch() {
        assertFalse(PrivateKeyHash.matches(KEY, null));
        assertFalse(PrivateKeyHash.matches(KEY, "sha256$"));
        assertFalse(PrivateKeyHash.matches(KEY, "sha256$zz$zz"));
        assertFalse(PrivateKeyHash.matches(KEY, "sha256$00$11$22"));
        assertFalse(PrivateKeyHash.matches(KEY, KEY));
    }

    @Test
    void databaseValueMayStillBeTheKeyInClear() {
        assertTrue(PrivateKeyHash.matchesDatabaseValue(KEY, KEY));
        assertFalse(PrivateKeyHash.matchesDatabaseValue("other", KEY));
        assertTrue(PrivateKeyHash.matchesDatabaseValue(KEY, PrivateKeyHash.hash(KEY)));
        // a hash in clear is not accepted as a key: only its own key matches it
        String stored = PrivateKeyHash.hash(KEY);
        assertFalse(PrivateKeyHash.matchesDatabaseValue(stored, stored));
    }

    @Test
    void sessionValueMayStillBeTheUnsaltedHash() {
        String legacy = PrivateKeyHash.unsaltedHex(KEY);
        assertTrue(PrivateKeyHash.matchesSessionValue(KEY, legacy));
        assertFalse(PrivateKeyHash.matchesSessionValue("other", legacy));
        // knowing the old unsalted hash is not enough to log in
        assertFalse(PrivateKeyHash.matchesSessionValue(legacy, legacy));
        // and a key in clear is never accepted in a session
        assertFalse(PrivateKeyHash.matchesSessionValue(KEY, KEY));
        assertTrue(PrivateKeyHash.matchesSessionValue(KEY, PrivateKeyHash.hash(KEY)));
    }

    @Test
    void unsaltedHashIsTheSha256OfTheKey() {
        // the value an older engine wrote in Redis (echo -n abc | sha256sum)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", PrivateKeyHash.unsaltedHex("abc"));
    }
}
