-- One row per citation, including unresolved ones. Optional subtree within this RRB.
WITH input AS (
    SELECT CAST(:element_id AS uuid) AS root, coalesce(CAST(:full_context AS boolean),false) AS subtree
)
SELECT d.geschaeftsnummer AS rrb, g.t_ili_tid AS element_id, g.nummer AS section,
       v.t_ili_tid AS reference_id, v.art AS kind, c.t_ili_tid AS evidence_id,
       c.wortlaut AS literal, c.seitevon AS page_from, c.seitebis AS page_to,
       a.astatus AS status, a.grund AS reason, count(z.t_id) AS target_count,
       coalesce(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
           'target_id',z.t_ili_tid,'bgs',e.nummer,'rrb',target.geschaeftsnummer,'version_id',edition.t_ili_tid,
           'version',edition.versionskennung,'version_basis',z.fassungsbezug,
           'method',z.zuordnungsregel,'element_id',el.t_ili_tid,
           'kind',el.art,'number',el.nummer))
           ORDER BY string_to_array(el.pfad,'/')::integer[],z.t_ili_tid)
           FILTER (WHERE z.t_id IS NOT NULL),'[]'::jsonb) AS targets
FROM input p CROSS JOIN entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
JOIN gliederungselement g ON g.quelle=q.t_id
LEFT JOIN gliederungselement root ON root.t_ili_tid=p.root AND root.quelle=q.t_id
JOIN textabschnitt t ON t.aelement=g.t_id JOIN fundstelle c ON c.textquelle=t.t_id
JOIN verweis v ON v.zitatstelle=c.t_id
LEFT JOIN aufloesung a ON a.ausgangsverweis=v.t_id
LEFT JOIN verweisziel z ON z.aufloesungref=a.t_id
LEFT JOIN erlass e ON e.stamm=z.referenziertesobjekt
LEFT JOIN entscheid target ON target.entscheidstamm=z.referenziertesobjekt
LEFT JOIN fassung edition ON edition.t_id=z.referenziertefassung
LEFT JOIN gliederungselement el ON el.t_id=z.referenzierteselement
WHERE d.art='RRB' AND d.geschaeftsnummer=CAST(:rrb AS text)
  AND (p.root IS NULL OR g.t_id=root.t_id OR (p.subtree AND g.pfad LIKE root.pfad||'/%'))
GROUP BY d.t_id,g.t_id,t.t_id,c.t_id,v.t_id,a.t_id
ORDER BY string_to_array(g.pfad,'/')::integer[],t.aposition,c.beginn,v.t_ili_tid;
