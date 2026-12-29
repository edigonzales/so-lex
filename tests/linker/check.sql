-- Postconditions for a complete pilot run. Read-only, no fixtures required.
-- psql -v ON_ERROR_STOP=1 -v schema=solex -f tests/linker/check.sql
BEGIN READ ONLY;
SET LOCAL search_path = :"schema", pg_catalog;

DO $checks$
BEGIN
    IF EXISTS (
        SELECT v.t_id FROM verweis v
        LEFT JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        GROUP BY v.t_id HAVING count(a.t_id)<>1
    ) THEN RAISE EXCEPTION 'Expected one resolution per citation'; END IF;

    IF EXISTS (
        SELECT FROM aufloesung a
        WHERE (a.astatus='Aufgeloest')<>(a.grund IS NULL)
           OR (a.astatus IN ('Aufgeloest','TeilweiseAufgeloest'))<>
              EXISTS (SELECT FROM verweisziel z WHERE z.aufloesungref=a.t_id)
    ) THEN RAISE EXCEPTION 'Inconsistent status, reason or targets'; END IF;

    IF EXISTS (
        SELECT FROM verweisziel z
        LEFT JOIN fassung f ON f.t_id=z.referenziertefassung
        LEFT JOIN gliederungselement g ON g.t_id=z.referenzierteselement
        LEFT JOIN quelldokument q ON q.t_id=g.quelle
        WHERE (z.fassungsbezug IS NULL)<>(f.t_id IS NULL)
           OR f.objekt<>z.referenziertesobjekt
           OR (g.t_id IS NOT NULL AND (q.dokumentfassung IS DISTINCT FROM f.t_id
                                        OR q.rolle<>'Haupttext' OR g.aufgehoben))
           OR (z.zuordnungsregel LIKE 'OFFICIAL%' AND NOT EXISTS
               (SELECT FROM fassungsbeleg b WHERE b.belegtesziel=z.t_id))
           OR ((z.zuordnungsregel LIKE 'DOCUMENT_DEFINITION%' OR z.zuordnungsregel LIKE 'DOCUMENT_LAW_NUMBER%') AND NOT EXISTS
               (SELECT FROM zuordnungsbeleg b WHERE b.belegziel=z.t_id))
    ) THEN RAISE EXCEPTION 'Target or evidence inconsistent with edition'; END IF;

    IF EXISTS (
        SELECT FROM fassungsbeleg b JOIN verweisziel z ON z.t_id=b.belegtesziel
        JOIN fassung f ON f.t_id=b.belegfassung
        JOIN fassung target ON target.t_id=z.referenziertefassung
        WHERE f.objekt<>z.referenziertesobjekt OR f.titel<>target.titel
    ) THEN RAISE EXCEPTION 'Evidence is from another law or title'; END IF;

    IF EXISTS (
        SELECT t_ili_tid FROM (
            SELECT t_ili_tid FROM aufloesung UNION ALL SELECT t_ili_tid FROM verweisziel
        ) ids GROUP BY t_ili_tid HAVING count(*)>1 OR t_ili_tid IS NULL
    ) THEN RAISE EXCEPTION 'Duplicate or missing link UUID'; END IF;
END
$checks$;
SELECT astatus, count(*) FROM aufloesung GROUP BY astatus ORDER BY astatus;
ROLLBACK;
