-- The characters of the game, until now written in CharacterCatalog: changed from Maestro (the admin page of
-- TreasureIncWeb), written here at once and mirrored in Redis (key treasure_inc.game_characters) by the engine. To run
-- once on an existing database, before the engine that reads them is deployed; create_db.sql of treasure-inc-conf
-- already includes it. The table is left empty: when the engine starts, it writes there the characters it does not
-- find (all of them the first time), as CharacterCatalog has them. Nothing to delete in Redis.
-- Not to be mixed up with the table characters, the characters of each user.

BEGIN;

-- num is the number of the character, known by the client (which has its portrait) and stored in characters.num and
-- game_portal_characters.num: never renumber a character. sprite is the name of its picture in TreasureIncWeb
-- (public/assets/characters/<sprite>.png). base_stats are its stats at level 1 with no duplicate:
-- {"for": 22, "con": 22, "agi": 18, "luk": 26}. skills are those it has from the start: {"ids": ["last_stand", "riposte"]}.
-- duplicates is what its duplicates (the copies beyond the first one) give, tier by tier, either a bonus on all its
-- stats in percent (added up) or one more skill:
-- {"tiers": [{"duplicates": 1, "statsPercent": 2}, {"duplicates": 2, "skill": "thorns"},
--            {"duplicates": 3, "statsPercent": 3}, {"duplicates": 4, "skill": "berserk"}]}
-- UTC times, like the other tables.
CREATE TABLE public.game_characters (
    num integer PRIMARY KEY CHECK (num >= 1),
    name character varying(100) NOT NULL,
    rank character varying(3) NOT NULL CHECK (rank IN ('D', 'C', 'B', 'A', 'S', 'SS', 'SSS')),
    sprite character varying(100),
    base_stats jsonb DEFAULT '{}'::jsonb NOT NULL,
    skills jsonb DEFAULT '{"ids": []}'::jsonb NOT NULL,
    duplicates jsonb DEFAULT '{"tiers": []}'::jsonb NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.game_characters OWNER TO treasure_inc;

COMMIT;
