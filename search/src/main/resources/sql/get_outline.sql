-- NULL root_id selects the whole edition. A subtree includes its root.
WITH input AS (
    SELECT CAST(:version_id AS uuid) AS edition, CAST(:root_id AS uuid) AS root
), nodes AS (
    SELECT g.*
    FROM input p JOIN fassung f ON f.t_ili_tid=p.edition
    JOIN erlass e ON e.stamm=f.objekt AND e.sammlung='BGS'
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    JOIN gliederungselement g ON g.quelle=q.t_id
    WHERE g.art IN ('Teil','Kapitel','Abschnitt','Artikel','Paragraph')
)
SELECT n.t_ili_tid AS element_id, parent.t_ili_tid AS parent_id,
       n.art AS kind, n.nummer AS number, n.titel AS title,
       n.pfad AS path, n.aufgehoben AS repealed
FROM nodes n CROSS JOIN input p
LEFT JOIN nodes parent ON parent.t_id=n.elternteil
LEFT JOIN nodes root ON root.t_ili_tid=p.root
WHERE p.root IS NULL OR n.t_id=root.t_id OR n.pfad LIKE root.pfad||'/%'
ORDER BY string_to_array(n.pfad,'/')::integer[];
