-- The portals the characters are summoned from, until now written in CharacterCatalog: changed from Maestro, written
-- here at once and loaded in Redis by the engine. To run once on an existing database, before the engine that reads
-- them is deployed (without a portal, the recruitment answers 404); create_db.sql of treasure-inc-conf already
-- includes it. The engine mirrors the portals in Redis when it starts: nothing to delete there.

BEGIN;

-- code is the id of the portal, which the client sends to summon ([a-z0-9_-]). image is the name of a sprite of the
-- client (Resources/Portals/<image>) or the URL of a picture, shown instead of the animated rings (null: the rings).
-- cost is the price of one draw, in currency: 'gems' or 'money' (the gold of the game). Only the enabled portals are
-- shown to the players, by increasing sortorder. UTC times, like the other tables.
CREATE TABLE public.game_portals (
    code character varying(40) PRIMARY KEY,
    name character varying(100) NOT NULL,
    image character varying(500),
    cost integer DEFAULT 100 NOT NULL CHECK (cost >= 0),
    currency character varying(10) DEFAULT 'gems' NOT NULL CHECK (currency IN ('gems', 'money')),
    enabled boolean DEFAULT true NOT NULL,
    sortorder integer DEFAULT 0 NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.game_portals OWNER TO treasure_inc;

-- The characters of each portal (num: the number of the character in CharacterCatalog) and their chance of being
-- drawn, weight, in thousandths of a percent: the weights of a portal add up to 100000 (100 %).
CREATE TABLE public.game_portal_characters (
    portal character varying(40) NOT NULL REFERENCES public.game_portals (code) ON DELETE CASCADE,
    num integer NOT NULL CHECK (num >= 1),
    weight integer NOT NULL CHECK (weight > 0 AND weight <= 100000),
    PRIMARY KEY (portal, num)
);

ALTER TABLE public.game_portal_characters OWNER TO treasure_inc;

-- the portal of until now, with the same chances: the chance of a rank (D 40 %, C 30 %, B 17 %, A 9 %, S 3 %,
-- SS 0.9 %, SSS 0.1 %) shared out equally between the characters of this rank
INSERT INTO public.game_portals (code, name, cost, currency, sortorder, updatedat)
VALUES ('masterpack1', 'Masterpack vol. 1', 100, 'gems', 0, now() AT TIME ZONE 'UTC');

INSERT INTO public.game_portal_characters (portal, num, weight)
VALUES ('masterpack1', 1, 6000),
       ('masterpack1', 2, 8000),
       ('masterpack1', 3, 8000),
       ('masterpack1', 4, 8000),
       ('masterpack1', 5, 8000),
       ('masterpack1', 6, 8000),
       ('masterpack1', 7, 6000),
       ('masterpack1', 8, 6000),
       ('masterpack1', 9, 6000),
       ('masterpack1', 10, 6000),
       ('masterpack1', 11, 4250),
       ('masterpack1', 12, 4250),
       ('masterpack1', 13, 4250),
       ('masterpack1', 14, 4250),
       ('masterpack1', 15, 3000),
       ('masterpack1', 16, 3000),
       ('masterpack1', 17, 3000),
       ('masterpack1', 18, 3000),
       ('masterpack1', 19, 900),
       ('masterpack1', 20, 100);

COMMIT;
