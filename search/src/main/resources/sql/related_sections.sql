-- Compare one Erwaegung or a Buchstabe within it. IDF uses all RRB, including
-- citations outside these units. Only resolved BGS provisions enter the score.
WITH RECURSIVE edges AS (
    SELECT d.decision_key AS rrb, t.aelement AS source_node, c.t_ili_tid AS evidence,
           e.nummer AS bgs, z.referenzierteselement AS node
    FROM verweisziel z JOIN aufloesung a ON a.t_id=z.aufloesungref
    JOIN verweis v ON v.t_id=a.ausgangsverweis AND v.art='Norm'
    JOIN fundstelle c ON c.t_id=v.zitatstelle JOIN textabschnitt t ON t.t_id=c.textquelle
    JOIN gliederungselement g ON g.t_id=t.aelement JOIN quelldokument q ON q.t_id=g.quelle
    JOIN fassung f ON f.t_id=q.dokumentfassung JOIN decision_lookup d ON d.entscheidstamm=f.objekt
    JOIN erlass e ON e.stamm=z.referenziertesobjekt AND e.sammlung='BGS'
    WHERE z.referenzierteselement IS NOT NULL
), ancestors AS (
    SELECT node AS origin,node FROM edges
    UNION
    SELECT a.origin,g.elternteil FROM ancestors a JOIN gliederungselement g ON g.t_id=a.node
    WHERE g.art NOT IN ('Paragraph','Artikel') AND g.elternteil IS NOT NULL
), citations AS (
    SELECT e.rrb,e.source_node,e.evidence,'BGS '||e.bgs||' '||g.art||' '||
           lower(regexp_replace(rtrim(trim(g.nummer),'.)'), '[[:space:]]+', '', 'g')) AS label
    FROM edges e JOIN ancestors a ON a.origin=e.node JOIN gliederungselement g ON g.t_id=a.node
    WHERE g.art IN ('Paragraph','Artikel')
), weights AS (
    SELECT label, ln((SELECT count(*)::numeric FROM entscheid)
                     / count(DISTINCT rrb)) AS idf
    FROM citations GROUP BY label
), owners AS (
    -- Walk upwards from each citation. Keep the nearest letter and stop at
    -- the first Erwaegung. A letter outside any Erwaegung is ineligible.
    SELECT DISTINCT source_node, source_node AS node, NULL::bigint AS letter FROM edges
    UNION
    SELECT o.source_node, g.elternteil, coalesce(o.letter,CASE WHEN g.art='Buchstabe' THEN g.t_id END)
    FROM owners o JOIN gliederungselement g ON g.t_id=o.node
    WHERE g.art<>'Erwaegung' AND g.elternteil IS NOT NULL
), distinct_keys AS (
    SELECT c.rrb,coalesce(o.letter,o.node) AS unit,o.node AS section,c.label,
           min(c.evidence::text) AS example
    FROM citations c JOIN owners o ON o.source_node=c.source_node
    JOIN gliederungselement g ON g.t_id=o.node AND g.art='Erwaegung'
    GROUP BY c.rrb,coalesce(o.letter,o.node),o.node,c.label
), weighted AS (
    SELECT k.*,w.idf,sum(w.idf) OVER (PARTITION BY unit) AS total,
           count(*) OVER (PARTITION BY unit) AS norm_count
    FROM distinct_keys k JOIN weights w USING (label)
), pairs AS (
    SELECT b.rrb,b.unit,b.section,b.norm_count,count(*) AS shared_count,
           round(sum(a.idf),12) AS idf_score,round(sum(a.idf)/nullif(sqrt(a.total*b.total),0),12) AS similarity,
           jsonb_agg(jsonb_build_object('target',a.label,'idf',a.idf,'source_evidence',a.example,
                     'related_evidence',b.example) ORDER BY a.idf DESC, a.label COLLATE "C") AS shared
    FROM weighted a JOIN gliederungselement src ON src.t_id=a.unit
    JOIN weighted b ON b.label=a.label AND b.rrb<>a.rrb
    WHERE a.rrb=CAST(:rrb AS text) AND src.t_ili_tid=CAST(:element_id AS uuid)
    GROUP BY b.rrb,b.unit,b.section,b.norm_count,a.total,b.total HAVING sum(a.idf)>0
), best AS (
    SELECT DISTINCT ON (p.rrb) p.rrb,g.t_ili_tid AS element_id,h.t_ili_tid AS section_id,
           h.nummer AS section,CASE WHEN g.art='Buchstabe' THEN g.nummer END AS letter,
           parent.t_ili_tid AS parent_id,parent.nummer AS parent_number,
           parent.titel AS parent_heading,parent.abschnittsrolle AS parent_role,
           g.art AS kind,g.abschnittsrolle AS role,g.titel AS heading,g.pfad AS path,
           pages.page_from,pages.page_to,p.norm_count,p.shared_count,p.idf_score,p.similarity,p.shared
    FROM pairs p JOIN gliederungselement g ON g.t_id=p.unit
    JOIN gliederungselement h ON h.t_id=p.section
    LEFT JOIN gliederungselement parent ON parent.t_id=g.elternteil AND g.art='Buchstabe'
    LEFT JOIN LATERAL (
        SELECT min(t.seitevon) AS page_from,max(t.seitebis) AS page_to
        FROM textabschnitt t WHERE t.aelement=p.unit
    ) pages ON true
    ORDER BY p.rrb,p.similarity DESC,string_to_array(g.pfad,'/')::integer[]
)
SELECT b.*,d.entscheiddatum AS decision_date,f.titel AS title
FROM best b JOIN decision_lookup d ON d.decision_key=b.rrb
JOIN fassung f ON f.objekt=d.entscheidstamm
WHERE coalesce(d.decision_key = ANY(CAST(:allowed AS text[])), true)
ORDER BY similarity DESC, decision_date DESC NULLS LAST, rrb LIMIT 10;
