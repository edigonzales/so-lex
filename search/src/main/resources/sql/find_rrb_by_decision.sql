-- RRB require a resolved link. External judgments are identified by the citation itself.
WITH input AS (
    SELECT CAST(:rrb AS text) AS rrb, CAST(:court AS text) AS court,
           CAST(:decision_number AS text) AS decision_number, CAST(:collection AS text) AS collection,
           CAST(:volume AS text) AS volume, CAST(:division AS text) AS division,
           CAST(:page_number AS integer) AS page_number, CAST(:year AS integer) AS year,
           CAST(:number AS text) AS publication_number, CAST(:consideration AS text) AS consideration
), selected AS (
    SELECT a.ausgangsverweis AS id, a.astatus AS status, a.grund AS reason, z.t_ili_tid AS target_id
    FROM input p JOIN decision_lookup target ON target.decision_key=p.rrb
    JOIN verweisziel z ON z.referenziertesobjekt=target.entscheidstamm
    JOIN aufloesung a ON a.t_id=z.aufloesungref
    JOIN verweis v ON v.t_id=a.ausgangsverweis AND v.art IN ('Entscheid','PublizierterEntscheid')
    UNION ALL
    SELECT v.t_id, NULL, NULL, NULL
    FROM input p CROSS JOIN verweis v
    WHERE (v.art='Entscheid' AND v.zitierteentscheidart='Gerichtsentscheid'
           AND v.zitierteinstanz=p.court AND v.geschaeftsnummer=p.decision_number)
       OR (v.art='PublizierterEntscheid' AND v.entscheidsammlung=p.collection AND (
            -- Some PDFs use a lower-case L for the Roman I. Keep the evidence untouched.
            (p.collection='BGE' AND v.band=p.volume AND v.publikationsseite=p.page_number
             AND replace(v.abteilung,'l','I')=replace(p.division,'l','I'))
            OR (p.collection IN ('SOG','BVGE') AND v.publikationsjahr=p.year
                AND v.publikationsnummer=p.publication_number)))
)
SELECT d.decision_key AS rrb, d.entscheiddatum AS decision_date, f.titel AS title,
       g.t_ili_tid AS source_element_id, g.nummer AS section, g.titel AS heading,
       parent.t_ili_tid AS parent_id, parent.nummer AS parent_number, parent.titel AS parent_heading,
       g.abschnittsrolle AS role, c.t_ili_tid AS evidence_id, c.wortlaut AS literal,
       c.seitevon AS page_from, c.seitebis AS page_to, v.t_ili_tid AS reference_id,
       s.status, s.reason, s.target_id, coalesce(detail.items,'[]'::jsonb) AS considerations
FROM input p CROSS JOIN selected s JOIN verweis v ON v.t_id=s.id
JOIN fundstelle c ON c.t_id=v.zitatstelle JOIN textabschnitt t ON t.t_id=c.textquelle
JOIN gliederungselement g ON g.t_id=t.aelement
LEFT JOIN gliederungselement parent ON parent.t_id=g.elternteil
JOIN quelldokument q ON q.t_id=g.quelle JOIN fassung f ON f.t_id=q.dokumentfassung
JOIN decision_lookup d ON d.entscheidstamm=f.objekt
LEFT JOIN LATERAL (
    SELECT jsonb_agg(jsonb_build_object('number',e.gliederungsnummer,'literal',ec.wortlaut,
                     'evidence_id',ec.t_ili_tid) ORDER BY ec.beginn,e.t_ili_tid) AS items
    FROM verweis e JOIN fundstelle ec ON ec.t_id=e.zitatstelle
    WHERE e.bezugsentscheid=v.t_id AND e.art='Gliederungsstelle' AND e.zitierform='Erwaegung'
      AND (p.consideration IS NULL OR e.gliederungsnummer=p.consideration)
) detail ON true
WHERE d.decision_key IS DISTINCT FROM p.rrb
  AND (p.consideration IS NULL OR detail.items IS NOT NULL)
ORDER BY decision_date DESC NULLS LAST, rrb, string_to_array(g.pfad,'/')::integer[],t.aposition,c.beginn,reference_id,target_id;
