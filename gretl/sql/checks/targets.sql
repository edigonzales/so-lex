SET LOCAL search_path = "${dbSchema}", pg_catalog;

CREATE OR REPLACE FUNCTION m1_check_targets() RETURNS void LANGUAGE plpgsql AS $fn$
BEGIN
    IF (SELECT count(*) FROM aufloesung) <> 2 OR (SELECT count(*) FROM verweisziel) <> 2
       OR (SELECT count(*) FROM fassung) <> 4 OR (SELECT count(*) FROM fassungsbeleg) <> 4
       OR (SELECT count(*) FROM zuordnungsbeleg) <> 2 THEN
        RAISE EXCEPTION 'M1: unexpected number of resolutions, targets, editions or supporting records';
    END IF;
    IF EXISTS (
        WITH expected(number, cutoff, version, target_text) AS (VALUES
            ('2024/9001', DATE '2024-09-30', 'LexWork:1', 'Frist: ${days} Tage.'),
            ('2024/9002', DATE '2024-10-01', 'LexWork:2', 'Frist: neun Tage.'))
        SELECT * FROM expected
        EXCEPT ALL
        SELECT d.geschaeftsnummer, d.entscheiddatum, edition.versionskennung, body.inhalt
        FROM entscheid d
        JOIN fassung f ON f.objekt = d.entscheidstamm
        JOIN quelldokument q ON q.dokumentfassung = f.t_id AND q.rolle = 'Haupttext'
        JOIN gliederungselement src ON src.quelle = q.t_id
        JOIN textabschnitt t ON t.aelement = src.t_id
        JOIN fundstelle c ON c.textquelle = t.t_id
        JOIN verweis v ON v.zitatstelle = c.t_id
        JOIN aufloesung a ON a.ausgangsverweis = v.t_id AND a.astatus = 'Aufgeloest'
        JOIN verweisziel z ON z.aufloesungref = a.t_id AND z.fassungsbezug = 'AmEntscheiddatum'
        JOIN zuordnungsbeleg proof ON proof.belegziel = z.t_id
        JOIN fundstelle evidence ON evidence.t_id = proof.belegstelle
            AND evidence.textquelle = t.t_id AND evidence.wortlaut = 'BGS 999.99'
        JOIN m1_baskets b ON b.t_id = z.t_basket AND b.t_id = a.t_basket AND b.datasetname = 'links'
        JOIN kuerzelregel r ON r.t_id = z.verwendeteregel AND r.kuerzel = 'TGX'
        JOIN erlass law ON law.stamm = z.referenziertesobjekt AND law.nummer = '999.99'
        JOIN fassung edition ON edition.t_id = z.referenziertefassung AND edition.objekt = law.stamm
        JOIN quelldokument doc ON doc.dokumentfassung = edition.t_id AND doc.rolle = 'Haupttext'
        JOIN gliederungselement g ON g.quelle = doc.t_id AND g.t_id = z.referenzierteselement
        JOIN textabschnitt body ON body.aelement = g.t_id
        WHERE g.art = 'Paragraph' AND g.nummer = '18' AND c.wortlaut = '§ 18 TGX'
    ) THEN
        RAISE EXCEPTION 'M1: wrong edition, target, evidence or text at the 2024-10-01 boundary' USING ERRCODE = 'P1001';
    END IF;
END
$fn$;

DO $m1$
BEGIN
    IF EXISTS ((TABLE m1_initial EXCEPT ALL TABLE m1_unchanged)
               UNION ALL (TABLE m1_unchanged EXCEPT ALL TABLE m1_initial)) THEN
        RAISE EXCEPTION 'M1: RRB or register rows changed';
    END IF;
    IF EXISTS ((SELECT topic,t_ili_tid,datasetname FROM m1_initial_baskets
                EXCEPT ALL SELECT topic,t_ili_tid,datasetname FROM m1_baskets)
               UNION ALL (SELECT topic,t_ili_tid,datasetname FROM m1_baskets
                EXCEPT ALL SELECT topic,t_ili_tid,datasetname FROM m1_initial_baskets))
       OR NOT EXISTS (SELECT FROM m1_initial_baskets i JOIN m1_baskets b USING (t_id,t_ili_tid)
                      WHERE b.datasetname = 'links') THEN
        RAISE EXCEPTION 'M1: changed basket membership or recreated links basket';
    END IF;
    IF EXISTS (SELECT FROM fundstelle c JOIN textabschnitt t ON t.t_id = c.textquelle
               WHERE c.endeexklusiv > length(t.inhalt)
                  OR c.wortlaut <> substr(t.inhalt, c.beginn + 1, c.endeexklusiv - c.beginn)) THEN
        RAISE EXCEPTION 'M1: source text does not match citation offsets';
    END IF;
    PERFORM m1_check_targets();

    -- Swap both edition and paragraph, so even the wrong pair is internally
    -- consistent. The expected exception rolls this subtransaction back.
    BEGIN
        UPDATE verweisziel z SET referenziertefassung = other.referenziertefassung,
                                 referenzierteselement = other.referenzierteselement
        FROM verweisziel other WHERE z.t_id <> other.t_id;
        PERFORM m1_check_targets();
        RAISE EXCEPTION 'M1: swapped editions went undetected';
    EXCEPTION WHEN SQLSTATE 'P1001' THEN
        NULL;
    END;
    -- Both supporting passages have identical wording but belong to different RRBs.
    BEGIN
        UPDATE zuordnungsbeleg z SET belegstelle = other.belegstelle
        FROM zuordnungsbeleg other WHERE z.t_id <> other.t_id;
        PERFORM m1_check_targets();
        RAISE EXCEPTION 'M1: swapped supporting passages went undetected';
    EXCEPTION WHEN SQLSTATE 'P1001' THEN
        NULL;
    END;
    PERFORM m1_check_targets();
END
$m1$;
