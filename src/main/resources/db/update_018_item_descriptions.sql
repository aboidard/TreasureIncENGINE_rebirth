-- Gives a random description of their rarity to the items whose description is not a key of the strings.csv of the
-- client: the descriptions left in French by update_015 (not found in the catalogue) and any empty one. The items
-- that have a key ("item.desc.<rarity>.<n>" or "item.tutorial.<id>.desc") are not touched, so the script can be run
-- again: the second time it changes nothing.
--
-- The number of descriptions of each rarity is the size of its list in ItemCatalog (engine) and the number of keys
-- "item.desc.<rarity>.*" of strings.csv; change the VALUES below if a list grows.
--
-- Run it with psql, after reading the first query (the items it will change):
--   psql -U treasure_inc -d treasure_inc -f update_018_item_descriptions.sql
-- The result of the UPDATE is the count of items changed by rarity. To look without changing anything, replace the
-- final COMMIT by ROLLBACK.

BEGIN;

CREATE TEMP TABLE item_description_counts (rarity text PRIMARY KEY, total integer NOT NULL) ON COMMIT DROP;
INSERT INTO item_description_counts VALUES
    ('common', 52), ('uncommon', 8), ('rare', 8), ('epic', 11), ('legendary', 11);

-- what will change, by rarity (a rarity missing from the counts is not changed: see the last query)
SELECT i.rarity, count(*) AS to_change
  FROM public.items i
 WHERE i.description IS NULL
    OR (i.description !~ '^[0-9]+$' AND i.description NOT LIKE 'item.desc.%' AND i.description NOT LIKE 'item.tutorial.%')
 GROUP BY i.rarity ORDER BY i.rarity;

WITH changed AS (
    UPDATE public.items i
       SET description = 'item.desc.' || c.rarity || '.' || floor(random() * c.total)::integer
      FROM item_description_counts c
     WHERE lower(i.rarity) = c.rarity  -- some old rows are capitalized ("Common")
       AND (i.description IS NULL
            OR (i.description !~ '^[0-9]+$'  -- an index alone, as update_020 leaves it
                AND i.description NOT LIKE 'item.desc.%' AND i.description NOT LIKE 'item.tutorial.%'))
    RETURNING i.rarity
)
SELECT rarity, count(*) AS changed FROM changed GROUP BY rarity ORDER BY rarity;

-- what is left without a key: an item whose rarity is none of the five (the engine reads it as common)
SELECT rarity, count(*) AS left_without_key
  FROM public.items
 WHERE description IS NULL
    OR (description !~ '^[0-9]+$' AND description NOT LIKE 'item.desc.%' AND description NOT LIKE 'item.tutorial.%')
 GROUP BY rarity;

COMMIT;
