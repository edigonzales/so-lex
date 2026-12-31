-- A business number is only meaningful within a decision type and, where
-- supplied, a court.
WITH matches AS (
    SELECT s.t_id AS id, count(d.t_id) AS n, min(d.entscheidstamm) AS obj
    FROM sl_source s LEFT JOIN entscheid d ON d.art=s.zitierteentscheidart AND d.entscheidsammlung IS NULL
       AND d.geschaeftsnummer=s.geschaeftsnummer
       AND (s.zitierteinstanz IS NULL OR d.instanz=s.zitierteinstanz)
    WHERE s.art='Entscheid' GROUP BY s.t_id
)
UPDATE sl_result r SET obj=CASE WHEN n=1 THEN m.obj END,
    method='DECISION_NUMBER', ambiguous=n>1,
    reason=CASE WHEN n=0 THEN 'DECISION_NOT_FOUND' WHEN n>1 THEN 'MULTIPLE_DECISIONS' END
FROM matches m WHERE m.id=r.id;

UPDATE sl_result r SET reason=CASE WHEN s.entscheidsammlung='GER' THEN 'DECISION_NOT_FOUND' ELSE 'PUBLISHED_COLLECTION_OUT_OF_SCOPE' END
FROM sl_source s WHERE s.t_id=r.id AND s.art='PublizierterEntscheid';

UPDATE sl_result r SET obj=d.entscheidstamm, method='PUBLICATION', reason=NULL
FROM sl_source s JOIN entscheid d ON d.entscheidsammlung=s.entscheidsammlung
    AND d.publikationsjahr=s.publikationsjahr AND d.publikationsnummer=s.publikationsnummer
WHERE s.t_id=r.id AND s.art='PublizierterEntscheid' AND d.entscheidstamm<>s.origin;

UPDATE sl_result r SET
    obj=CASE WHEN s.dokumentbezug='EigenesDokument' THEN s.origin ELSE parent.obj END,
    method=CASE WHEN s.dokumentbezug='EigenesDokument' THEN 'OWN_SECTION' ELSE 'DECISION_SECTION' END,
    ambiguous=coalesce(parent.ambiguous,false),
    reason=CASE WHEN s.dokumentbezug='Unklar' THEN 'UNCLEAR_DOCUMENT'
                WHEN s.dokumentbezug='AnderesDokument' THEN coalesce(parent.reason,
                     CASE WHEN parent.obj IS NULL THEN 'UNKNOWN_DOCUMENT' END) END
FROM sl_source s LEFT JOIN sl_result parent ON parent.id=s.bezugsentscheid
WHERE s.t_id=r.id AND s.art='Gliederungsstelle';

-- RRB have one edition, including after corrections.
WITH doc AS (
    SELECT objekt, count(*) AS n, min(t_id) AS edition FROM fassung GROUP BY objekt
)
UPDATE sl_result r SET edition=CASE WHEN d.n=1 THEN d.edition END,
    period=CASE WHEN d.n=1 THEN 'ExplizitZitiert' END,
    reason=CASE WHEN d.n<>1 THEN 'NO_UNIQUE_DECISION_EDITION' END
FROM sl_source s, doc d
WHERE r.id=s.t_id AND s.art IN ('Entscheid','PublizierterEntscheid','Gliederungsstelle') AND d.objekt=r.obj;

INSERT INTO sl_evidence
SELECT s.t_id,p.zitatstelle FROM sl_source s JOIN sl_source p ON p.t_id=s.bezugsentscheid;
