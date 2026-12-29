SET LOCAL search_path = "${dbSchema}", pg_catalog;

CREATE VIEW m1_baskets AS
SELECT b.t_id, b.topic, b.t_ili_tid, d.datasetname
FROM t_ili2db_basket b JOIN t_ili2db_dataset d ON b.dataset = d.t_id;

DO $m1$
BEGIN
    IF (SELECT array_agg(datasetname::text ORDER BY datasetname) FROM t_ili2db_dataset)
        IS DISTINCT FROM ARRAY['bgs-999-99','kuerzelregister','links','rrb-2024-9001','rrb-2024-9002']
       OR (SELECT count(*) FROM m1_baskets) <> 13
       OR (SELECT count(*) FROM m1_baskets WHERE datasetname = 'links') <> 1
       OR NOT EXISTS (SELECT FROM m1_baskets WHERE datasetname = 'links'
           AND topic = 'SO_AGI_Legal_20261222.Links'
           AND t_ili_tid = '00000000-0000-4000-8000-000000000100') THEN
        RAISE EXCEPTION 'M1: unexpected datasets or baskets';
    END IF;
    IF (SELECT count(*) FROM verweis) <> 2 OR EXISTS (SELECT FROM aufloesung)
       OR EXISTS (SELECT FROM verweisziel) OR EXISTS (SELECT FROM zuordnungsbeleg)
       OR EXISTS (SELECT FROM fassungsbeleg) THEN
        RAISE EXCEPTION 'M1: expected two independent citations and empty links';
    END IF;
    -- Both RRB fixtures carry two different hints on the first page.
    IF (SELECT count(*) FROM seitenhinweis) <> 4 OR EXISTS (
        SELECT FROM quelldokument q
        JOIN m1_baskets b ON b.t_id = q.t_basket
        LEFT JOIN seitenhinweis h ON h.quelle = q.t_id AND h.seite = 1
        WHERE b.datasetname LIKE 'rrb-%' AND q.rolle = 'Haupttext'
        GROUP BY q.t_id
        HAVING array_agg(h.art::text ORDER BY h.art) <> ARRAY['Ersatzzeichen','WenigText']
    ) THEN
        RAISE EXCEPTION 'M1: expected both page hint types on each RRB';
    END IF;
END
$m1$;

-- Compare model data across schemas. Replace each local FK (including basket)
-- by the TID/BID it points to. Keep rows of anonymous n:m tables as a multiset.
CREATE FUNCTION m1_snapshot(src name, physical boolean DEFAULT false)
RETURNS TABLE (relation_name text, row_data jsonb) LANGUAGE plpgsql AS $fn$
DECLARE
    tbl record;
    refs text;
    mismatch boolean;
BEGIN
    FOR tbl IN
        SELECT c.oid, c.relname FROM pg_class c
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 't_basket'
        WHERE c.relnamespace = src::regnamespace AND c.relkind = 'r'
    LOOP
        SELECT string_agg(format(
            'jsonb_build_object(%L, (SELECT t_ili_tid FROM %I.%I WHERE t_id = x.%I))',
            col.attname, src, dest.relname, col.attname), ' || ')
        INTO refs
        FROM pg_constraint fk JOIN pg_class dest ON dest.oid = fk.confrelid
        JOIN pg_attribute col ON col.attrelid = fk.conrelid AND col.attnum = fk.conkey[1]
        WHERE fk.contype = 'f' AND fk.conrelid = tbl.oid;
        IF refs IS NULL THEN
            RAISE EXCEPTION 'Missing foreign keys on %', tbl.relname;
        END IF;
        -- The combined transfer has one new dataset name. Verify it against its
        -- basket locally before comparing portable attributes and references.
        EXECUTE format('SELECT EXISTS (SELECT FROM %I.%I x
            JOIN %I.t_ili2db_basket b ON b.t_id = x.t_basket
            JOIN %I.t_ili2db_dataset d ON d.t_id = b.dataset
            WHERE x.t_datasetname IS DISTINCT FROM d.datasetname)',
            src, tbl.relname, src, src) INTO mismatch;
        IF mismatch THEN
            RAISE EXCEPTION 'Inconsistent dataset name on %', tbl.relname;
        END IF;
        RETURN QUERY EXECUTE format('SELECT %L::text, %s FROM %I.%I x', tbl.relname,
            CASE WHEN physical THEN 'to_jsonb(x)' ELSE '(to_jsonb(x) - ''t_id'' - ''t_datasetname'') || ' || refs END,
            src, tbl.relname);
    END LOOP;
END
$fn$;

CREATE TABLE m1_initial_baskets AS SELECT * FROM m1_baskets;
CREATE VIEW m1_unchanged AS
SELECT s.* FROM m1_snapshot('${dbSchema}', true) s
JOIN m1_baskets b ON b.t_id = (s.row_data->>'t_basket')::bigint
WHERE b.datasetname IN ('kuerzelregister','rrb-2024-9001','rrb-2024-9002');
CREATE TABLE m1_initial AS SELECT * FROM m1_unchanged;

-- The correction replaces only the first edition's source, element and text.
-- Keep both edition identities and the full second edition as the reference.
CREATE TABLE m1_stable_law AS
SELECT s.* FROM m1_snapshot('${dbSchema}') s
JOIN m1_baskets b ON b.t_ili_tid::text = s.row_data->>'t_basket'
WHERE b.datasetname = 'bgs-999-99'
  AND s.row_data->>'t_ili_tid' NOT IN ('00000000-0000-4000-8000-000000000320',
        '00000000-0000-4000-8000-000000000330', '00000000-0000-4000-8000-000000000340');
