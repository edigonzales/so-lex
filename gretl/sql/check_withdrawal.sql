-- The job validates the business number before SQL substitution.
SET LOCAL search_path = "${dbSchema}", pg_catalog;
DO $withdraw$
DECLARE
    wanted CONSTANT text := '${rrbNumber}';
    expected CONSTANT text := 'rrb-' || replace(wanted, '/', '-');
    dataset_id bigint;
BEGIN
    SELECT t_id INTO STRICT dataset_id FROM t_ili2db_dataset WHERE datasetname = expected;
    IF (SELECT count(*) FROM entscheid WHERE art = 'RRB' AND entscheidsammlung IS NULL AND geschaeftsnummer = wanted) <> 1
       OR (SELECT count(*) FROM informationsobjekt WHERE t_datasetname = expected) <> 1
       OR (SELECT count(*) FROM entscheid WHERE t_datasetname = expected) <> 1
       OR NOT EXISTS (
           SELECT 1 FROM entscheid e
           JOIN informationsobjekt i ON i.t_id = e.entscheidstamm
           JOIN t_ili2db_basket b ON b.t_id = e.t_basket
           JOIN t_ili2db_basket c ON c.t_id = i.t_basket
           WHERE e.art = 'RRB' AND e.entscheidsammlung IS NULL AND e.geschaeftsnummer = wanted
             AND e.t_datasetname = expected AND i.t_datasetname = expected
             AND b.dataset = dataset_id AND c.dataset = dataset_id
       ) THEN
        RAISE EXCEPTION 'RRB % does not uniquely match dataset %', wanted, expected;
    END IF;
EXCEPTION
    WHEN NO_DATA_FOUND OR TOO_MANY_ROWS THEN
        RAISE EXCEPTION 'Expected exactly one dataset % for withdrawal', expected;
END
$withdraw$;
