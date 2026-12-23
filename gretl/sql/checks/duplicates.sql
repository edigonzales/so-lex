SET LOCAL search_path = "${dbSchema}", pg_catalog;

-- Give every duplicate a fresh technical ID and TID. Only the specified
-- composite key may cause the rejection. Roll back the helper rows as well.
DO $m1$
DECLARE
    probe record;
    violated text;
BEGIN
    IF (SELECT count(*) FROM seitenhinweis) <> 4 THEN
        RAISE EXCEPTION 'M1: expected two different hints per page for two sources';
    END IF;
    BEGIN
        INSERT INTO normteil (t_basket, normverweis, aposition, art, nummer)
        SELECT t_basket, t_id, 1, 'Absatz', '1' FROM verweis;

        FOR probe IN SELECT * FROM (VALUES
            ('gliederungselement', 'quelle, pfad, aposition, art', 'element_path'),
            ('fundstelle', 'textquelle, beginn, endeexklusiv, wortlaut', 'text_span'),
            ('seitenhinweis', 'quelle, seite, art', 'page_hint'),
            ('normteil', 'normverweis, aposition, art, nummer', 'part_position')
        ) AS cases(tbl, fields, constraint_name)
        LOOP
            BEGIN
                EXECUTE format('INSERT INTO %I (t_basket, t_ili_tid, %s)
                    SELECT t_basket, gen_random_uuid(), %s FROM %I LIMIT 1',
                    probe.tbl, probe.fields, probe.fields, probe.tbl);
                RAISE EXCEPTION 'M1: duplicate not rejected by %', probe.constraint_name;
            EXCEPTION WHEN unique_violation THEN
                GET STACKED DIAGNOSTICS violated = CONSTRAINT_NAME;
                IF violated <> probe.constraint_name THEN RAISE; END IF;
            END;
        END LOOP;
        RAISE SQLSTATE 'P1002';
    EXCEPTION WHEN SQLSTATE 'P1002' THEN
        NULL;
    END;
END
$m1$;
