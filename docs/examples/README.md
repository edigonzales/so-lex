# Vom Bestandsvergleich zum Dataset

Die CSV-Dateien zeigen den freigegebenen Stand **vor** der Nachführung.
Die JSON-Dateien zeigen, was die Fetch-Tasks bei `force=false` nach dem
Vergleich an die Importer übergeben würden.

| Bestand in PostgreSQL | Neue Eingabe | Erwartetes Ergebnis |
|---|---|---|
| [RRB-Inventar](rrb-inventory.csv) | [RRB 2024/460](rrb/rrb-2024-460.json) | Die Federführung wechselt von der Staatskanzlei zum Bau- und Justizdepartement. Haupttext und Beilage bleiben gleich. Der Importer verarbeitet den ganzen RRB erneut und erzeugt `rrb-2024-460.xtf`. |
| [BGS-Inventar](bgs-inventory.csv) | [BGS 711.1](bgs/bgs-711.1.json) | Das PDF der historischen Fassung 12 ändert sich unter derselben URL. Der Importer verarbeitet die Fassungen 12 und 13 und erzeugt zusammen **ein** `bgs-711.1.xtf`. |

Die Beispiele sind synthetisch. Die BGS-Adressen zeigen die LexWork-URL-Struktur.
Die IDs 12 und 13 sind fiktiv und für keinen Download vorgesehen. Die Beispielprüfsummen sind SHA-256 der
UTF-8-URL, im alten Stand der Detailseite und des PDF 12 mit angehängtem
`-old`. Sie illustrieren den Vergleich. Für einen Import braucht es
archivierte Originale und die SHA-256 ihrer tatsächlichen Bytes.

## 1. Bestand exportieren und Änderungen erkennen

`CsvExport` schreibt für jede gewählte Quelle das vollständige Inventar aus
PostgreSQL, auch bei einer Auswahl nach Datum oder Nummer. Der [GRETL-Job](../../gretl/job.groovy) nutzt
[rrb_inventory.sql](../../gretl/sql/rrb_inventory.sql) und
[bgs_inventory.sql](../../gretl/sql/bgs_inventory.sql).
Jeder Export verwendet `sqlFile`. Separate Inventar-Views entfallen. Jede Zeile steht für
ein Quelldokument. Die gemeinsamen Angaben zum RRB bzw. die BGS-Nummer
wiederholen sich und müssen innerhalb ihrer Gruppe übereinstimmen.

Das Austauschformat ist UTF-8 mit Komma und doppelten Anführungszeichen.
Die Spalten anhand der Kopfzeile zuordnen. Die Reihenfolge im Export kann
von den Beispieldateien abweichen.
Leere optionale Felder entsprechen fehlenden Werten. Nummern
immer als Text lesen.

Bei null Ergebniszeilen schreibt `CsvExport` unter PostgreSQL auch mit
`firstLineIsHeader = true` eine Datei mit null Bytes. Der Fetch-Task wertet
sie als leeren Bestand der jeweiligen Quelle, wenn `CsvExport` sie im
aktuellen Lauf erfolgreich erzeugt hat. Beim ersten Online-Abgleich gelten
damit alle abgerufenen Dokumente im gewählten Umfang als neu.

Ein fehlgeschlagener Export, eine fehlende Datei oder ein ungültiges Inventar
stoppt den Lauf. Eine alte Datei darf einen fehlgeschlagenen Export nicht ersetzen.
Die konkreten Inventarabfragen sind in M3 zu prüfen.

Das BGS-Inventar enthält genau `number,url,format,retrieved,sha256,etag`.
`SoLexBgsFetch` gruppiert nach `number` und vergleicht je Erlass alle
Kombinationen aus URL, Format und SHA-256 einschliesslich ihrer Häufigkeit.
Reihenfolge, ETag und Abrufdatum bleiben beim Vergleich unberücksichtigt.
Bei einer Änderung wird der ganze Erlass ausgewählt. Für die Offline-Eingabe
wird `number` einmal übernommen. Jede Zeile liefert mit den fünf übrigen
Spalten einen Eintrag in `documents`. Bei leerem CSV-Feld entfällt `etag` im JSON.

`Quelldokument.ETag` ist optional. Den Wert aus dem HTTP-Header einschliesslich
Anführungszeichen und eines allfälligen Präfixes `W/` unverändert übernehmen.
Die Beispielwerte sind synthetisch. Der Fetch-Task sendet `If-None-Match` nur
für dieselbe URL mit vorhandenem ETag und geprüftem Archivoriginal. Bei HTTP 304
verwendet er die archivierten Bytes samt ursprünglichem Abrufdatum. Fehlt das
Original oder stimmt die Prüfsumme nicht, ist online ein vollständiger Abruf
erforderlich. Bei HTTP 200 SHA-256 neu berechnen und den ETag aus dieser Antwort
übernehmen, sofern vorhanden. Der ETag ersetzt die Prüfsumme nicht.

`SoLexRrbFetch` gruppiert nach Geschäftsnummer und vergleicht die fachlichen
Felder und die vollständige Dokumentmenge einschliesslich Rollen, URLs,
Bezeichnungen und Dateiprüfsummen. Ein neues Abrufdatum allein löst keine
Verarbeitung aus. Bei der RRB-Detailseite zählen die ausgelesenen Angaben
und Dokumentverweise. Eine reine HTML-Layoutänderung genügt nicht.

Neue oder geänderte Einheiten erhalten je eine JSON-Datei in einem frischen
Eingabeverzeichnis pro Quelle. Unvollständige Quellen stoppen den Lauf.
Ein fehlender RRB im Abruf löst keine Löschung aus.

| offline | force | Verhalten im gewählten Umfang |
|---|---|---|
| false | false | Amtliche Quellen abrufen und Änderungen auswählen |
| false | true | Alle ausgewählten Einheiten abrufen und neu verarbeiten |
| true | false | Nur Vollständigkeit und Prüfsummen des Archivs gegen den Sollbestand prüfen |
| true | true | Eingaben aus Inventar und archivierten Originalen rekonstruieren und neu verarbeiten |

Für BGS rekonstruiert `SoLexBgsFetch` die Eingaben aus dem CSV. Der Importer liest die LexWork-Angaben aus den archivierten JSON-Dateien.
Beim Wiederanlauf nach einem teilweise bestätigten Import bleiben die ursprünglichen
Eingabeverzeichnisse und Originale massgebend. Ohne erneuten Export oder Abgleich
alle XTF in einem frischen Verzeichnis neu erzeugen.

## 2. JSON lesen

Die Feldnamen der Beispiele sind ein Vorschlag für die Java-Records.
Datumswerte verwenden `YYYY-MM-DD`. Optionale Angaben dürfen fehlen.

| Geltungsbereich | Pflichtfelder | Optionale Felder |
|---|---|---|
| RRB | `number`, `date` (Sitzungsdatum), `title`, `documents` | `department` (Federführung) |
| BGS-Erlass | `number`, `documents` | – |
| RRB-Dokument | `role`, `url`, `format` (MIME-Typ), `retrieved`, `sha256` | `label` (Bezeichnung) |
| BGS-Dokument | `url`, `format` (MIME-Typ), `retrieved`, `sha256` | `etag` |

Beide Importer setzen im deutschsprachigen Pilot `Quelldokument.Sprache` auf `de`.
Beide Inventare kommen ohne Sprachspalte aus.

Ein RRB hat eine Fassung mit demselben Titel. Die Detailseite erhält die
Rolle `Metadaten`, öffentliche Beilagen `Einzelanhang` und weitere Dateien
`Sonstiges`. Beilagen werden vorerst nur erfasst. Pro Fassung ist genau ein
`Haupttext` erforderlich. Die zulässigen Rollen stehen im
[INTERLIS-Modell](../../model/SO_AGI_Legal_20261222.ili).

Ein Erlass enthält sämtliche Fassungen. Ab 1. Oktober 2024 gilt im Beispiel Fassung 13.
Der 30. September ist der letzte Gültigkeitstag der Fassung 12.

Das BGS-JSON ist eine flache Liste aller Originale eines Erlasses mit seiner
Nummer. Der Fetch-Task archiviert für jede Fassung das LexWork-JSON und
das über `selected_version.pdf_link_tol` verlinkte PDF sowie die benötigten
Anhänge. Der Importer liest die fachlichen Angaben aus `text_of_law` und
`selected_version`. Die Prüfung gleicht Nummer, Fassungs-IDs, frühere und
zukünftige Fassungen sowie die verlinkten Dateien mit dem Archiv ab.
Die Zuordnung erfolgt über die URLs und ist unabhängig von der Reihenfolge.

| Beispiel | LexWork-JSON | PDF des Erlasstextes |
|---|---|---|
| 12 ohne strukturierten Text | `Metadaten` | `Haupttext` zur Extraktion |
| 13 mit strukturiertem Text | `Haupttext` aus `json_content` | `Druckausgabe` zur Anzeige |

Bei strukturiertem Haupttext erhält das PDF aus `pdf_link_tol` die Rolle
`Druckausgabe`. Das PDF erhält eine eigene Prüfsumme und gehört zur
selben Fassung. Es entsteht kein zweiter Satz von Textabschnitten.

Amtliche Enddaten aus LexWork haben Vorrang. Der Importer rechnet inklusive
Enddaten einmalig auf den ersten Tag ausserhalb der Gültigkeit um. Ein fehlendes
Ende darf er nur bei eindeutig belegtem Anschluss ableiten. Die Reihenfolge
allein reicht nicht. Belegte Lücken bleiben erhalten. Unklare Angaben oder
Widersprüche zur Aufhebung stoppen den Lauf.

## 3. Eingaben prüfen und XTF bereitstellen

CLI und `SoLexCheckInputs` verwenden dieselben Java-Prüfungen mit Jackson
und Java-Records ohne separates JSON-Schema. Alle erkennbaren Eingabefehler
der ausgewählten Quellen gemeinsam melden und vor der Extraktion abbrechen.
Dazu gehören unbekannte Felder wie `departement` statt `department`, auch in
Unterobjekten, fehlende Pflichtwerte, doppelte Datasets oder Versionen,
falsche Dateinamen, fehlende Originale und abweichende SHA-256-Prüfsummen.

Die Importerbibliothek leitet Schlüssel, Namen, UUIDs, Basket-Identifikatoren,
Archivpfade und Modellzuordnungen ab. Fetch-Task, CLI und Prüfung verwenden
dieselbe Namensfunktion. Nur die letzte Dateiendung entfällt.

| Fachlicher Schlüssel | JSON | XTF | Dataset |
|---|---|---|---|
| `RRB:2024/460` | `rrb-2024-460.json` | `rrb-2024-460.xtf` | `rrb-2024-460` |
| `SO:BGS:711.1` | `bgs-711.1.json` | `bgs-711.1.xtf` | `bgs-711.1` |

Pro nicht leerem Quellverzeichnis erfolgt ein Importer-Aufruf. Es gibt keine
JSON-Ergebnisliste. Vor jeder Bestandsänderung müssen die erwarteten und
erzeugten Basisnamen exakt übereinstimmen, die Schlüssel im XTF passen und
alle Transfers die Prüfung mit `IliValidator` bestehen. Anschliessend kann
`Ili2pgReplace` die Datasets anhand der Dateinamen ersetzen. Der [GRETL-Job](../../gretl/job.groovy) verwendet dafür die
zur Laufzeit von `IliValidator` zurückgegebene Liste `files`.
