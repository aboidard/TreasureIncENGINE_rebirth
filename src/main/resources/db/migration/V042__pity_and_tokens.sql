-- The guarantee ("pity") and the tokens of the summons (see the README, « Recrutement »). To play before the engine that
-- writes them is deployed; the engine before ignores these columns and this table. create_db.sql of treasure-inc-conf
-- already includes them. Nothing changes for the players: both are off (null, 0) until they are set from the
-- administration, portal by portal, once every instance of the engine is up to date. After running it by hand on an
-- existing database, delete the Redis key treasure_inc.portals.

-- pity_rank, pity_draws: a character of this rank or better is certain at the latest at this draw; both null: no
-- guarantee. tokens: what each draw brings
ALTER TABLE public.game_portals
    ADD COLUMN pity_rank character varying(3) CHECK (pity_rank IN ('D', 'C', 'B', 'A', 'S', 'SS', 'SSS')),
    ADD COLUMN pity_draws integer CHECK (pity_draws >= 1),
    ADD COLUMN tokens integer DEFAULT 0 NOT NULL CHECK (tokens >= 0),
    ADD CONSTRAINT game_portals_pity CHECK ((pity_rank IS NULL) = (pity_draws IS NULL));

-- when the character may be bought with tokens, thanks to this portal; null: as soon as the portal is open. UTC time
ALTER TABLE public.game_portal_characters ADD COLUMN exchange_from timestamp without time zone;

-- One row per player who summoned since then: its tokens, and for each portal with a guarantee the draws made since the
-- last character of the guaranteed rank or better, {"portail_lancement": 12}. Written by the synchronization of the
-- engine, with the characters (write-behind from Redis). UTC time.
CREATE TABLE public.user_summons (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    tokens integer DEFAULT 0 NOT NULL CHECK (tokens >= 0),
    pity jsonb DEFAULT '{}'::jsonb NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.user_summons OWNER TO treasure_inc;
