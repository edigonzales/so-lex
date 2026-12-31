SELECT e.publikationsnummer || '/' || e.publikationsjahr AS publication,
       coalesce(e.entscheiddatum::text,'') AS "date", e.art AS "type", e.instanz AS authority,
       coalesce(e.geschaeftsnummer,'') AS number, i.titel AS title, q.adresse AS url,
       q.abrufdatum AS retrieved, q.sha256
FROM "${dbSchema}".entscheid e
JOIN "${dbSchema}".informationsobjekt i ON i.t_id = e.entscheidstamm
JOIN "${dbSchema}".fassung f ON f.objekt = i.t_id
JOIN "${dbSchema}".quelldokument q ON q.dokumentfassung = f.t_id
WHERE e.entscheidsammlung = 'GER' AND q.rolle = 'Haupttext'
ORDER BY publication;
