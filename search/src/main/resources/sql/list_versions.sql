-- Include historical and future editions. Dates use [valid_from, valid_until).
SELECT e.nummer AS bgs, f.t_ili_tid AS version_id, f.versionskennung AS version,
       f.titel AS title, f.kurzbezeichnung AS abbreviation,
       f.gueltigab AS valid_from, f.gueltigbisexklusiv AS valid_until,
       q.adresse AS source_url, q.sha256 AS source_sha256, pdf.adresse AS print_url,
       q.gliederungsherkunft AS structure_origin
FROM erlass e JOIN fassung f ON f.objekt=e.stamm
JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
LEFT JOIN quelldokument pdf ON pdf.dokumentfassung=f.t_id AND pdf.rolle='Druckausgabe'
WHERE e.sammlung='BGS' AND e.nummer=:bgs
ORDER BY f.gueltigab DESC NULLS LAST, f.versionskennung;
