-- The links dataset is exclusively derived. Keep its ili2db dataset and basket.
SET LOCAL search_path = "${dbSchema}", pg_catalog;

DO $links$
BEGIN
    IF (SELECT count(*) FROM t_ili2db_basket b JOIN t_ili2db_dataset d ON d.t_id=b.dataset
        WHERE d.datasetname='links' AND b.topic='SO_AGI_Legal_20261222.Links') <> 1 THEN
        RAISE EXCEPTION 'Expected exactly one Links basket in dataset links';
    END IF;
END
$links$;

DELETE FROM zuordnungsbeleg WHERE t_datasetname='links';
DELETE FROM fassungsbeleg WHERE t_datasetname='links';
DELETE FROM verweisziel WHERE t_datasetname='links';
DELETE FROM aufloesung WHERE t_datasetname='links';
DELETE FROM publikationsbezug WHERE t_datasetname='links';
