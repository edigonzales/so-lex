-- Address a provision in the main document of exactly one BGS edition.
-- The path to the requested node is bounded by the supplied address parts.
WITH RECURSIVE input AS (
    SELECT CAST(:version_id AS uuid) AS edition, CAST(:element_id AS uuid) AS requested,
           CAST(:kind AS text) AS kind,
           CAST(:number AS text) AS number, CAST(:paragraph AS text) AS paragraph,
           CAST(:letter AS text) AS letter, CAST(:item AS text) AS item,
           coalesce(CAST(:full_context AS boolean),false) AS full_context
), doc AS (
    SELECT q.t_id AS source, e.nummer AS bgs, f.titel AS title, f.versionskennung AS version,
           f.t_ili_tid AS version_id, f.gueltigab AS valid_from, f.gueltigbisexklusiv AS valid_until,
           q.adresse AS source_url, q.sha256 AS source_sha256, pdf.adresse AS print_url, q.gliederungsherkunft AS structure_origin
    FROM input p JOIN fassung f ON f.t_ili_tid=p.edition
    JOIN erlass e ON e.stamm=f.objekt AND e.sammlung='BGS'
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    LEFT JOIN quelldokument pdf ON pdf.dokumentfassung=f.t_id AND pdf.rolle='Druckausgabe'
), nodes AS (
    SELECT g.*, lower(regexp_replace(rtrim(btrim(g.nummer),'.)'), '[[:space:]]+', '', 'g')) AS num
    FROM doc d JOIN gliederungselement g ON g.quelle=d.source
), parts AS (
    SELECT row_number() OVER (ORDER BY seq) AS depth, x.kind,
           lower(regexp_replace(rtrim(btrim(x.value),'.)'), '[[:space:]]+', '', 'g')) AS num
    FROM input p CROSS JOIN LATERAL (VALUES
        (1,p.kind,p.number),(2,'Absatz',p.paragraph),(3,'Buchstabe',p.letter),(4,'Ziffer',p.item)
    ) x(seq,kind,value)
    WHERE seq=1 OR x.value IS NOT NULL
), walk AS (
    SELECT n.t_id AS root, n.t_id AS node, a.depth
    FROM parts a JOIN nodes n ON n.art=a.kind AND n.num=a.num
    WHERE a.depth=1 AND a.kind IN ('Paragraph','Artikel')
    UNION ALL
    SELECT w.root,n.t_id,a.depth
    FROM walk w JOIN parts a ON a.depth=w.depth+1
    JOIN nodes n ON n.elternteil=w.node AND n.art=a.kind AND n.num=a.num
), candidates AS (
    SELECT root,node FROM walk WHERE depth=(SELECT count(*) FROM parts)
    UNION ALL
    -- The UUID must belong to this edition's main document. Resolve its enclosing norm.
    SELECT r.t_id,n.t_id FROM input p JOIN nodes n ON n.t_ili_tid=p.requested
    JOIN nodes r ON r.art IN ('Paragraph','Artikel')
                AND (n.t_id=r.t_id OR n.pfad LIKE r.pfad||'/%')
    UNION ALL
    -- PDF windows without any provision structure point to a real text-bearing node.
    SELECT n.t_id,n.t_id FROM input p JOIN nodes n ON n.t_ili_tid=p.requested
    WHERE NOT EXISTS (SELECT FROM nodes WHERE art IN ('Paragraph','Artikel'))
      AND EXISTS (SELECT FROM textabschnitt t WHERE t.aelement=n.t_id)
), matches AS (
    SELECT count(*) AS hits,min(root) AS root,min(node) AS node FROM candidates
), selection AS (
    SELECT r.art AS root_kind, r.titel AS heading, n.pfad AS requested_path,
           n.t_ili_tid AS requested_id,
           CASE WHEN p.full_context THEN r.pfad ELSE n.pfad END AS start_path,
           CASE WHEN NOT EXISTS (SELECT FROM doc) THEN 'no_version'
                WHEN p.requested IS NULL AND m.hits=0 AND NOT EXISTS (
                    SELECT FROM nodes WHERE art IN ('Paragraph','Artikel') AND nummer IS NOT NULL
                ) THEN 'no_structure'
                WHEN m.hits=0 THEN 'no_element'
                WHEN m.hits>1 THEN 'ambiguous_element'
                WHEN r.aufgehoben OR n.aufgehoben THEN 'repealed'
                WHEN EXISTS (SELECT FROM textabschnitt t WHERE t.aelement=r.t_id
                    AND btrim(t.inhalt) ~ '^(§|Art[.]?)[[:space:]]*[0-9a-z]+[.*[:space:]]*(…|[.]{3})$')
                  THEN 'no_text'
                ELSE 'ok' END AS status
    FROM input p CROSS JOIN matches m
    LEFT JOIN nodes n ON m.hits=1 AND n.t_id=m.node
    LEFT JOIN nodes r ON m.hits=1 AND r.t_id=m.root
)
SELECT s.status,s.root_kind,d.bgs,d.title,d.version_id,d.version,d.valid_from,d.valid_until,
       p.kind,p.number,p.paragraph,p.letter,p.item,s.heading,s.requested_id,
       n.t_ili_tid AS element_id,n.art AS element_kind,n.nummer AS element_number,n.pfad AS path,
       (n.pfad=s.requested_path OR n.pfad LIKE s.requested_path||'/%') AS in_selection,
       t.t_ili_tid AS text_id,t.inhalt AS original,t.seitevon AS page_from,t.seitebis AS page_to,
       d.source_url,d.source_sha256,d.print_url,d.structure_origin
FROM selection s CROSS JOIN input p LEFT JOIN doc d ON true
LEFT JOIN nodes n ON s.status='ok' AND (n.pfad=s.start_path OR
    (s.root_kind IN ('Paragraph','Artikel') AND n.pfad LIKE s.start_path||'/%'))
LEFT JOIN textabschnitt t ON t.aelement=n.t_id
ORDER BY string_to_array(n.pfad,'/')::integer[] || t.aposition::integer;
