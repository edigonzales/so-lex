-- Supply either an explicit version or a date. NULL for both means today.
WITH input AS (
    SELECT CAST(:bgs AS text) AS bgs, CAST(:as_of AS date) AS day,
           CAST(:version AS text) AS requested
), candidates AS (
    SELECT f.*
    FROM input p JOIN erlass e ON e.sammlung='BGS' AND e.nummer=p.bgs
    JOIN fassung f ON f.objekt=e.stamm
    WHERE (p.requested IS NOT NULL AND p.day IS NULL AND f.versionskennung=p.requested)
       OR (p.requested IS NULL AND f.gueltigab<=coalesce(p.day,current_date)
           AND (f.gueltigbisexklusiv IS NULL OR f.gueltigbisexklusiv>coalesce(p.day,current_date))
           AND (e.aufgehobenab IS NULL OR e.aufgehobenab>coalesce(p.day,current_date)))
), resolved AS (
    SELECT p.bgs, CASE WHEN p.requested IS NOT NULL AND p.day IS NOT NULL THEN 'invalid_request'
                       WHEN n=0 THEN 'no_version' WHEN n>1 THEN 'ambiguous_version'
                       ELSE 'ok' END AS status
    FROM input p CROSS JOIN (SELECT count(*) AS n FROM candidates) x
)
SELECT r.status, r.bgs, f.t_ili_tid AS version_id, f.versionskennung AS version,
       f.titel AS title, f.kurzbezeichnung AS abbreviation,
       f.gueltigab AS valid_from, f.gueltigbisexklusiv AS valid_until,
       q.adresse AS source_url, q.sha256 AS source_sha256, pdf.adresse AS print_url, q.gliederungsherkunft AS structure_origin
FROM resolved r LEFT JOIN candidates f ON r.status='ok'
LEFT JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
LEFT JOIN quelldokument pdf ON pdf.dokumentfassung=f.t_id AND pdf.rolle='Druckausgabe';
