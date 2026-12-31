-- Return one level of publication links. The nested summaries do not
-- recursively include the reverse association.
SELECT d.decision_key, d.decision_id, d.art, d.instanz, d.entscheidsammlung,
       d.publikationsjahr, d.publikationsnummer, d.geschaeftsnummer,
       (SELECT jsonb_build_object('decision_id',o.decision_id,'rrb',o.geschaeftsnummer,
                                  'method',b.zuordnungsregel)
        FROM publikationsbezug b JOIN decision_lookup o ON o.t_id=b.originalentscheid
        WHERE b.publikation=d.t_id) AS original_decision,
       (SELECT jsonb_agg(jsonb_build_object('decision_id',p.decision_id,
                                            'collection',p.entscheidsammlung,
                                            'publication_year',p.publikationsjahr,
                                            'publication_number',p.publikationsnummer)
                         ORDER BY p.entscheidsammlung,p.publikationsjahr,p.publikationsnummer)
        FROM publikationsbezug b JOIN decision_lookup p ON p.t_id=b.publikation
        WHERE b.originalentscheid=d.t_id) AS publications
FROM decision_lookup d
WHERE d.decision_key = ANY(?)
