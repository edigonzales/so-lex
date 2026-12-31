# INTERLIS-Modell und Austausch

Das [Fachmodell](../model/SO_AGI_Legal_20261222.ili) bildet Erlasse und
Regierungsratsbeschlüsse sowie [GER-Publikationen](ger.md) über Informationsobjekt, Fassung und Quelldokument ab.
Die Struktur hält den Originaltext und die Seitenzuordnung fest. Ein Zitat im
RRB bleibt auch dann im Topic `Citations`, wenn sein Ziel noch unbekannt ist.

| Dataset | Inhalt | Nachführung |
|---|---|---|
| `ger-2014-4` | Eine selbständige GER-Publikation | Vollständig ersetzen |
| `rrb-2024-460` | Ein RRB samt Dokumenten und Zitaten | Vollständig ersetzen |
| `bgs-711.1` | Ein Erlass mit allen Fassungen | Alle Fassungen gemeinsam ersetzen |
| `kuerzelregister` | Erlassregeln und Departementskürzel | Versioniertes XTF explizit laden |
| `links` | Automatisch berechnete Auflösungen und Ziele | Basket behalten und Beziehungen neu berechnen |

Der [Schema-Job](../gretl/schema.groovy) legt den leeren Links-Basket an.
Vor dem Austausch referenzierter Objekte entfernt der Dokumentjob die
abgeleiteten Verknüpfungen. Anschliessend ermittelt der [SQL-Linker](linker.md)
die Ziele im neuen Bestand. Der [Modelltest](../tests/README.md) zeigt den Ablauf
mit fiktiven Beispielen.

## Was der Austausch nachweist

Beide Schema-Tasks setzen `createFkIdx`, `createEnumTabs` und `createDatasetCol`.
Der Job prüft die Eingabe-XTF vorab mit `IliValidator`. Die zugehörigen
Import- und Replace-Tasks verwenden diese geprüften Dateien mit
`disableValidation = true`. Die anschliessende Prüfung des verknüpften
Datenbestands und des Gesamttransfers bleibt erhalten.

Ein BGS-Dataset enthält beide Fassungen. Jeder RRB bildet ein eigenes Dataset.
Das Register enthält die Erlassregel für TGX und das Departementskürzel BJD.
GRETL legt mit `Ili2pgImport` einmalig das Dataset `links` mit einem leeren
Basket an. Die vier übrigen Datasets lädt `Ili2pgReplace`. Die Zitate gehören
zum jeweiligen RRB. Der [SQL-Testlinker](../tests/model/sql/link/resolve.sql) bestimmt
für § 18 TGX die am Entscheiddatum gültige Fassung mit exklusiver Obergrenze.

| Synthetischer RRB | Stichtag | Fassung | Vorher | Nach Korrektur und Wiederholung |
| --- | --- | --- | --- | --- |
| 2024/9001 | 30.09.2024 | LexWork:1 | drei Tage | zehn Tage |
| 2024/9002 | 01.10.2024 | LexWork:2 | neun Tage | neun Tage |

Vor jedem Ersetzen leert der Job die berechneten Beziehungen. Der Links-Basket
bleibt erhalten. Die korrigierte Lieferung enthält den ganzen Erlass mit
neuer UUID für die geänderte Quelle, das Element und den Text. Die Fassungs-UUIDs
bleiben stabil. Die [Prüfungen](../tests/model/sql/checks/) vergleichen die RRB und das
Register einschliesslich interner Schlüssel, prüfen den Wortlaut anhand der
Zeichenpositionen und vertauschen zur Gegenprobe beide Zielpaare in einer
Untertransaktion. Eine zweite Gegenprobe vertauscht die Belegstellen der
beiden RRB. Beide enthalten «BGS 999.99». Im Test muss der Beleg aus dem
Textabschnitt des jeweiligen Zitats stammen. Jede unerkannte Vertauschung
stoppt den Job.

Nach der Wiederholung validiert GRETL die Datenbank und den vollständigen
XTF-Export und liest ihn in das zweite Schema ein. Der Vergleich ersetzt
technische Fremdschlüssel durch UUIDs, berücksichtigt die Basket-Zuordnung und
zählt auch mehrfach vorhandene Beziehungen mit `EXCEPT ALL`. Erwartet werden
13 Baskets, 42 Objekte mit UUID und sechs Belegbeziehungen ohne eigene UUID.
Der Gesamttransfer erhält die Baskets. Der gemeinsame Wiederimport verwendet
das Dataset `m1-transfer`. Die Prüfung gleicht `t_datasetname` in jedem Schema
mit der Dataset-Zuordnung des jeweiligen Baskets ab. Der Vergleich zwischen
den Schemas lässt die unterschiedlichen technischen Dataset-Namen aus.

## Eindeutigkeit und Grenzen

Der Job übergibt `createUnique` und `createFk` an ili2pg. Die vier folgenden
Schlüssel sind im INTERLIS-Modell definiert. ili2pg 5.5.1 erzeugt dafür keine
UNIQUE-Bedingungen. Auch ilivalidator 1.15.0 mit iox-ili 1.24.4 akzeptierte
die vier untersuchten Duplikate.

| Klasse | Eindeutiger Schlüssel |
| --- | --- |
| Gliederungselement | Quelle, Pfad |
| Fundstelle | Textquelle, Beginn, EndeExklusiv |
| Seitenhinweis | Quelle, Seite, Art |
| Normteil | Normverweis, Position |

Der Modelltest ergänzt keine eigenen SQL-Constraints. Ein erfolgreicher Lauf belegt
deshalb keine zuverlässige Zurückweisung dieser Duplikate. Bei einem Wechsel
des Validators oder des Datenbanktransfers die Durchsetzung erneut prüfen.
Der Test prüft weiterhin, dass beide RRB auf Seite 1 die zwei zulässigen
Hinweisarten `WenigText` und `Ersatzzeichen` behalten.

Das Modell verlangt unter anderem genau einen Haupttext je Fassung,
zusammengehörige Seitenangaben sowie passende Attribute je Verweisart.
Die künftigen Importer müssen Originaldateien, Prüfsummen, Identitäten,
vollständige Fassungsfolgen, Text- und Seitenpositionen, Hierarchien und
die gemeinsame Reihenfolge von Text und Gliederung prüfen. Der Testlinker
deckt nur den eindeutigen Beispielsfall ab. Mehrdeutigkeiten, weitere
Zitierarten und die fachliche Auswahl von Belegen folgen beim Ausbau des
SQL-Linkers. Die [zusätzlichen Belege](../tests/model/sql/checks/evidence.sql)
dienen hier der Prüfung beider n:m-Assoziationen.
