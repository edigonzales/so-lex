SET LOCAL search_path = "${dbSchema}", pg_catalog;
SET LOCAL jit = off;

-- One row per citation, with its source decision and any directly attached law.
CREATE TEMP TABLE sl_source ON COMMIT DROP AS
WITH documents AS MATERIALIZED (
    SELECT q.t_id AS doc, d.entscheidstamm AS origin, d.entscheiddatum AS day
    FROM entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
    JOIN quelldokument q ON q.dokumentfassung=f.t_id
    WHERE d.art='RRB'
)
SELECT v.*, d.origin, d.day,
       coalesce(v.sammlung, l.sammlung) AS collection,
       coalesce(v.erlassnummer, l.erlassnummer) AS law_number,
       coalesce(v.fassungshinweis, l.fassungshinweis) AS hint,
       coalesce(v.zitierterstand, l.zitierterstand) AS as_of,
       coalesce(v.zitiertesjahr, l.zitiertesjahr)::integer AS yr,
       l.zitatstelle AS inline_proof
FROM verweis v
JOIN fundstelle c ON c.t_id=v.zitatstelle
JOIN textabschnitt t ON t.t_id=c.textquelle
JOIN gliederungselement g ON g.t_id=t.aelement
JOIN documents d ON d.doc=g.quelle
LEFT JOIN verweis l ON l.t_id=v.erlassangabe;
ALTER TABLE sl_source ADD PRIMARY KEY (t_id);
ANALYZE sl_source;

CREATE TEMP TABLE sl_def ON COMMIT DROP AS
SELECT origin, definierteskuerzel AS code, count(DISTINCT (sammlung, erlassnummer)) AS choices,
       min(sammlung) AS collection, min(erlassnummer) AS law_number
FROM sl_source WHERE definierteskuerzel IS NOT NULL GROUP BY origin, definierteskuerzel;

-- A citation can have several targets but exactly one outcome.
CREATE TEMP TABLE sl_result ON COMMIT DROP AS
SELECT t_id AS id, NULL::bigint AS obj, NULL::bigint AS edition,
       NULL::bigint AS reg, NULL::text AS method, NULL::text AS period,
       NULL::text AS reason, false AS ambiguous
FROM sl_source;
ALTER TABLE sl_result ADD PRIMARY KEY(id);

CREATE TEMP TABLE sl_proof (id bigint, edition bigint, PRIMARY KEY(id,edition)) ON COMMIT DROP;
CREATE TEMP TABLE sl_evidence (id bigint, spot bigint, PRIMARY KEY(id,spot)) ON COMMIT DROP;
