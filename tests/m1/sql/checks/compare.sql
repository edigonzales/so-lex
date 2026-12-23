SET LOCAL search_path = "${dbSchema}", pg_catalog;

DO $m1$
DECLARE
    mismatch record;
BEGIN
    IF EXISTS ((SELECT topic,t_ili_tid FROM t_ili2db_basket
                EXCEPT ALL SELECT topic,t_ili_tid FROM "${dbSchema}_copy".t_ili2db_basket)
               UNION ALL (SELECT topic,t_ili_tid FROM "${dbSchema}_copy".t_ili2db_basket
                EXCEPT ALL SELECT topic,t_ili_tid FROM t_ili2db_basket)) THEN
        RAISE EXCEPTION 'M1: basket mismatch after export/import';
    END IF;
    WITH snapshots AS (
        SELECT 'repeat' AS stage, * FROM m1_snapshot('${dbSchema}')
        UNION ALL SELECT 'readBack', * FROM m1_snapshot('${dbSchema}_copy')
    ), expected AS (
        SELECT stage, m.* FROM m1_corrected m CROSS JOIN (VALUES ('repeat'), ('readBack')) s(stage)
    )
    SELECT * INTO mismatch FROM (
        (TABLE snapshots EXCEPT ALL TABLE expected)
        UNION ALL (TABLE expected EXCEPT ALL TABLE snapshots)
    ) delta LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'M1: % mismatch in %: %', mismatch.stage, mismatch.relation_name, mismatch.row_data;
    END IF;
END
$m1$;
SELECT relation_name, count(*) FROM m1_corrected GROUP BY relation_name ORDER BY relation_name;
