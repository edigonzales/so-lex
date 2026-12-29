-- Select exactly one root by number or UUID. No arbitrary choice for duplicate numbers.
WITH input AS (
    SELECT CAST(:number AS text) AS number, CAST(:element_id AS uuid) AS id,
           coalesce(CAST(:full_context AS boolean),false) AS subtree
), nodes AS (
    SELECT g.*, q.adresse AS url, q.sha256 AS digest, d.geschaeftsnummer AS rrb
    FROM entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    JOIN gliederungselement g ON g.quelle=q.t_id
    WHERE d.art='RRB' AND d.geschaeftsnummer=CAST(:rrb AS text)
), selection AS (
    SELECT count(*) AS n, min(g.pfad) AS path FROM nodes g CROSS JOIN input p
    WHERE (p.number IS NULL AND g.t_ili_tid=p.id) OR (p.id IS NULL AND g.nummer=p.number)
), chosen AS (
    SELECT g.*, t.t_ili_tid AS text_id, t.inhalt, t.seitevon, t.seitebis, t.aposition AS text_order
    FROM selection s CROSS JOIN input p
    JOIN nodes g ON s.n=1 AND (g.pfad=s.path OR (p.subtree AND g.pfad LIKE s.path||'/%'))
    JOIN textabschnitt t ON t.aelement=g.t_id
)
SELECT CASE WHEN (p.number IS NULL)=(p.id IS NULL) THEN 'invalid_input'
            WHEN s.n=0 THEN 'not_found' WHEN s.n>1 THEN 'ambiguous_element'
            WHEN g.text_id IS NULL THEN 'no_text' ELSE 'ok' END AS status,
       g.rrb, g.t_ili_tid AS element_id, g.nummer AS number, g.titel AS heading,
       g.abschnittsrolle AS role, g.text_id, g.inhalt AS original,
       g.seitevon AS page_from, g.seitebis AS page_to, g.url AS source_url, g.digest AS source_sha256
FROM selection s CROSS JOIN input p
LEFT JOIN chosen g ON true
ORDER BY string_to_array(g.pfad,'/')::integer[],g.text_order;
