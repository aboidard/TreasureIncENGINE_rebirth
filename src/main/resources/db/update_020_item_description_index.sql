-- Keeps only the index of the description of an item: "item.desc.common.3" becomes "3", the rest of the key being
-- the same for every item (item.desc) or already in the rarity column. The engine builds the key again when it reads
-- the row. A key whose rarity is not the item's (whatever its case) is left whole, so that nothing is lost, as are the
-- keys of the tutorial and anything else. The script can be run again: the second time it changes nothing.
--
-- Deploy the engine that reads the index BEFORE running this: an older engine would send "3" to the client. The new
-- one reads both forms. Back up first:
--   pg_dump -U treasure_inc -d treasure_inc -t public.items -f items_before_020.sql
-- Then:
--   psql -U treasure_inc -d treasure_inc -v ON_ERROR_STOP=1 -f update_020_item_description_index.sql
-- To look without changing anything, replace the final COMMIT by ROLLBACK.

BEGIN;

WITH changed AS (
    UPDATE public.items
       SET description = split_part(description, '.', 4)
     WHERE description ~ '^item\.desc\.(common|uncommon|rare|epic|legendary)\.[0-9]{1,9}$'
       AND split_part(description, '.', 3) = lower(rarity)  -- some old rows are capitalized ("Common")
    RETURNING rarity
)
SELECT rarity, count(*) AS changed FROM changed GROUP BY rarity ORDER BY rarity;

-- what is not an index: the tutorial items, and whatever else should be looked at
SELECT CASE WHEN description LIKE 'item.tutorial.%' THEN 'tutorial'
            WHEN description LIKE 'item.desc.%' THEN 'key of another rarity'
            WHEN description IS NULL THEN 'empty'
            ELSE 'other' END AS kept_whole,
       count(*)
  FROM public.items
 WHERE description IS NULL OR description !~ '^[0-9]+$'
 GROUP BY 1 ORDER BY 1;

COMMIT;
