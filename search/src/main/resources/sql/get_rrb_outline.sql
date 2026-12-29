WITH input AS (
    SELECT CAST(:number AS text) AS number, CAST(:element_id AS uuid) AS id
), nodes AS (
    SELECT g.t_id, g.t_ili_tid AS element_id, g.elternteil, g.pfad AS path,
           g.art AS kind, g.nummer AS number, g.titel AS title, g.abschnittsrolle AS role
    FROM entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    JOIN gliederungselement g ON g.quelle=q.t_id
    WHERE d.art='RRB' AND d.geschaeftsnummer=CAST(:rrb AS text)
), selection AS (
    SELECT count(*) AS n, min(g.path) AS path FROM nodes g CROSS JOIN input p
    WHERE (p.id IS NULL OR g.element_id=p.id) AND (p.number IS NULL OR g.number=p.number)
), chosen AS (
    SELECT g.* FROM nodes g CROSS JOIN input p CROSS JOIN selection s
    WHERE (p.id IS NULL AND p.number IS NULL)
       OR (s.n=1 AND (g.path=s.path OR g.path LIKE s.path||'/%'))
)
SELECT CASE WHEN s.n=0 THEN 'not_found' WHEN g.t_id IS NULL THEN 'ambiguous_element'
            ELSE 'ok' END AS status,
       g.element_id, parent.element_id AS parent_id, g.path, g.kind, g.number, g.title, g.role,
       EXISTS (SELECT 1 FROM nodes child WHERE child.elternteil=g.t_id) AS has_children,
       pages.page_from, pages.page_to
FROM selection s LEFT JOIN chosen g ON true
LEFT JOIN nodes parent ON parent.t_id=g.elternteil
LEFT JOIN (
    SELECT t.aelement, min(t.seitevon) AS page_from, max(t.seitebis) AS page_to
    FROM textabschnitt t JOIN chosen c ON c.t_id=t.aelement GROUP BY t.aelement
) pages ON pages.aelement=g.t_id
ORDER BY string_to_array(g.path,'/')::integer[];
