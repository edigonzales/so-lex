DO $fresh$
BEGIN
    IF to_regnamespace('${dbSchema}') IS NOT NULL THEN
        RAISE EXCEPTION 'Schema % already exists. Choose a fresh schema.', '${dbSchema}';
    END IF;
END
$fresh$;

CREATE EXTENSION IF NOT EXISTS postgis WITH SCHEMA public;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp" WITH SCHEMA public;

-- The SQL linker uses these schema-qualified functions.
SELECT public.uuid_generate_v5(public.uuid_ns_url(), 'so-lex:preflight');
