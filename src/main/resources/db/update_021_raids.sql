-- The raids (1.5.0): an event where a party of characters fights a boss together, instead of one character going down
-- floors. kind is 'expedition' (as before) or 'raid'; partysize is how many different characters a raid asks for
-- (1 for an expedition); boss is the id of the boss of a raid (see Boss of the engine: 'fulbubulg'), null for an
-- expedition. rewardminrarity: the chest also holds one item of at least this rarity when the end is reached (the
-- boss beaten), for any event; null: none. A raid has one floor: its fight.
-- Also adds the first raid, "Raid à Gardakan", against Fulbubulg the terrible: for a party of level 20.
-- To run once on an existing database; create_db.sql of treasure-inc-conf already includes it. The engine mirrors the
-- events in Redis when it starts (and every engine.events.refresh): nothing to delete there.
-- An older client never sees the raids: the engine lists them only to a client that asks for them.

BEGIN;

ALTER TABLE public.game_events
    ADD COLUMN kind character varying(20) DEFAULT 'expedition' NOT NULL CHECK (kind IN ('expedition', 'raid')),
    ADD COLUMN partysize integer DEFAULT 1 NOT NULL CHECK (partysize BETWEEN 1 AND 6),
    ADD COLUMN boss character varying(40),
    ADD COLUMN rewardminrarity character varying(20)
        CHECK (rewardminrarity IN ('common', 'uncommon', 'rare', 'epic', 'legendary'));

INSERT INTO public.game_events (code, name, name_en, description, description_en, image, level, biome, floors,
                                rewardgems, rewardmoney, rewarditems, maxperday, enabled, sortorder, kind, partysize,
                                boss, rewardminrarity, updatedat)
VALUES ('raid-gardakan', 'Raid à Gardakan', 'Raid on Gardakan',
        'Au plus profond des mines de Gardakan, Fulbubulg le terrible, troll des cavernes, garde son trésor. Envoie trois aventuriers aguerris (niveau 20 conseillé) le lui reprendre !',
        'Deep in the mines of Gardakan, Fulbubulg the Terrible, a cave troll, guards his treasure. Send three seasoned adventurers (level 20 advised) to take it back!',
        NULL, 2, 'mine', 1, 0, 20000, 5, 0, true, -1, 'raid', 3, 'fulbubulg', 'rare', timezone('utc', now()))
ON CONFLICT (code) DO NOTHING;

COMMIT;
