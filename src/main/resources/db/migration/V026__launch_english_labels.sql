-- The English labels of the launch event, the first portal (masterpack1) and the launch portal, which only had a
-- French name. Matched by code, never by the French text, which the administration may change. A label already
-- written from the administration is kept. A code that does not exist on this database is skipped.
-- Afterwards, delete the Redis keys of the events and of the portals, or wait for the next refresh of the engine.

UPDATE public.game_events
SET name_en = 'Launch event',
    description_en = 'To celebrate the launch of Treasure Inc: one expedition a day, 1000 gems up for grabs!'
WHERE code = 'lancement' AND name_en IS NULL AND description_en IS NULL;

UPDATE public.game_portals
SET name_en = 'Masterpack vol. 1'
WHERE code = 'masterpack1' AND name_en IS NULL;

UPDATE public.game_portals
SET name_en = 'Launch portal'
WHERE code = 'portail_lancement' AND name_en IS NULL;
