-- One vote per distinct provision or cited decision, weighted by document frequency.
WITH RECURSIVE edges AS (
    SELECT d.decision_key AS rrb, c.t_ili_tid AS evidence, e.nummer AS bgs,
           z.referenzierteselement AS node, target.decision_key AS decision
    FROM verweisziel z JOIN aufloesung a ON a.t_id=z.aufloesungref
    JOIN verweis v ON v.t_id=a.ausgangsverweis
    JOIN fundstelle c ON c.t_id=v.zitatstelle JOIN textabschnitt t ON t.t_id=c.textquelle
    JOIN gliederungselement g ON g.t_id=t.aelement JOIN quelldokument q ON q.t_id=g.quelle
    JOIN fassung f ON f.t_id=q.dokumentfassung JOIN decision_lookup d ON d.entscheidstamm=f.objekt
    LEFT JOIN erlass e ON e.stamm=z.referenziertesobjekt AND e.sammlung='BGS'
    LEFT JOIN decision_lookup target ON target.entscheidstamm=z.referenziertesobjekt
    WHERE ((v.art='Norm' AND z.referenzierteselement IS NOT NULL)
          OR (v.art IN ('Entscheid','PublizierterEntscheid') AND target.t_id<>d.t_id))
), ancestors AS (
    SELECT node AS origin,node FROM edges WHERE bgs IS NOT NULL
    UNION
    SELECT a.origin,g.elternteil FROM ancestors a JOIN gliederungselement g ON g.t_id=a.node
    WHERE g.art NOT IN ('Paragraph','Artikel') AND g.elternteil IS NOT NULL
), citations AS (
    SELECT e.rrb, e.evidence, CASE WHEN e.decision IS NOT NULL THEN CASE WHEN e.decision LIKE 'GER:%' THEN e.decision ELSE 'RRB '||e.decision END
           ELSE 'BGS '||e.bgs||' '||g.art||' '||
                lower(regexp_replace(rtrim(trim(g.nummer),'.)'), '[[:space:]]+', '', 'g')) END AS label
    FROM edges e LEFT JOIN ancestors a ON a.origin=e.node
    LEFT JOIN gliederungselement g ON g.t_id=a.node
    WHERE e.decision IS NOT NULL OR g.art IN ('Paragraph','Artikel')
), distinct_keys AS (
    SELECT rrb,label,min(evidence::text) AS example FROM citations GROUP BY rrb,label
), weighted AS (
    SELECT k.*, ln((SELECT count(*)::numeric FROM entscheid)
                   / count(*) OVER (PARTITION BY label)) AS idf
    FROM distinct_keys k
), pairs AS (
    SELECT b.rrb, count(*) AS shared_count, round(sum(a.idf),12) AS idf_score,
           jsonb_agg(jsonb_build_object('target',a.label,'idf',a.idf,'source_evidence',a.example,
                     'related_evidence',b.example) ORDER BY a.idf DESC, a.label COLLATE "C") AS shared
    FROM weighted a JOIN weighted b ON b.label=a.label AND b.rrb<>a.rrb
    WHERE a.rrb=CAST(:rrb AS text) GROUP BY b.rrb HAVING sum(a.idf)>0
)
SELECT p.*, d.entscheiddatum AS decision_date, f.titel AS title
FROM pairs p JOIN decision_lookup d ON d.decision_key=p.rrb
JOIN fassung f ON f.objekt=d.entscheidstamm
WHERE coalesce(d.decision_key = ANY(CAST(:allowed AS text[])), true)
ORDER BY idf_score DESC, decision_date DESC NULLS LAST, rrb LIMIT 10;
