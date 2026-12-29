SELECT e.nummer     AS number,
       q.adresse    AS url,
       q.aformat    AS format,
       q.abrufdatum AS retrieved,
       q.sha256,
       COALESCE(q.etag, '') AS etag
FROM "${dbSchema}".erlass e
JOIN "${dbSchema}".fassung f ON f.objekt = e.stamm
JOIN "${dbSchema}".quelldokument q ON q.dokumentfassung = f.t_id
WHERE e.sammlung = 'BGS'
ORDER BY e.nummer, f.versionskennung, q.adresse, q.t_ili_tid;
