-- Literal title fragments, inclusive dates, one-based pages.
WITH input AS (
    SELECT nullif(trim(CAST(:rrb AS text)),'') AS rrb,
           lower(trim(CAST(:title AS text))) AS title,
           CAST(:from_date AS date) AS start_date, CAST(:to_date AS date) AS end_date,
           nullif(lower(trim(CAST(:department AS text))),'') AS department
), matches AS (
    SELECT d.decision_key AS rrb, d.entscheiddatum AS decision_date,
           d.federfuehrung AS department, f.titel AS title, q.adresse AS source_url,
           q.t_id AS doc
    FROM input p CROSS JOIN decision_lookup d
    JOIN fassung f ON f.objekt=d.entscheidstamm
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    WHERE (p.rrb IS NULL OR d.decision_key=p.rrb)
      AND (p.start_date IS NULL OR d.entscheiddatum>=p.start_date)
      AND (p.end_date IS NULL OR d.entscheiddatum<=p.end_date)
      AND (p.department IS NULL OR lower(d.federfuehrung)=p.department OR EXISTS (
          SELECT FROM federfuehrungskuerzel k
          WHERE lower(k.kuerzel)=p.department AND k.bezeichnung=d.federfuehrung))
      AND coalesce(d.decision_key = ANY(CAST(:allowed AS text[])), true)
      AND NOT EXISTS (SELECT FROM regexp_split_to_table(p.title,'[[:space:]]+') word
                      WHERE strpos(lower(f.titel),word)=0)
), page_rows AS (
    SELECT * FROM matches ORDER BY decision_date DESC NULLS LAST, rrb
    LIMIT 10 OFFSET 10::bigint*(greatest(CAST(:page AS integer),1)-1)
)
SELECT rrb, decision_date, department, title, source_url, total,
       EXISTS (SELECT FROM gliederungselement g JOIN textabschnitt t ON t.aelement=g.t_id
               WHERE g.quelle=m.doc AND t.inhalt ~ '[^[:space:]]') AS has_text
-- A NULL rrb carries the total when the requested page is empty.
FROM (SELECT count(*) AS total FROM matches) totals
LEFT JOIN page_rows m ON true
ORDER BY decision_date DESC NULLS LAST, rrb;
