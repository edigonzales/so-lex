-- Isolated SQL-Linker checks. Run with psql -f tests/ger/publications.sql.
\set ON_ERROR_STOP on
BEGIN;
CREATE TEMP TABLE t_ili2db_dataset AS SELECT 1 AS t_id, 'links' AS datasetname;
CREATE TEMP TABLE t_ili2db_basket AS
    SELECT 2 AS t_id, 1 AS dataset, 'SO_AGI_Legal_20261222.Links' AS topic;
CREATE TEMP TABLE entscheid (
    t_id int PRIMARY KEY, geschaeftsnummer text, entscheidsammlung text,
    entscheiddatum date DEFAULT '2014-02-25', instanz text DEFAULT 'Regierungsrat',
    art text DEFAULT 'RRB', t_ili_tid uuid DEFAULT gen_random_uuid()
);
CREATE TEMP TABLE publikationsbezug (
    t_basket int, t_datasetname text, t_ili_tid uuid, zuordnungsregel text,
    publikation int UNIQUE, originalentscheid int
);

-- Two publications, an absent original, a duplicate original number
-- (only one candidate has the correct date), and incomplete metadata.
INSERT INTO entscheid(t_id,geschaeftsnummer,entscheidsammlung) VALUES
    (1,'2014/345',NULL),(2,'2014/345','GER'),(3,'2014/345','GER'),
    (4,'2014/346','GER'),(5,'2014/347',NULL),(6,'2014/347','GER'),
    (7,'2014/347',NULL),(8,NULL,'GER'),(9,'2014/345','GER'),
    (10,'2014/345','GER'),(11,'2014/345','GER'),(12,'2014/345','GER'),
    (13,'2014/345','GER'),(14,'2014/345','OTHER');
UPDATE entscheid SET entscheiddatum='2014-02-26' WHERE t_id IN (7,9);
UPDATE entscheid SET instanz='Andere Instanz' WHERE t_id=10;
UPDATE entscheid SET art='Beschwerdeentscheid' WHERE t_id=11;
UPDATE entscheid SET entscheiddatum=NULL WHERE t_id=12;
UPDATE entscheid SET instanz=NULL WHERE t_id=13;
\ir ../../gretl/sql/link/publications.sql
DO $$
BEGIN
    IF (SELECT array_agg(publikation ORDER BY publikation) FROM publikationsbezug)
       IS DISTINCT FROM ARRAY[2,3]
       OR EXISTS (SELECT FROM publikationsbezug WHERE originalentscheid IS DISTINCT FROM 1)
       OR (SELECT count(DISTINCT t_ili_tid) FROM publikationsbezug)<>2
    THEN RAISE EXCEPTION 'Unexpected publication matching'; END IF;
END $$;
ROLLBACK;
