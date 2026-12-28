-- The nicknames of the players, drawn by the engine: "comtesse.radis" is a title and a word of pseudos.csv, which the
-- client translates; "comtesse.radis.2" when every draw was taken. To play before the engine that writes them is
-- deployed; create_db.sql of treasure-inc-conf already includes it. The engine before ignores these columns.
-- A player without a nickname is given one at its next login. Nothing to delete in Redis.

ALTER TABLE public.users
    ADD COLUMN nickname character varying(64),
    -- how many times the player drew another one: limited for the whole life of the account
    ADD COLUMN nickname_changes integer DEFAULT 0 NOT NULL,
    -- the one it drew last, until it takes it or keeps the one it has
    ADD COLUMN nickname_proposal character varying(64);

ALTER TABLE public.users ADD CONSTRAINT users_nickname_key UNIQUE (nickname);
ALTER TABLE public.users ADD CONSTRAINT users_nickname_proposal_key UNIQUE (nickname_proposal);
