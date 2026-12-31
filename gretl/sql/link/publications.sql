-- Only the original RRB can anchor a GER publication. Count candidates
-- before comparing dates and authorities so duplicates never break a tie.
WITH originals AS (
    SELECT geschaeftsnummer, min(t_id) AS id
    FROM entscheid
    WHERE art='RRB' AND entscheidsammlung IS NULL
      AND nullif(trim(geschaeftsnummer),'') IS NOT NULL
    GROUP BY geschaeftsnummer
    HAVING count(*)=1
)
INSERT INTO publikationsbezug
    (t_basket,t_datasetname,t_ili_tid,zuordnungsregel,publikation,originalentscheid)
SELECT b.t_id,d.datasetname,
       public.uuid_generate_v5(public.uuid_ns_url(),
           'so-lex:publication:'||p.t_ili_tid||':'||o.t_ili_tid),
       'RRB_NUMBER_DATE_AUTHORITY',p.t_id,o.t_id
FROM entscheid p
JOIN originals candidate ON candidate.geschaeftsnummer=p.geschaeftsnummer
JOIN entscheid o ON o.t_id=candidate.id
    AND o.entscheiddatum=p.entscheiddatum AND o.instanz=p.instanz
CROSS JOIN t_ili2db_basket b JOIN t_ili2db_dataset d ON d.t_id=b.dataset
WHERE p.entscheidsammlung='GER' AND p.art='RRB' AND nullif(trim(p.instanz),'') IS NOT NULL
  AND d.datasetname='links' AND b.topic='SO_AGI_Legal_20261222.Links';
