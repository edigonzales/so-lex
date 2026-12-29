-- Search proven targets, including their descendants. A law-only hit cannot prove a provision.
WITH input AS (
    SELECT CAST(:bgs AS text) AS bgs, CAST(:version AS text) AS version,
           CAST(:kind AS text) AS kind,
           lower(regexp_replace(rtrim(trim(CAST(:number AS text)),'.)'), '[[:space:]]+', '', 'g')) AS num,
           regexp_replace(rtrim(trim(CAST(:paragraph AS text)),'.)'), '[[:space:]]+', '', 'g') AS para
), requested AS (
    SELECT f.t_id AS edition, e.nummer AS bgs, g.quelle, g.pfad
    FROM fassung f JOIN erlass e ON e.stamm=f.objekt AND e.sammlung='BGS'
    JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
    JOIN gliederungselement g ON g.quelle=q.t_id
    WHERE f.t_ili_tid=CAST(:version_id AS uuid) AND g.t_ili_tid=CAST(:element_id AS uuid)
      AND g.art IN ('Paragraph','Artikel','Absatz','Buchstabe','Ziffer')
), targets AS (
    SELECT z.*, f.versionskennung, f.t_ili_tid AS version_id, g.pfad, g.quelle, g.t_ili_tid AS element_id
    FROM input p LEFT JOIN requested u ON p.bgs IS NULL
    JOIN erlass e ON e.nummer=coalesce(p.bgs,u.bgs) AND e.sammlung='BGS'
    JOIN verweisziel z ON z.referenziertesobjekt=e.stamm
    LEFT JOIN fassung f ON f.t_id=z.referenziertefassung
    LEFT JOIN gliederungselement g ON g.t_id=z.referenzierteselement
    WHERE (p.bgs IS NOT NULL OR (f.t_id=u.edition AND g.quelle=u.quelle
            AND (g.pfad=u.pfad OR g.pfad LIKE u.pfad||'/%')))
      AND (p.version IS NULL OR f.versionskennung=p.version)
      AND ((p.kind IS NULL AND p.num IS NULL AND p.para IS NULL) OR EXISTS (
          SELECT FROM gliederungselement n
          WHERE n.quelle=g.quelle AND n.art=p.kind AND n.art IN ('Paragraph','Artikel')
            AND lower(regexp_replace(rtrim(trim(n.nummer),'.)'), '[[:space:]]+', '', 'g'))=p.num
            AND (g.t_id=n.t_id OR g.pfad LIKE n.pfad||'/%')
            AND (p.para IS NULL OR EXISTS (
                SELECT FROM gliederungselement sub
                WHERE sub.elternteil=n.t_id AND sub.art='Absatz'
                  AND regexp_replace(rtrim(trim(sub.nummer),'.)'), '[[:space:]]+', '', 'g')=p.para
                  AND (sub.t_id=g.t_id OR g.pfad LIKE sub.pfad||'/%')))))
)
SELECT d.geschaeftsnummer AS rrb, d.entscheiddatum AS decision_date, f.titel AS title,
       g.t_ili_tid AS source_element_id, g.nummer AS section, g.titel AS heading,
       parent.t_ili_tid AS parent_id, parent.nummer AS parent_number, parent.titel AS parent_heading,
       g.abschnittsrolle AS role, c.t_ili_tid AS evidence_id, c.wortlaut AS literal,
       c.seitevon AS page_from, c.seitebis AS page_to, v.t_ili_tid AS reference_id,
       a.astatus AS status, a.grund AS reason, z.versionskennung AS version, z.version_id, z.element_id, z.t_ili_tid AS target_id
FROM targets z JOIN aufloesung a ON a.t_id=z.aufloesungref
JOIN verweis v ON v.t_id=a.ausgangsverweis JOIN fundstelle c ON c.t_id=v.zitatstelle
JOIN textabschnitt t ON t.t_id=c.textquelle JOIN gliederungselement g ON g.t_id=t.aelement
LEFT JOIN gliederungselement parent ON parent.t_id=g.elternteil
JOIN quelldokument q ON q.t_id=g.quelle JOIN fassung f ON f.t_id=q.dokumentfassung
JOIN entscheid d ON d.entscheidstamm=f.objekt AND d.art='RRB'
ORDER BY decision_date DESC, rrb, string_to_array(g.pfad,'/')::integer[],t.aposition,c.beginn,reference_id,target_id;
