-- The private keys of the users are no longer stored in clear: users.private_key holds 'sha256$<salt>$<hash>', where
-- salt is 16 random bytes drawn for each user and hash is SHA-256(salt || key), both in lowercase hex (104 characters).
-- The engine computes the same value (PrivateKeyHash.java), and checks a key by reading the user by its public key.
--
-- To run once on an existing database, AFTER the engine that hashes the keys (and the matching Maestro) is deployed:
-- an older engine compares the keys in clear and could no longer log anybody in. The new engine still accepts a key
-- in clear and hashes it at the next login, so the players never notice the switch. The script may be run again:
-- it only hashes the keys still in clear. create_db.sql of treasure-inc-conf already includes it.
-- Nothing to do in Redis: the sessions hash the key on their own and the engine updates the older ones.

BEGIN;

-- gen_random_bytes: a trusted extension since PostgreSQL 13, the owner of the database may create it
CREATE EXTENSION IF NOT EXISTS pgcrypto;

ALTER TABLE public.users ALTER COLUMN private_key TYPE character varying(128);

-- one salt per user, drawn once in the subquery and used both in the stored value and in the hash
UPDATE public.users u
SET private_key = 'sha256$' || encode(s.salt, 'hex') || '$'
                  || encode(sha256(s.salt || convert_to(u.private_key, 'UTF8')), 'hex')
FROM (SELECT id, gen_random_bytes(16) AS salt FROM public.users WHERE private_key NOT LIKE 'sha256$%') s
WHERE u.id = s.id;

-- from now on a key in clear cannot be written by mistake
ALTER TABLE public.users DROP CONSTRAINT IF EXISTS users_private_key_hashed;
ALTER TABLE public.users ADD CONSTRAINT users_private_key_hashed CHECK (private_key LIKE 'sha256$%');

COMMIT;
