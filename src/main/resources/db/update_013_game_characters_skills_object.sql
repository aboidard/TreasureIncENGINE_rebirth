-- game_characters.skills held a JSON array (["last_stand", "riposte"]), which Hibernate Reactive cannot read or write
-- (every JSON column is mapped as a map): the engine failed with "Cannot deserialize value of type LinkedHashMap from
-- Array value" and the table stayed empty. The skills are now an object: {"ids": ["last_stand", "riposte"]}.
-- To run once on an existing database, before the engine that reads them is deployed; create_db.sql of
-- treasure-inc-conf already includes it.

BEGIN;

UPDATE public.game_characters
   SET skills = jsonb_build_object('ids', skills)
 WHERE jsonb_typeof(skills) = 'array';

ALTER TABLE public.game_characters ALTER COLUMN skills SET DEFAULT '{"ids": []}'::jsonb;

COMMIT;
