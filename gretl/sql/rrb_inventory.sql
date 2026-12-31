SELECT e.geschaeftsnummer AS number,
       e.entscheiddatum   AS "date",
       i.titel            AS title,
       COALESCE(e.federfuehrung, '') AS department,
       q.rolle            AS role,
       q.adresse          AS url,
       q.aformat          AS format,
       q.abrufdatum       AS retrieved,
       q.sha256,
       COALESCE(q.bezeichnung, '') AS label
FROM "${dbSchema}".entscheid e
JOIN "${dbSchema}".informationsobjekt i ON i.t_id = e.entscheidstamm
JOIN "${dbSchema}".fassung f ON f.objekt = i.t_id
JOIN "${dbSchema}".quelldokument q ON q.dokumentfassung = f.t_id
WHERE e.art = 'RRB' AND e.entscheidsammlung IS NULL
ORDER BY e.geschaeftsnummer, q.rolle, q.adresse, q.t_ili_tid;
