SELECT g.t_ili_tid AS element_id, g.titel AS heading, f.titel AS title,
       f.t_ili_tid AS version_id, e.nummer AS bgs, q.sha256
FROM gliederungselement g JOIN quelldokument q ON q.t_id=g.quelle AND q.rolle='Haupttext'
JOIN fassung f ON f.t_id=q.dokumentfassung
JOIN erlass e ON e.stamm=f.objekt AND e.sammlung='BGS'
WHERE g.t_ili_tid=ANY(?)
