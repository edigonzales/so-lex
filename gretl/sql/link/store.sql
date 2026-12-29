-- Use INTERLIS OIDs, never database sequence values, for repeatable identity.
INSERT INTO aufloesung (t_basket,t_datasetname,t_ili_tid,astatus,grund,ausgangsverweis)
SELECT b.t_id,d.datasetname,
       public.uuid_generate_v5(public.uuid_ns_url(),'so-lex:resolution:'||s.t_ili_tid),
       CASE WHEN r.ambiguous THEN 'Mehrdeutig'
            WHEN r.obj IS NOT NULL AND r.reason IS NULL THEN 'Aufgeloest'
            WHEN r.obj IS NOT NULL THEN 'TeilweiseAufgeloest'
            WHEN r.reason IN ('NO_LAW_REFERENCE','NO_REGISTER_RULE','DEFINITION_REQUIRED','LAW_NUMBER_REQUIRED',
                              'UNCLEAR_DOCUMENT','UNKNOWN_DOCUMENT','UNSPECIFIED_VERSION',
                              'ABBREVIATION_NOT_PROVEN') THEN 'Offen'
            ELSE 'KeinTreffer' END,
       r.reason,s.t_id
FROM sl_source s JOIN sl_result r ON r.id=s.t_id
CROSS JOIN t_ili2db_basket b JOIN t_ili2db_dataset d ON d.t_id=b.dataset
WHERE d.datasetname='links' AND b.topic='SO_AGI_Legal_20261222.Links';

INSERT INTO verweisziel (t_basket,t_datasetname,t_ili_tid,aufloesungref,zuordnungsregel,
                         referenziertesobjekt,referenziertefassung,fassungsbezug,
                         referenzierteselement,verwendeteregel)
SELECT a.t_basket,a.t_datasetname,public.uuid_generate_v5(public.uuid_ns_url(),
       'so-lex:target:'||a.t_ili_tid||':'||o.t_ili_tid||':'||
       coalesce(f.t_ili_tid::text,'')||':'||coalesce(g.t_ili_tid::text,'')),
       a.t_id,t.method,t.obj,t.edition,t.period,t.el,t.reg
FROM sl_target t JOIN aufloesung a ON a.ausgangsverweis=t.id AND a.t_datasetname='links'
JOIN informationsobjekt o ON o.t_id=t.obj
LEFT JOIN fassung f ON f.t_id=t.edition
LEFT JOIN gliederungselement g ON g.t_id=t.el;

INSERT INTO zuordnungsbeleg (t_basket,t_datasetname,belegziel,belegstelle)
SELECT z.t_basket,z.t_datasetname,z.t_id,e.spot
FROM verweisziel z JOIN aufloesung a ON a.t_id=z.aufloesungref
JOIN sl_evidence e ON e.id=a.ausgangsverweis WHERE z.t_datasetname='links';

INSERT INTO fassungsbeleg (t_basket,t_datasetname,belegtesziel,belegfassung)
SELECT z.t_basket,z.t_datasetname,z.t_id,e.edition
FROM verweisziel z JOIN aufloesung a ON a.t_id=z.aufloesungref
JOIN sl_proof e ON e.id=a.ausgangsverweis WHERE z.t_datasetname='links';
