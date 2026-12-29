-- Use the source order, including inserted provisions (e.g. 12bis).
-- Numeric path components avoid ordering section 10 before section 2.
CREATE OR REPLACE FUNCTION pg_temp.sl_number(s text) RETURNS text
LANGUAGE sql IMMUTABLE STRICT AS $number$
    SELECT lower(regexp_replace(rtrim(btrim(s),'.)'), '[[:space:]]+', '', 'g'))
$number$;

CREATE TEMP TABLE sl_node ON COMMIT DROP AS
WITH relevant AS (
    SELECT DISTINCT q.t_id AS doc,r.edition, q.gliederungsherkunft,
           s.art='Gliederungsstelle' AS section
    FROM sl_result r JOIN sl_source s ON s.t_id=r.id
    JOIN quelldokument q ON q.dokumentfassung=r.edition AND q.rolle='Haupttext'
    WHERE s.art IN ('Norm','Gliederungsstelle')
), nodes AS (
    SELECT g.t_id AS el, q.edition, g.elternteil AS parent, q.gliederungsherkunft AS provenance,
           CASE WHEN q.section THEN 'Section' ELSE g.art END AS kind,
           pg_temp.sl_number(g.nummer) AS num, string_to_array(g.pfad,'/')::integer[] AS path,
           CASE WHEN g.aufgehoben THEN 'REPEALED_PROVISION'
                WHEN NOT q.section AND g.art IN ('Paragraph','Artikel') AND EXISTS (
                    SELECT FROM textabschnitt t WHERE t.aelement=g.t_id
                    AND btrim(t.inhalt) ~ '^(§|Art[.]?)[[:space:]]*[0-9a-z]+[.*[:space:]]*(…|[.]{3})$'
                ) THEN 'PROVISION_WITHOUT_TEXT' END AS blocked
    FROM relevant q JOIN gliederungselement g ON g.quelle=q.doc
    WHERE g.nummer IS NOT NULL AND
        (CASE WHEN q.section THEN g.art IN ('Abschnitt','Erwaegung','Absatz','Ziffer','Buchstabe')
              ELSE g.art IN ('Paragraph','Artikel','Absatz','Buchstabe','Ziffer') END)
)
SELECT *, row_number() OVER (PARTITION BY edition,kind,
       CASE WHEN kind NOT IN ('Paragraph','Artikel') THEN parent END ORDER BY path) AS seq
FROM nodes;
CREATE UNIQUE INDEX ON sl_node(el);
CREATE INDEX ON sl_node(edition,kind,num);
CREATE INDEX ON sl_node(parent,kind,num);
CREATE INDEX ON sl_node(edition,kind,seq);
ANALYZE sl_node;

CREATE TEMP TABLE sl_path ON COMMIT DROP AS
SELECT s.t_id AS id,r.edition, s.art='Gliederungsstelle' AS section,
       coalesce(s.normart,'Section') AS kind,
       pg_temp.sl_number(coalesce(s.normnummer,s.gliederungsnummer)) AS lo,
       pg_temp.sl_number(coalesce(s.normnummerbis,s.gliederungsnummerbis)) AS hi,
       s.folge FROM sl_source s JOIN sl_result r ON r.id=s.t_id
WHERE r.edition IS NOT NULL AND s.art IN ('Norm','Gliederungsstelle');
ANALYZE sl_path;

-- Locate both boundaries before expanding. A missing end never means
-- "everything to the end of the document".
CREATE TEMP TABLE sl_span ON COMMIT DROP AS
SELECT p.*, first_el.el, first_el.parent, first_el.seq,
       CASE WHEN a.n>1 OR b.n>1 THEN 'AMBIGUOUS_ELEMENT'
            WHEN a.n=0 THEN 'ELEMENT_NOT_FOUND'
            WHEN p.hi IS NOT NULL AND (b.n=0 OR last_el.seq<first_el.seq OR
                (p.section AND first_el.parent IS DISTINCT FROM last_el.parent)) THEN 'INVALID_RANGE'
            WHEN p.folge='MehrereFolgende' THEN 'OPEN_ENDED_RANGE' END AS issue,
       CASE WHEN p.hi IS NOT NULL AND b.n=1 AND (NOT p.section OR first_el.parent=last_el.parent)
                 THEN greatest(first_el.seq,last_el.seq)
            WHEN p.folge='EineFolgende' THEN first_el.seq+1 ELSE first_el.seq END AS stop
FROM sl_path p
CROSS JOIN LATERAL (SELECT count(*) AS n,min(el) AS el FROM sl_node
    WHERE edition=p.edition AND kind=p.kind AND num=p.lo) a
CROSS JOIN LATERAL (SELECT count(*) AS n,min(el) AS el FROM sl_node
    WHERE edition=p.edition AND kind=p.kind AND num=p.hi) b
LEFT JOIN sl_node first_el ON first_el.el=a.el
LEFT JOIN sl_node last_el ON last_el.el=b.el;

CREATE TEMP TABLE sl_step ON COMMIT DROP AS
SELECT p.id,n.el, n.blocked, p.issue, n.seq=p.stop AS at_end
FROM sl_span p JOIN sl_node n ON n.edition=p.edition AND n.kind=p.kind
    AND n.seq BETWEEN p.seq AND p.stop AND (NOT p.section OR p.parent=n.parent)
WHERE p.issue IS DISTINCT FROM 'AMBIGUOUS_ELEMENT';

UPDATE sl_result r SET reason=coalesce(s.issue,
    CASE WHEN NOT EXISTS (SELECT FROM sl_step st WHERE st.id=s.id AND st.at_end)
         THEN 'FOLLOWING_NOT_FOUND' END),
    ambiguous=s.issue IS NOT DISTINCT FROM 'AMBIGUOUS_ELEMENT'
FROM sl_span s WHERE s.id=r.id;

UPDATE sl_result r SET reason=b.reason FROM
    (SELECT id,min(blocked) AS reason FROM sl_step WHERE blocked IS NOT NULL GROUP BY id) b
WHERE r.id=b.id AND r.reason IS NULL;
DELETE FROM sl_step WHERE blocked IS NOT NULL;
