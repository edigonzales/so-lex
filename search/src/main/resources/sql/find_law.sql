-- Prefer official evidence within a law. Return all distinct candidate laws.
WITH input AS (
    SELECT lower(btrim(CAST(:query AS text))) AS term
), names AS (
    SELECT i.t_id AS obj, i.titel, e.kurzbezeichnung
    FROM informationsobjekt i JOIN erlass e ON e.stamm=i.t_id
    UNION ALL
    SELECT f.objekt, f.titel, f.kurzbezeichnung FROM fassung f
), matches AS (
    SELECT e.stamm AS obj, 1 AS priority, 'BGS' AS origin, e.nummer AS value
    FROM input p JOIN erlass e ON e.nummer=regexp_replace(p.term,'^bgs\s+', '')
    UNION ALL
    SELECT n.obj, 2, 'Titel', n.titel FROM names n JOIN input p ON lower(n.titel)=p.term
    UNION ALL
    SELECT n.obj, 3, 'Kurzbezeichnung', n.kurzbezeichnung
    FROM names n JOIN input p ON lower(n.kurzbezeichnung)=p.term
    UNION ALL
    SELECT n.obj, 4, 'Kurzbezeichnung', btrim(part)
    FROM names n CROSS JOIN LATERAL unnest(string_to_array(n.kurzbezeichnung,',')) part
    JOIN input p ON lower(btrim(part))=p.term
    UNION ALL
    SELECT e.stamm, 5, 'Register', k.kuerzel
    FROM input p JOIN kuerzelregel k ON lower(k.kuerzel)=p.term
    JOIN erlass e ON e.sammlung=k.sammlung AND e.nummer=k.erlassnummer
)
SELECT DISTINCT ON (e.nummer) i.t_ili_tid AS law_id, e.nummer AS bgs, i.titel AS title,
       e.kurzbezeichnung AS abbreviation, e.erlassdatum AS enacted,
       e.inkrafttreten AS effective, e.aufgehobenab AS repealed,
       m.origin AS matched_by, m.value AS matched_value
FROM matches m JOIN erlass e ON e.stamm=m.obj JOIN informationsobjekt i ON i.t_id=e.stamm
WHERE e.sammlung='BGS' AND btrim(m.value)<>''
ORDER BY e.nummer,m.priority,m.value;
