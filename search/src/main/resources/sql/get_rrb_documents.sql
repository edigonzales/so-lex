SELECT d.geschaeftsnummer AS rrb, q.t_ili_tid AS document_id, q.rolle AS role,
       q.bezeichnung AS label, q.aformat AS format, q.adresse AS source_url,
       q.sha256 AS source_sha256, q.abrufdatum AS retrieved,
       EXISTS (SELECT FROM gliederungselement g JOIN textabschnitt t ON t.aelement=g.t_id
               WHERE g.quelle=q.t_id AND t.inhalt ~ '[^[:space:]]') AS has_text,
       (SELECT jsonb_agg(jsonb_build_object('page',h.seite,'kind',h.art) ORDER BY h.seite,h.art)
        FROM seitenhinweis h WHERE h.quelle=q.t_id) AS page_notes
FROM entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
JOIN quelldokument q ON q.dokumentfassung=f.t_id
WHERE d.art='RRB' AND d.geschaeftsnummer=CAST(:rrb AS text)
ORDER BY q.rolle<>'Haupttext', q.rolle, q.t_ili_tid;
