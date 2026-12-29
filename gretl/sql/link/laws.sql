-- Explicit references override document definitions. A conflicting or external
-- definition must never fall through to a cantonal register entry.
CREATE TEMP TABLE sl_law ON COMMIT DROP AS
WITH citations AS (
    SELECT v.*,
           coalesce(v.as_of,make_date(v.yr,1,1),v.day) AS first_day,
           coalesce(v.as_of,make_date(v.yr,12,31),v.day) AS last_day
    FROM sl_source v WHERE v.art IN ('Norm','Erlass')
), codes AS (
    -- Keep exact definitions and active rules ahead of the Solothurn suffix fallback.
    SELECT c.*, CASE WHEN right(c.zitierteskuerzel,3)='-SO'
        AND NOT EXISTS (SELECT FROM sl_def d WHERE d.origin=c.origin AND d.code=c.zitierteskuerzel)
        AND NOT EXISTS (SELECT FROM kuerzelregel k WHERE k.kuerzel=c.zitierteskuerzel
                        AND k.normart=c.normart AND (k.gueltigab IS NULL OR k.gueltigab<=c.first_day)
                        AND (k.gueltigbisexklusiv IS NULL OR c.last_day<k.gueltigbisexklusiv))
        THEN left(c.zitierteskuerzel,-3) ELSE c.zitierteskuerzel END AS code
    FROM citations c
)
SELECT s.t_id AS id, s.origin, s.code, s.normart,
       coalesce(s.collection,d.collection) AS collection,
       coalesce(s.law_number,d.law_number) AS number,
       CASE WHEN s.collection IS NOT NULL THEN 'EXPLICIT_NUMBER'
            WHEN d.choices=1 THEN 'DOCUMENT_DEFINITION' END AS method,
       CASE WHEN s.collection IS NULL AND d.choices>1 THEN 'CONFLICTING_DEFINITIONS'
            WHEN coalesce(s.collection,d.collection)<>'BGS' THEN 'COLLECTION_OUT_OF_SCOPE'
            WHEN s.collection IS NULL AND d.choices IS NULL AND s.zitierteskuerzel IS NULL
                 THEN 'NO_LAW_REFERENCE' END AS reason,
       s.hint, s.first_day, s.last_day
FROM codes s LEFT JOIN sl_def d ON d.origin=s.origin AND d.code=s.code;

-- Only explicit collection citations in the same RRB count as number evidence.
CREATE TEMP TABLE sl_number_proof ON COMMIT DROP AS
SELECT DISTINCT origin,sammlung,erlassnummer,zitatstelle
FROM sl_source WHERE art='Erlass';
CREATE INDEX ON sl_number_proof(origin,sammlung,erlassnummer);

-- Include every eligible rule. Never pick an arbitrary winner.
CREATE TEMP TABLE sl_candidate ON COMMIT DROP AS
SELECT l.*, e.stamm AS obj, e.aufgehobenab,
       r.t_id AS reg, r.beleganforderung AS requirement,
       CASE WHEN r.beleganforderung='ErlassnummerImDokument' AND EXISTS (
           SELECT FROM sl_number_proof n WHERE n.origin=l.origin
               AND n.sammlung=r.sammlung AND n.erlassnummer=r.erlassnummer
       ) THEN 'DOCUMENT_LAW_NUMBER' END AS number_method
FROM sl_law l
LEFT JOIN kuerzelregel r ON l.method IS NULL AND l.reason IS NULL
  AND r.kuerzel=l.code AND r.normart=l.normart
  AND (r.gueltigab IS NULL OR r.gueltigab<=l.first_day)
  AND (r.gueltigbisexklusiv IS NULL OR l.last_day<r.gueltigbisexklusiv)
LEFT JOIN erlass e ON e.sammlung=coalesce(l.collection,r.sammlung)
                  AND e.nummer=coalesce(l.number,r.erlassnummer)
WHERE l.reason IS NULL;
ANALYZE sl_candidate;

-- Only a single edition spanning the entire requested interval is eligible.
CREATE TEMP TABLE sl_period ON COMMIT DROP AS
SELECT c.*, p.edition, p.n,
       CASE WHEN c.hint IN ('Alt','Neu','Unklar') THEN 'UNSPECIFIED_VERSION'
            WHEN p.n>1 THEN 'OVERLAPPING_EDITIONS'
            WHEN p.n=0 AND c.hint='Jahresangabe' THEN 'YEAR_NOT_COVERED'
            WHEN p.n=0 THEN 'NO_APPLICABLE_EDITION' END AS gap
FROM sl_candidate c
CROSS JOIN LATERAL (
    SELECT count(*) AS n, min(f.t_id) AS edition FROM fassung f
    WHERE f.objekt=c.obj AND f.gueltigab<=c.first_day
      AND (f.gueltigbisexklusiv IS NULL OR c.last_day<f.gueltigbisexklusiv)
      AND (c.aufgehobenab IS NULL OR c.last_day<c.aufgehobenab)
) p;

-- Match a whole abbreviation, not a substring (especially ZGB vs EG ZGB).
-- Cross-edition proof also requires the exact same full title. If a short
-- name exists, it must match the written-out part of the supporting name.
CREATE TEMP TABLE sl_official ON COMMIT DROP AS
SELECT p.id,p.reg,b.t_id AS witness,
       CASE WHEN b.t_id=f.t_id THEN 'OFFICIAL_ABBREVIATION'
            WHEN f.kurzbezeichnung IS NULL THEN 'OFFICIAL_SAME_TITLE'
            ELSE 'OFFICIAL_SAME_SHORT_TITLE' END AS method
FROM sl_period p JOIN fassung f ON f.t_id=p.edition
JOIN fassung b ON b.objekt=f.objekt AND b.titel=f.titel
WHERE p.requirement='AmtlicheKurzbezeichnung' AND p.gap IS NULL
  AND (b.kurzbezeichnung=p.code
       OR regexp_replace(b.kurzbezeichnung,'^.*[,;][[:space:]]*','')=p.code
       OR (b.kurzbezeichnung ~ '^[[:upper:]][[:lower:]][^,;]* ' AND
           right(b.kurzbezeichnung,length(p.code)+1)=' '||p.code))
  AND (b.t_id=f.t_id OR f.kurzbezeichnung IS NULL
       OR b.kurzbezeichnung IN (f.kurzbezeichnung||', '||p.code,
                                 f.kurzbezeichnung||'; '||p.code));
CREATE INDEX ON sl_official(id,reg);

CREATE TEMP TABLE sl_choice ON COMMIT DROP AS
SELECT p.*, coalesce(p.method,p.number_method,proof.method) AS via,
       CASE WHEN p.method IS NULL AND p.reg IS NULL THEN 'NO_REGISTER_RULE'
            WHEN p.requirement='DefinitionImDokument' THEN 'DEFINITION_REQUIRED'
            WHEN p.requirement='ErlassnummerImDokument' AND p.number_method IS NULL
                 THEN 'LAW_NUMBER_REQUIRED'
            WHEN p.obj IS NULL THEN 'LAW_NOT_FOUND'
            WHEN p.method IS NULL AND p.number_method IS NULL AND p.gap IS NOT NULL THEN p.gap
            WHEN p.method IS NULL AND p.number_method IS NULL AND proof.method IS NULL THEN 'ABBREVIATION_NOT_PROVEN'
       END AS failure
FROM sl_period p LEFT JOIN LATERAL (
    SELECT min(method) AS method FROM sl_official WHERE id=p.id AND reg=p.reg
) proof ON true;

WITH counts AS (
    SELECT id,count(*) FILTER (WHERE failure IS NULL) AS winners, min(failure) AS failure
    FROM sl_choice GROUP BY id
)
UPDATE sl_result r SET
    obj=c.obj, edition=CASE WHEN c.gap IS NULL THEN c.edition END,
    reg=c.reg, method=c.via,
    period=CASE WHEN c.gap IS NULL AND c.obj IS NOT NULL THEN
           CASE WHEN c.hint IS NULL THEN 'AmEntscheiddatum' ELSE 'ExplizitZitiert' END END,
    ambiguous=coalesce(l.reason='CONFLICTING_DEFINITIONS',n.winners>1,false),
    reason=coalesce(l.reason,CASE WHEN n.winners>1 THEN 'MULTIPLE_RULES'
                                 WHEN n.winners=0 THEN n.failure ELSE c.gap END)
FROM sl_law l LEFT JOIN counts n USING(id)
LEFT JOIN sl_choice c ON c.id=l.id AND c.failure IS NULL AND n.winners=1
WHERE r.id=l.id;

INSERT INTO sl_proof
SELECT o.id,o.witness FROM sl_official o JOIN sl_result r ON r.id=o.id AND r.reg=o.reg
WHERE r.method=o.method;

INSERT INTO sl_evidence
SELECT s.t_id,s.inline_proof FROM sl_source s WHERE s.inline_proof IS NOT NULL
UNION
SELECT l.id,d.definitionsstelle FROM sl_law l JOIN sl_result r USING(id)
JOIN sl_source d ON d.origin=l.origin AND d.definierteskuerzel=l.code
WHERE r.method='DOCUMENT_DEFINITION'
UNION
SELECT l.id,n.zitatstelle FROM sl_law l JOIN sl_result r USING(id)
JOIN kuerzelregel k ON k.t_id=r.reg
JOIN sl_number_proof n ON n.origin=l.origin AND n.sammlung=k.sammlung AND n.erlassnummer=k.erlassnummer
WHERE r.method='DOCUMENT_LAW_NUMBER';
