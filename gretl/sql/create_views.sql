SET LOCAL search_path = "${dbSchema}", pg_catalog;
CREATE VIEW decision_lookup AS
SELECT d.*, i.t_ili_tid AS decision_id,
       CASE WHEN d.entscheidsammlung IS NOT NULL THEN i.schluessel
            WHEN d.art='RRB' THEN d.geschaeftsnummer ELSE i.schluessel END AS decision_key
FROM entscheid d JOIN informationsobjekt i ON i.t_id=d.entscheidstamm;
