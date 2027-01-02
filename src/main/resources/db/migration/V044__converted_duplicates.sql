-- The duplicates in excess of the players become tokens (see the README, « Doublons en trop »). To play before the engine that
-- writes these columns is deployed; the engine before ignores them. create_db.sql of treasure-inc-conf already includes
-- them. Nothing changes for the players until ENGINE_SUMMONS_CONVERT_DUPLICATES is true in the environment of the engine.

-- duplicates_converted: the duplicates the player had in excess were converted; it is done once, whatever the tiers become.
-- converted_tokens: what they brought, until the player was told
ALTER TABLE public.user_summons
    ADD COLUMN duplicates_converted boolean DEFAULT false NOT NULL,
    ADD COLUMN converted_tokens integer DEFAULT 0 NOT NULL CHECK (converted_tokens >= 0);
