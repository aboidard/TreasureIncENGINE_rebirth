-- The daily discount of the portals paid in gems (see the README, « Promo du jour »): one single draw a day, for each
-- player, at a tenth of the price. To play before the engine that uses it is deployed; the engine before ignores these
-- columns. create_db.sql of treasure-inc-conf already includes them. Nothing changes for the players: it is off until it is
-- set from the administration, portal by portal, once every instance of the engine is up to date. After running it by hand
-- on an existing database, delete the Redis key treasure_inc.portals.

ALTER TABLE public.game_portals ADD COLUMN daily_discount boolean DEFAULT false NOT NULL;

-- by code of portal, the day (Europe/Paris) the player last drew at the discount: {"portail_lancement": "2027-01-15"}
ALTER TABLE public.user_summons ADD COLUMN discounts jsonb DEFAULT '{}'::jsonb NOT NULL;
