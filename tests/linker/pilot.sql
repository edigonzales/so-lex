-- Run after check.sql on the 150-RRB pilot with the complete BGS.
-- psql -v ON_ERROR_STOP=1 -v schema=solex -f tests/linker/pilot.sql
BEGIN READ ONLY;
SET LOCAL search_path = :"schema", pg_catalog;
DO $pilot$
DECLARE missing text;
BEGIN
    WITH expected(dataset, literal, status, reason, law, edition, element) AS (VALUES
        ('rrb-2024-260','§ 20 Abs. 2 KDV','Aufgeloest',NULL,'436.11','LexWork:5282','2'),
        ('rrb-2023-848','Art. 18 Abs. 2 KV-SO','Aufgeloest',NULL,'111.1','LexWork:5327','2'),
        ('rrb-2024-260','§ 254 EG ZGB','Aufgeloest',NULL,'211.1','LexWork:5424','254'),
        ('rrb-2009-2370','§ 164 Abs. 2 GG','Aufgeloest',NULL,'131.1','LexWork:132','2'),
        ('rrb-2026-1498','§ 41 Abs. 2 lit. b PBG','TeilweiseAufgeloest','SUBDIVISION_NOT_FOUND','711.1','LexWork:5470','2'),
        ('rrb-2023-1123','§ 20 Abs. 2 lit. b VRG','TeilweiseAufgeloest','SUBDIVISION_NOT_FOUND','124.11','LexWork:5262','20'),
        ('rrb-2017-1251','§ 37 Abs. 2 KBV','TeilweiseAufgeloest','PROVISION_WITHOUT_TEXT','711.61','LexWork:4169',NULL),
        ('rrb-2020-1574','Art. 47 RPV','Mehrdeutig','CONFLICTING_DEFINITIONS',NULL,NULL,NULL),
        ('rrb-2024-348','§ 106 Abs. 1 ZPO','KeinTreffer','COLLECTION_OUT_OF_SCOPE',NULL,NULL,NULL)
    ), missing_cases AS (
        SELECT * FROM expected
        EXCEPT
        SELECT v.t_datasetname,regexp_replace(c.wortlaut,'[[:space:]]+',' ','g'),
               a.astatus,a.grund,e.nummer,f.versionskennung,g.nummer
        FROM verweis v JOIN fundstelle c ON c.t_id=v.zitatstelle
        JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        LEFT JOIN verweisziel z ON z.aufloesungref=a.t_id
        LEFT JOIN erlass e ON e.stamm=z.referenziertesobjekt
        LEFT JOIN fassung f ON f.t_id=z.referenziertefassung
        LEFT JOIN gliederungselement g ON g.t_id=z.referenzierteselement
        WHERE v.t_datasetname IN (SELECT dataset FROM expected)
    )
    SELECT string_agg(dataset||' '||literal,', ') INTO missing FROM missing_cases;
    IF missing IS NOT NULL THEN RAISE EXCEPTION 'Missing expected outcomes for %', missing; END IF;
    -- The two abbreviation cases must retain the actual documentary evidence.
    IF NOT EXISTS (
        SELECT FROM verweis v JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        JOIN verweisziel z ON z.aufloesungref=a.t_id
        JOIN kuerzelregel k ON k.t_id=z.verwendeteregel
        JOIN zuordnungsbeleg b ON b.belegziel=z.t_id
        JOIN fundstelle f ON f.t_id=b.belegstelle AND f.t_datasetname=v.t_datasetname
        WHERE v.t_datasetname='rrb-2024-260' AND v.zitierteskuerzel='KDV'
          AND k.beleganforderung='ErlassnummerImDokument'
          AND z.zuordnungsregel='DOCUMENT_LAW_NUMBER_PATH'
        GROUP BY z.t_id HAVING array_agg(f.seitevon::int ORDER BY f.seitevon)=ARRAY[57,74,80,143,153,175]
    ) THEN RAISE EXCEPTION 'Missing KDV number evidence'; END IF;

    IF NOT EXISTS (
        SELECT FROM verweis v JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        JOIN verweisziel z ON z.aufloesungref=a.t_id
        JOIN zuordnungsbeleg b ON b.belegziel=z.t_id
        JOIN verweis d ON d.definitionsstelle=b.belegstelle AND d.t_datasetname=v.t_datasetname
        WHERE v.t_datasetname='rrb-2023-848' AND v.zitierteskuerzel='KV-SO'
          AND d.definierteskuerzel='KV' AND d.sammlung='BGS' AND d.erlassnummer='111.1'
    ) THEN RAISE EXCEPTION 'Missing KV definition for KV-SO'; END IF;

    IF (SELECT array_agg(g.nummer ORDER BY g.nummer)
        FROM verweis v JOIN aufloesung a ON a.ausgangsverweis=v.t_id
        JOIN verweisziel z ON z.aufloesungref=a.t_id
        JOIN gliederungselement g ON g.t_id=z.referenzierteselement
        JOIN fassung f ON f.t_id=z.referenziertefassung
        JOIN erlass e ON e.stamm=f.objekt
        JOIN fundstelle c ON c.t_id=v.zitatstelle
        WHERE v.t_datasetname='rrb-2019-1435' AND c.wortlaut='§§ 23 bis 25 und 27'
          AND a.astatus='Aufgeloest' AND e.nummer='124.11' AND f.versionskennung='LexWork:4646'
       )::text[] IS DISTINCT FROM ARRAY['23','24','25','27']
    THEN RAISE EXCEPTION 'Unexpected VRG range or additional provision'; END IF;
END
$pilot$;
ROLLBACK;
