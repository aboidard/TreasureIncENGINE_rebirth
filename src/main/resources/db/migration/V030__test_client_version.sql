-- The version of the Unity client under internal test on the Play Store: it plays on the DEV server, the others on
-- production. Null: none. Set from Maestro, and read by the client on the settings of production only. The engine before
-- does not know the column and keeps working. create_db.sql of treasure-inc-conf already includes it.

ALTER TABLE public.app_settings ADD COLUMN testclientversion character varying(32);
