-- The characters a portal is about (Malphas in his own portal, Corvina in hers), chosen from the administration: when
-- one of them is drawn, the client announces it with a special animation. It changes nothing to the chances.
-- create_db.sql of treasure-inc-conf already includes it. The engine before ignores this column; after running it by
-- hand on an existing database, delete the Redis key treasure_inc.portals.

ALTER TABLE public.game_portal_characters ADD COLUMN featured boolean DEFAULT false NOT NULL;

-- the portals that already bear the name of a character; nothing happens where they do not exist
UPDATE public.game_portal_characters
SET featured = true
WHERE (portal, num) IN (('portail_lancement', 20), ('portail_corbeau', 21));
