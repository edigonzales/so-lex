DO $m1$
BEGIN
    IF to_regnamespace('${dbSchema}') IS NOT NULL OR
       to_regnamespace('${dbSchema}_copy') IS NOT NULL THEN
        RAISE EXCEPTION 'M1 needs two fresh schemas';
    END IF;
END
$m1$;
