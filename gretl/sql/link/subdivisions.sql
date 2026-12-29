-- Traverse only children of the last confirmed element. Once a level fails,
-- retain that ancestor and never try the remaining parts on another branch.
CREATE TEMP TABLE sl_part ON COMMIT DROP AS
SELECT normverweis AS id, row_number() OVER (PARTITION BY normverweis ORDER BY aposition) AS level,
       art AS kind,pg_temp.sl_number(nummer) AS lo,pg_temp.sl_number(nummerbis) AS hi
FROM normteil;
CREATE UNIQUE INDEX ON sl_part(id,level);
ANALYZE sl_part;

-- A letter can be cited without the intervening Absatz when the provision
-- has exactly one Absatz and no direct children of the requested kind.
CREATE TEMP TABLE sl_only_paragraph ON COMMIT DROP AS
SELECT parent,min(el) AS child FROM sl_node WHERE kind='Absatz'
GROUP BY parent HAVING count(*)=1 AND count(blocked)=0;
CREATE UNIQUE INDEX ON sl_only_paragraph(parent);
CREATE TEMP TABLE sl_next (LIKE sl_step) ON COMMIT DROP;

DO $parts$
DECLARE depth integer;
BEGIN
 FOR depth IN 1..coalesce((SELECT max(level) FROM sl_part),0) LOOP
    TRUNCATE sl_next;
    INSERT INTO sl_next
    SELECT s.id,CASE WHEN n.blocked IS NULL THEN coalesce(n.el,s.el) ELSE s.el END,
           CASE WHEN a.n>1 OR b.n>1 THEN 'AMBIGUOUS_ELEMENT'
                WHEN a.n=0 THEN 'SUBDIVISION_NOT_FOUND'
                WHEN p.hi IS NOT NULL AND (b.n=0 OR b.seq<a.seq) THEN 'INVALID_SUBDIVISION_RANGE'
                ELSE n.blocked END,
           s.issue,s.at_end
    FROM sl_step s JOIN sl_part p ON p.id=s.id AND p.level=depth
    LEFT JOIN sl_only_paragraph single ON single.parent=s.el AND p.kind IN ('Buchstabe','Ziffer')
      AND NOT EXISTS (SELECT FROM sl_node ch WHERE ch.parent=s.el AND ch.kind=p.kind)
    CROSS JOIN LATERAL (
        SELECT min(seq) AS seq,count(*) AS n FROM sl_node
        WHERE parent=coalesce(single.child,s.el) AND kind=p.kind AND num=p.lo
    ) a
    CROSS JOIN LATERAL (
        SELECT min(seq) AS seq,count(*) AS n FROM sl_node
        WHERE parent=coalesce(single.child,s.el) AND kind=p.kind AND num=p.hi
    ) b
    LEFT JOIN sl_node n ON n.parent=coalesce(single.child,s.el) AND n.kind=p.kind
        AND n.seq BETWEEN a.seq AND greatest(a.seq,b.seq)
    WHERE s.blocked IS NULL;

    DELETE FROM sl_step s USING sl_part p
    WHERE p.id=s.id AND p.level=depth AND s.blocked IS NULL;
    INSERT INTO sl_step SELECT * FROM sl_next;
 END LOOP;
END
$parts$;

UPDATE sl_result r SET reason=CASE WHEN b.amb THEN 'AMBIGUOUS_ELEMENT'
                                   ELSE coalesce(r.reason,b.reason) END,
                       ambiguous=b.amb
FROM (SELECT id,bool_or(blocked='AMBIGUOUS_ELEMENT') AS amb,min(blocked) AS reason
      FROM sl_step WHERE blocked IS NOT NULL GROUP BY id) b
WHERE b.id=r.id;

-- A non-unique match must not create even a provisional target.
UPDATE sl_result SET obj=NULL,edition=NULL,period=NULL,reg=NULL WHERE ambiguous;
CREATE TEMP TABLE sl_target ON COMMIT DROP AS
SELECT DISTINCT r.id, r.obj, r.edition,r.period,r.reg,n.el,
       r.method || CASE WHEN s.art='Norm' AND n.el IS NOT NULL
                       THEN CASE WHEN n.provenance='Rekonstruiert' THEN '_PDF_PATH' ELSE '_PATH' END
                       ELSE '' END AS method
FROM sl_result r JOIN sl_source s ON s.t_id=r.id
LEFT JOIN sl_step st ON st.id=r.id
LEFT JOIN sl_node n ON n.el=st.el
WHERE r.obj IS NOT NULL;
CREATE INDEX ON sl_target(id);
ANALYZE sl_target;
