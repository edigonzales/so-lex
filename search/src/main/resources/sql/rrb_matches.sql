SELECT d.geschaeftsnummer, d.entscheiddatum, f.titel, q.sha256,
       g.t_ili_tid AS element_id, g.nummer, g.titel AS heading, g.abschnittsrolle,
       parent.t_ili_tid AS parent_id, parent.nummer AS parent_number, parent.titel AS parent_heading
FROM gliederungselement g
LEFT JOIN gliederungselement parent ON parent.t_id = g.elternteil
JOIN quelldokument q ON q.t_id = g.quelle AND q.rolle = 'Haupttext'
JOIN fassung f ON f.t_id = q.dokumentfassung
JOIN entscheid d ON d.entscheidstamm = f.objekt AND d.art = 'RRB'
WHERE g.t_ili_tid = ANY (?)
