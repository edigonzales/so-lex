-- Exercise both anonymous association tables in the transfer. The two
-- matching short names are evidence only, never two applicable editions.
SET LOCAL search_path = "${dbSchema}", pg_catalog;
INSERT INTO fassungsbeleg (t_basket, t_datasetname, belegtesziel, belegfassung)
SELECT z.t_basket, z.t_datasetname, z.t_id, f.t_id
FROM verweisziel z JOIN kuerzelregel r ON r.t_id = z.verwendeteregel
JOIN fassung f ON f.objekt = z.referenziertesobjekt AND f.kurzbezeichnung = r.kuerzel;

INSERT INTO zuordnungsbeleg (t_basket, t_datasetname, belegziel, belegstelle)
SELECT z.t_basket, z.t_datasetname, z.t_id, evidence.t_id
FROM verweisziel z JOIN aufloesung a ON a.t_id = z.aufloesungref
JOIN verweis v ON v.t_id = a.ausgangsverweis
JOIN fundstelle c ON c.t_id = v.zitatstelle
JOIN fundstelle evidence ON evidence.textquelle = c.textquelle AND evidence.wortlaut = 'BGS 999.99';
