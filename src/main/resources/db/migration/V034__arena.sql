-- The arena: teams of five characters fight those of other players, who may be away (see the README, « Arène »). To play
-- before the engine that uses these tables is deployed; create_db.sql of treasure-inc-conf already includes them. The
-- engine before ignores them. A week is named by its Monday. The times are UTC, the days those of Europe/Paris.

-- The team of a player, which attacks and defends itself: its characters, the two in front first, their skills and a
-- copy of their stats. It is carried over from a week to the next one: week is the one the player last chose it.
CREATE TABLE public.arena_teams (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    week date NOT NULL,
    team jsonb NOT NULL,
    -- to find opponents: never shown to anyone
    power double precision NOT NULL,
    -- the last attack suffered that the player has seen (arena_fights.id)
    seen_fight integer DEFAULT 0 NOT NULL,
    updatedat timestamp without time zone NOT NULL
);

CREATE INDEX arena_teams_power_idx ON public.arena_teams (power);

-- What a player did in a week. pointsat: when it reached its points, the first one there is ahead; chests: a bit for
-- each chest opened.
CREATE TABLE public.arena_scores (
    week date NOT NULL,
    user_id integer NOT NULL REFERENCES public.users (id) ON DELETE CASCADE,
    points integer DEFAULT 0 NOT NULL,
    pointsat timestamp without time zone,
    attacks integer DEFAULT 0 NOT NULL,
    attack_day date,
    attacks_today integer DEFAULT 0 NOT NULL,
    defense_day date,
    defense_today integer DEFAULT 0 NOT NULL,
    chests integer DEFAULT 0 NOT NULL,
    PRIMARY KEY (week, user_id)
);

-- The opponents proposed to a player, until it attacks one of them or until the end of the day.
CREATE TABLE public.arena_draws (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    id character varying(36) NOT NULL,
    day date NOT NULL,
    used boolean DEFAULT false NOT NULL,
    opponents jsonb NOT NULL
);

-- The fights. token: the opponent attacked, once; defender_id: null for a team that is not of a player; seed: to play
-- the same fight again. The old ones are deleted when a week is closed.
CREATE TABLE public.arena_fights (
    id serial PRIMARY KEY,
    token character varying(40) NOT NULL UNIQUE,
    attacker_id integer NOT NULL REFERENCES public.users (id) ON DELETE CASCADE,
    defender_id integer REFERENCES public.users (id) ON DELETE CASCADE,
    week date NOT NULL,
    at timestamp without time zone NOT NULL,
    level character varying(16) NOT NULL,
    win boolean NOT NULL,
    points integer NOT NULL,
    defense_points integer NOT NULL,
    attackers jsonb NOT NULL,
    defenders jsonb NOT NULL,
    seed bigint NOT NULL
);

CREATE INDEX arena_fights_defender_idx ON public.arena_fights (defender_id, id);
CREATE INDEX arena_fights_attacker_idx ON public.arena_fights (attacker_id);
CREATE INDEX arena_fights_at_idx ON public.arena_fights (at);

-- The weeks whose prizes were given: a week is closed once.
CREATE TABLE public.arena_weeks (
    week date PRIMARY KEY,
    closedat timestamp without time zone NOT NULL
);

ALTER TABLE public.arena_teams OWNER TO treasure_inc;
ALTER TABLE public.arena_scores OWNER TO treasure_inc;
ALTER TABLE public.arena_draws OWNER TO treasure_inc;
ALTER TABLE public.arena_fights OWNER TO treasure_inc;
ALTER TABLE public.arena_weeks OWNER TO treasure_inc;
