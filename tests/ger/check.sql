-- Run via psql against the combined public pilot after load and relink.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
SET LOCAL search_path = :"schema", pg_catalog;
DO $$
BEGIN
    IF (SELECT count(*) FROM erlass) <> 1491
        OR (SELECT count(*) FROM entscheid WHERE entscheidsammlung IS NULL AND art='RRB') <> 150
        OR (SELECT count(*) FROM entscheid WHERE entscheidsammlung='GER') <> 79
        OR (SELECT count(DISTINCT decision_id) FROM decision_lookup) <> 229
        OR (SELECT count(DISTINCT decision_key) FROM decision_lookup) <> 229
        OR (SELECT count(DISTINCT decision_id) FROM decision_lookup WHERE geschaeftsnummer='2014/345') <> 2
    THEN RAISE EXCEPTION 'Unexpected identity or pilot inventory'; END IF;

    IF (SELECT count(*) FROM publikationsbezug) <> 1 OR NOT EXISTS (
        SELECT FROM publikationsbezug b
        JOIN decision_lookup p ON p.t_id=b.publikation
        JOIN decision_lookup o ON o.t_id=b.originalentscheid
        JOIN t_ili2db_basket k ON k.t_id=b.t_basket
        JOIN t_ili2db_dataset d ON d.t_id=k.dataset
        WHERE p.decision_key='GER:4/2014' AND o.decision_key='2014/345'
          AND b.zuordnungsregel='RRB_NUMBER_DATE_AUTHORITY'
          AND b.t_datasetname='links' AND d.datasetname='links'
          AND k.topic='SO_AGI_Legal_20261222.Links'
          AND b.t_ili_tid=public.uuid_generate_v5(public.uuid_ns_url(),
              'so-lex:publication:'||p.t_ili_tid||':'||o.t_ili_tid))
    THEN RAISE EXCEPTION 'Incorrect, missing or unexpected publication link'; END IF;

    IF EXISTS (
        SELECT FROM informationsobjekt i JOIN t_ili2db_basket b ON b.t_id=i.t_basket
        JOIN t_ili2db_dataset d ON d.t_id=b.dataset
        WHERE i.t_datasetname IS DISTINCT FROM d.datasetname
           OR (i.schluessel LIKE 'SO:BGS:%' AND d.datasetname<>'bgs-'||substr(i.schluessel,8))
           OR (i.schluessel LIKE 'RRB:%' AND d.datasetname<>'rrb-'||replace(substr(i.schluessel,5),'/','-')))
    THEN RAISE EXCEPTION 'Original decision or law has incorrect dataset'; END IF;

    IF EXISTS (
        SELECT FROM decision_lookup d
        WHERE d.entscheidsammlung='GER'
          AND (d.t_datasetname <> 'ger-'||d.publikationsjahr||'-'||d.publikationsnummer
               OR d.decision_key <> 'GER:'||d.publikationsnummer||'/'||d.publikationsjahr))
    THEN RAISE EXCEPTION 'Publication key and dataset disagree'; END IF;

    IF EXISTS (
        SELECT FROM verweis v LEFT JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        GROUP BY v.t_id HAVING count(a.t_id)<>1)
    THEN RAISE EXCEPTION 'Missing or duplicate resolution'; END IF;

    IF EXISTS (
        SELECT FROM verweis v JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        JOIN verweisziel z ON z.aufloesungref=a.t_id
        JOIN entscheid d ON d.entscheidstamm=z.referenziertesobjekt
        WHERE (v.art='Entscheid' AND d.entscheidsammlung IS NOT NULL)
           OR (v.art='PublizierterEntscheid' AND
               (v.entscheidsammlung,v.publikationsjahr,v.publikationsnummer)
               IS DISTINCT FROM (d.entscheidsammlung,d.publikationsjahr,d.publikationsnummer)))
    THEN RAISE EXCEPTION 'Link crosses publication identities'; END IF;

    IF EXISTS (
        SELECT FROM fundstelle c JOIN textabschnitt t ON t.t_id=c.textquelle
        WHERE substring(t.inhalt FROM c.beginn+1 FOR c.endeexklusiv-c.beginn) IS DISTINCT FROM c.wortlaut)
    THEN RAISE EXCEPTION 'Evidence differs from source'; END IF;
END $$;
SELECT split_part(v.t_datasetname,'-',1) AS source, count(*) AS citations,
       count(*) FILTER (WHERE a.astatus='Aufgeloest') AS resolved,
       count(*) FILTER (WHERE a.astatus='TeilweiseAufgeloest') AS partial
FROM verweis v JOIN aufloesung a ON a.ausgangsverweis=v.t_id
GROUP BY 1 ORDER BY 1;
ROLLBACK;
