-- Parent paths precede descendants. Keep empty structural nodes for inheritance.
WITH pages AS (
    SELECT abschnitt, string_agg(concat_ws(':', seite, beginn, endeexklusiv), ',' ORDER BY seite) AS ranges
    FROM seitenbereich GROUP BY abschnitt
)
SELECT q.t_id AS doc, q.adresse, q.sha256, f.t_ili_tid AS version_id, f.versionskennung,
       f.gueltigab, least(f.gueltigbisexklusiv, e.aufgehobenab) AS until_date,
       e.nummer AS bgs, r.geschaeftsnummer AS rrb,
       g.t_ili_tid AS element, g.pfad, g.art, g.nummer, g.titel AS heading,
       t.t_ili_tid AS section, t.inhalt, t.seitevon, t.seitebis, p.ranges
FROM quelldokument q
JOIN fassung f ON f.t_id = q.dokumentfassung
LEFT JOIN erlass e ON e.stamm = f.objekt AND e.sammlung = 'BGS'
LEFT JOIN entscheid r ON r.entscheidstamm = f.objekt AND r.art = 'RRB'
JOIN gliederungselement g ON g.quelle = q.t_id
LEFT JOIN textabschnitt t ON t.aelement = g.t_id
LEFT JOIN pages p ON p.abschnitt = t.t_id
WHERE q.rolle = 'Haupttext' AND (e.t_id IS NOT NULL OR r.t_id IS NOT NULL)
ORDER BY q.t_datasetname COLLATE "C", q.t_ili_tid, string_to_array(g.pfad, '/')::integer[], t.aposition
