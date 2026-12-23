-- ili2pg 5.5.1 createUnique does not generate these four model constraints.
ALTER TABLE "${schemaName}".gliederungselement ADD CONSTRAINT element_path UNIQUE (quelle, pfad);
ALTER TABLE "${schemaName}".fundstelle ADD CONSTRAINT text_span UNIQUE (textquelle, beginn, endeexklusiv);
ALTER TABLE "${schemaName}".seitenhinweis ADD CONSTRAINT page_hint UNIQUE (quelle, seite, art);
ALTER TABLE "${schemaName}".normteil ADD CONSTRAINT part_position UNIQUE (normverweis, aposition);
