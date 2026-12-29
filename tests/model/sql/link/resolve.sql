-- M1 fixture only: one unambiguous register rule and one paragraph per edition.
SET LOCAL search_path = "${dbSchema}", pg_catalog;

INSERT INTO aufloesung (t_basket, t_datasetname, t_ili_tid, astatus, ausgangsverweis)
SELECT b.t_id, d.datasetname, public.uuid_generate_v5(public.uuid_ns_url(), 'm1:resolution:' || v.t_ili_tid), 'Aufgeloest', v.t_id
FROM verweis v
CROSS JOIN t_ili2db_basket b
JOIN t_ili2db_dataset d ON d.t_id = b.dataset
WHERE d.datasetname = 'links' AND b.topic = 'SO_AGI_Legal_20261222.Links'
  AND v.art = 'Norm';

INSERT INTO verweisziel (t_basket, t_datasetname, t_ili_tid, aufloesungref, zuordnungsregel,
                         referenziertesobjekt, referenziertefassung, fassungsbezug,
                         referenzierteselement, verwendeteregel)
SELECT a.t_basket, a.t_datasetname, public.uuid_generate_v5(public.uuid_ns_url(), 'm1:target:' || v.t_ili_tid || ':' || target.t_ili_tid),
       a.t_id, 'M1_REGISTER_DATE', law.stamm, edition.t_id, 'AmEntscheiddatum',
       target.t_id, rule.t_id
FROM aufloesung a
JOIN verweis v ON v.t_id = a.ausgangsverweis
JOIN fundstelle c ON c.t_id = v.zitatstelle
JOIN textabschnitt t ON t.t_id = c.textquelle
JOIN gliederungselement src ON src.t_id = t.aelement
JOIN quelldokument q ON q.t_id = src.quelle
JOIN fassung f ON f.t_id = q.dokumentfassung
JOIN entscheid d ON d.entscheidstamm = f.objekt
JOIN kuerzelregel rule ON rule.kuerzel = v.zitierteskuerzel AND rule.normart = v.normart
  AND rule.beleganforderung = 'AmtlicheKurzbezeichnung'
  AND (rule.gueltigab IS NULL OR rule.gueltigab <= d.entscheiddatum)
  AND (rule.gueltigbisexklusiv IS NULL OR d.entscheiddatum < rule.gueltigbisexklusiv)
JOIN erlass law ON law.sammlung = rule.sammlung AND law.nummer = rule.erlassnummer
JOIN fassung edition ON edition.objekt = law.stamm AND edition.gueltigab <= d.entscheiddatum
  AND edition.kurzbezeichnung = rule.kuerzel
  AND (edition.gueltigbisexklusiv IS NULL OR d.entscheiddatum < edition.gueltigbisexklusiv)
JOIN quelldokument doc ON doc.dokumentfassung = edition.t_id AND doc.rolle = 'Haupttext'
JOIN gliederungselement target ON target.quelle = doc.t_id AND target.art = v.normart
  AND target.nummer = v.normnummer;
