-- The skill "healing_aura" (Aura de soin): every 15 seconds it heals the party (the character alone when it fights alone)
-- by 3 % of the highest life of each. It replaces ambush (tier of 24 duplicates) of character 16, Elwyn l'elfe d'argent,
-- and second_wind (tier of 24 duplicates) of character 17, Rakham le vieux paladin. A new database needs nothing: the
-- engine writes its own characters into an empty game_characters.
-- To run once on an existing database, in production too: one transaction, harmless to run again. Then restart the
-- engine (it mirrors game_characters into Redis when it starts). Back up first:
--   pg_dump -U treasure_inc -d treasure_inc -t public.game_characters > backup_before_update_023.sql

BEGIN;

UPDATE public.game_characters
   SET duplicates = replace(duplicates::text, '"skill": "ambush_1"', '"skill": "healing_aura_1"')::jsonb,
       updatedat = now()
 WHERE num = 16 AND duplicates::text LIKE '%"skill": "ambush_1"%';

UPDATE public.game_characters
   SET duplicates = replace(duplicates::text, '"skill": "second_wind_1"', '"skill": "healing_aura_1"')::jsonb,
       updatedat = now()
 WHERE num = 17 AND duplicates::text LIKE '%"skill": "second_wind_1"%';

COMMIT;
