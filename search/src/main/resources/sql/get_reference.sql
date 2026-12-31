-- One row per target, or one row with NULL target for an unresolved citation.
SELECT v.t_ili_tid AS reference_id, v.art AS kind, c.t_ili_tid AS evidence_id,
       c.wortlaut AS literal, v.normart AS norm_kind, v.normnummer AS number,
       v.normnummerbis AS number_to, v.zitierteskuerzel AS abbreviation,
       v.geschaeftsnummer AS cited_decision, v.gliederungsnummer AS cited_section,
       a.astatus AS status, a.grund AS reason, z.t_ili_tid AS target_id,
       z.zuordnungsregel AS method, z.fassungsbezug AS version_basis,
       e.nummer AS bgs, f.versionskennung AS version, f.t_ili_tid AS version_id,
       d.decision_key AS target_decision, g.t_ili_tid AS element_id,
       g.art AS element_kind, g.nummer AS element_number, g.pfad AS path,
       k.t_ili_tid AS rule_id, k.kuerzel AS rule_code, k.beleganforderung AS requirement,
       ARRAY(SELECT b.t_ili_tid FROM zuordnungsbeleg u JOIN fundstelle b ON b.t_id=u.belegstelle
             WHERE u.belegziel=z.t_id ORDER BY b.t_ili_tid) AS supporting_evidence,
       ARRAY(SELECT b.t_ili_tid FROM fassungsbeleg u JOIN fassung b ON b.t_id=u.belegfassung
             WHERE u.belegtesziel=z.t_id ORDER BY b.t_ili_tid) AS supporting_versions
FROM verweis v JOIN fundstelle c ON c.t_id=v.zitatstelle
LEFT JOIN aufloesung a ON a.ausgangsverweis=v.t_id
LEFT JOIN verweisziel z ON z.aufloesungref=a.t_id
LEFT JOIN erlass e ON e.stamm=z.referenziertesobjekt
LEFT JOIN decision_lookup d ON d.entscheidstamm=z.referenziertesobjekt
LEFT JOIN fassung f ON f.t_id=z.referenziertefassung
LEFT JOIN gliederungselement g ON g.t_id=z.referenzierteselement
LEFT JOIN kuerzelregel k ON k.t_id=z.verwendeteregel
WHERE v.t_ili_tid=CAST(:reference_id AS uuid)
ORDER BY string_to_array(g.pfad,'/')::integer[],z.t_ili_tid;
