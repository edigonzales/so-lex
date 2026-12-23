SET LOCAL search_path = "${dbSchema}", pg_catalog;
CREATE TABLE "${dbSchema}".m1_corrected AS SELECT * FROM "${dbSchema}".m1_snapshot('${dbSchema}');

DO $m1$
BEGIN
    IF EXISTS (TABLE m1_stable_law EXCEPT ALL TABLE m1_corrected)
       OR EXISTS (SELECT FROM m1_corrected WHERE row_data->>'t_ili_tid' IN
            ('00000000-0000-4000-8000-000000000320', '00000000-0000-4000-8000-000000000330',
             '00000000-0000-4000-8000-000000000340'))
       OR (SELECT count(*) FROM m1_corrected) <> 48 THEN
        RAISE EXCEPTION 'M1: correction changed stable law data or left obsolete records';
    END IF;
END
$m1$;
