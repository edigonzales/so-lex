-- Offsets refer to the unnormalised text, in Unicode code points.
WITH input AS (
    SELECT CAST(:evidence_id AS uuid) AS id, greatest(0,coalesce(CAST(:context AS integer),120)) AS radius
)
SELECT c.t_ili_tid AS evidence_id, d.decision_key AS rrb, e.nummer AS bgs,
       f.versionskennung AS version, f.t_ili_tid AS version_id, f.titel AS title, g.t_ili_tid AS element_id,
       g.nummer AS section, g.titel AS heading,
       parent.t_ili_tid AS parent_id, parent.nummer AS parent_number, parent.titel AS parent_heading,
       g.abschnittsrolle AS role, t.t_ili_tid AS text_id,
       c.beginn AS start_offset, c.endeexklusiv AS end_offset, c.wortlaut AS literal,
       substring(t.inhalt FROM c.beginn+1 FOR c.endeexklusiv-c.beginn)=c.wortlaut AS verified,
       substring(t.inhalt FROM greatest(0,c.beginn-p.radius)+1 FOR least(p.radius,c.beginn)) AS before_text,
       substring(t.inhalt FROM c.endeexklusiv+1 FOR p.radius) AS after_text,
       c.seitevon AS page_from, c.seitebis AS page_to,
       q.adresse AS source_url, q.sha256 AS source_sha256
FROM input p JOIN fundstelle c ON c.t_ili_tid=p.id
JOIN textabschnitt t ON t.t_id=c.textquelle JOIN gliederungselement g ON g.t_id=t.aelement
LEFT JOIN gliederungselement parent ON parent.t_id=g.elternteil
JOIN quelldokument q ON q.t_id=g.quelle JOIN fassung f ON f.t_id=q.dokumentfassung
LEFT JOIN decision_lookup d ON d.entscheidstamm=f.objekt LEFT JOIN erlass e ON e.stamm=f.objekt;
