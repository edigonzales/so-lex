# Beschaffung und Nachführung mit GRETL

Die Beispiele setzen die [lokale Installation](local.md) voraus. Pfade unter `/daten/solex` an die eigene Umgebung anpassen.

Der [gemeinsame Job](../gretl/job.groovy) benötigt ein vorbereitetes INTERLIS-
Fachschema mit Fremdschlüsselindizes, Dataset- und Basket-Spalten, UUIDs,
der Erweiterung `uuid-ossp` in `public` und genau einem Links-Basket im
Dataset `links`. Das Dataset ist für automatisch berechnete Beziehungen
reserviert. Jeweils nur einen schreibenden Job starten.

Mit JDK 25 installiert Gradle die GRETL-Distribution und die externe
SO-LEX-Taskbibliothek unter `build/gretl`. Die Maven-Koordinaten von
`gretl-api` und `gretl-dist` verwenden die gemeinsame Version aus
[gradle.properties](../gradle.properties). Für den Build ist weder ein
GRETL-Checkout noch `GRETL_HOME` erforderlich.

```sh
./gradlew installGretl
```

Für eine bestehende kompatible GRETL-Installation weiterhin
`./gradlew :gretl-tasks:extension` ausführen und die JARs aus
`gretl-tasks/build/extension/` in deren `lib/extensions/` übernehmen.
Die Runtime stellt die API selbst bereit und muss `IliValidator.dataFiles`,
`result('validate').files` und `CsvExport.sqlFile` unterstützen.

In einer lokalen Kopie von [runtime.example.json](../gretl/runtime.example.json)
die Verbindung `solex` einrichten und `SOLEX_PASSWORD` über die Umgebung
bereitstellen.

## Kürzelregister

Das [Register](../gretl/kuerzelregister.xtf) wird direkt als XTF gepflegt.
Nach dem Schemaaufbau einmal explizit laden. Danach nur bei Änderungen
erneut ausführen. Der normale Dokumentimport lässt das Register unverändert.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --target updateRegister
```

`validateRegister` prüft allein das XTF. `updateRegister` führt diese Prüfung
vor dem vollständigen Austausch des Datasets `kuerzelregister` aus. Beide
Ziele benötigen weder `archive` noch `runDir`. Nach erfolgreicher Prüfung
leert der Job die Links, ersetzt das Register und berechnet die Links neu.
Das Fachschema muss dem Modell mit den drei Beleganforderungen entsprechen.

[Regeln zu Kürzeln und Verweisauflösung](linker.md)

## Aufruf für Dokumente

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --param archive=/daten/solex/archive \
    --param runDir=/daten/solex/lauf-001 --param source=both \
    --param rrbNumbers=2024/460 --param bgsNumbers=111.21
```

`archive` verweist auf das dauerhafte, gemeinsame Archiv. Für jeden neuen
Abgleich ein frisches `runDir` mit vorhandenem Elternverzeichnis wählen.
Dort bleiben die CSV-Inventare und die Eingabeverzeichnisse `rrb/` und
`bgs/` erhalten. Die XTF-Dateien erzeugt GRETL im Task-Arbeitsverzeichnis.

| Auswahl | Zusätzliche Parameter |
|---|---|
| `source=ger` | [BJD-Katalog, separate Ablage und Nachführung](ger.md) |
| `source=rrb` | `rrbNumbers=2024/460,2017/1940` oder `fromDate=2024-03-01` und `toDate=2024-03-31` |
| `source=bgs` | Optional `bgsNumbers=711.1,131.45`, sonst alle Erlasse |
| `source=both` (Standard) | RRB-Auswahl und optional BGS-Nummern |

Beide Schalter gelten für die gewählten Quellen und sind standardmässig
`false`. `force=true` verarbeitet auch unveränderte Einheiten. `offline=true`
nutzt PostgreSQL und das Archiv ohne Zugriff auf die amtlichen Portale.
Ohne `force` prüft dieser Modus nur den lokalen Bestand. Mit `force` erzeugt
er daraus neue Eingaben.

## Ziele und Wiederanlauf

Mit `--target` lässt sich der Lauf bis zu einem bestimmten Ziel ausführen.
GRETL führt die benötigten Vorgänger mit aus.

| Ziel | Ergebnis |
|---|---|
| `rrbInventory`, `bgsInventory`, `gerInventory` | Vollständiger CSV-Export der jeweiligen Quelle |
| `fetchRrb`, `fetchBgs`, `fetchGer` | Archivierte Originale und JSON-Dateien für die Auswahl |
| `checkInputs` | Gemeinsame Prüfung der ausgewählten Eingaben vor der Extraktion |
| `rrb`, `bgs`, `ger` | XTF-Dateien der jeweiligen Quelle nach gemeinsamer Prüfung |
| `transfers` | Sortierte Dateiliste. Bei leerer Liste endet der Job mit `NO_DATA`. |
| `validate` | Gemeinsame Prüfung aller Transfers mit IliValidator |
| `load` (Standard) | Links leeren, validierte Dateien mit Ili2pgReplace laden und alle Links neu aufbauen |
| `reindex` | Beide Lucene-Indizes im angegebenen `indexDir` aus PostgreSQL neu aufbauen |
| `withdrawRrb` | Einen bestätigten RRB-Rückzug ausführen, Links und beide Lucene-Indizes neu aufbauen |
| `cleanupIndexes` | Frühere Lucene-Generationen anzeigen oder bei gestoppten Lesern entfernen |
| `cleanupArchive` | Beide Inventare exportieren und eine Archivbereinigung vorbereiten oder ausführen |
| `relink` | Alle Links in einer SQL-Transaktion neu berechnen, ohne Dokument- oder Registerimport |

Der Job überspringt Inventar, Beschaffung und Import der nicht gewählten
Quelle. Die gemeinsame Prüfung erhält dafür ein leeres Arbeitsverzeichnis.
Die Dataset-Namen stammen von den Dateinamen. Die interne Validierung
von ili2pg ist ausgeschaltet. Es gibt keine JSON-Ergebnisliste.

Für einen vorbereiteten Erstimport oder den Wiederanlauf nach einem
teilweise ausgeführten Replace die **vollständig vorbereiteten** JSON-
Verzeichnisse und das zugehörige Archiv aufbewahren. Mit `prepared=true`
entfallen beide Exporte und die Beschaffung. Die Auswahl erfolgt allein
über `source`. Keine Nummern, Zeiträume, `force` oder `offline` angeben.
Jedes ausgewählte Verzeichnis muss vorhanden sein. Die Prüfung und die
XTF-Erzeugung laufen erneut.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --param archive=/daten/solex/archive \
    --param runDir=/daten/solex/lauf-001 --param prepared=true
```

## Verweise neu berechnen

Nach Änderungen an den [SQL-Regeln](../gretl/sql/link/) genügt ein eigener Lauf.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --target relink
```

Bei `relink` bearbeitet derselbe SqlExecutor die Löschung und den Neuaufbau.
Bei Fehlern bleibt der bisherige Graph erhalten. Bei `load` und
`updateRegister` haben Löschen, Replace und Neuaufbau jeweils eigene
Transaktionen. Die internen Ziele `clearLinks`, `clearRegisterLinks`,
`replaceDocuments` und `replaceRegister` deshalb nicht einzeln starten.
Bei abgebrochenem Replace den ursprünglichen Import wie oben beschrieben
wiederholen. War nur der letzte SQL-Schritt betroffen, genügt `relink`.
Ein regulärer Lauf ohne Änderungen endet vor der Löschung mit `NO_DATA`.

[Auflösungsregeln und Prüfung](linker.md)

## Amtlich bestätigter Rückzug eines RRB

Den MCP-Server vor dem Rückzug stoppen. Während des Laufs darf kein anderer
Job schreiben. Genau eine bestätigte Geschäftsnummer angeben und denselben
Indexpfad wie beim MCP-Server verwenden. Ein fehlender Treffer im Portal
löst keinen Rückzug aus.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target withdrawRrb --param dbSchema=solex \
    --param rrbNumber="$RRB_NUMBER" --param indexDir=/daten/solex/index
```

Das Ziel löscht das gesamte Dataset. `dryRun` gilt nur für die Archivbereinigung.
Vor dem Leeren der Links prüft [check_withdrawal.sql](../gretl/sql/check_withdrawal.sql)
die Zuordnung des Entscheids zum Dataset. Dann entfernt `Ili2pgDelete` das Dataset,
der SQL-Linker berechnet alle Verknüpfungen neu und `SoLexReindex` veröffentlicht
beide Lucene-Indizes. In anderen RRB bleiben die zitierten Originalstellen erhalten.
Ein direktes Zitat des zurückgezogenen Entscheids hat danach den Status
`KeinTreffer` und den Grund `DECISION_NOT_FOUND`.

Die Tasks haben eigene Transaktionen. Nach einem Abbruch den Zustand des
Datasets prüfen. Ist es noch vorhanden, nach Fehlerbehebung den Rückzug
wiederholen. Ist es bereits entfernt, bei Bedarf `relink` und anschliessend
`reindex` ausführen. Erst nach erfolgreicher Kontrolle den MCP-Server mit
der neuen Indexgeneration wieder freigeben.

Archiv, vorbereitete Eingaben, XTF, Sicherungen und ältere Indexgenerationen
bleiben erhalten. Vor einer Wiederherstellung oder Nachführung zurückgezogene
Entscheide organisatorisch ausschliessen. Es gibt keine technische Sperrliste.
Die Archivbereinigung bleibt ein separater Wartungsschritt.

Für den isolierten Pilotversuch mit RRB 2023/1122 den lesenden Test
`python3 tests/mcp/withdrawal.py present` mit der [MCP-Konfiguration](../mcp/README.md)
vor dem Rückzug ausführen. Danach mit `absent` prüfen. Für den Wiederimport
in der Testdatenbank nur den vorbereiteten RRB mit `source=rrb` und
`prepared=true` über `load` einlesen, `reindex` ausführen und nochmals
`present` prüfen. Die JSON-Ausgaben der beiden `present`-Läufe vergleichen.

## Bestandsinventare und gemeinsames Archiv

Leere CSV-Dateien gelten nur nach erfolgreichem Export als leerer Bestand.
Die Abfragen für [RRB](../gretl/sql/rrb_inventory.sql) und
[BGS](../gretl/sql/bgs_inventory.sql) liefern optionale NULL-Werte als leere
Felder, damit der CSV-Writer alle Spalten ausgibt. Die Leser verwenden die
Spaltennamen der Kopfzeile.

[SourceArchive](../gretl-tasks/src/main/java/ch/so/agi/solex/gretl/archive/SourceArchive.java)
speichert beide Quellen gemeinsam unter `archive/<erste zwei Hexzeichen>/<sha256>.bin`.
Ein Download wird zunächst im Archiv zwischengespeichert. Nach erfolgreichem
Lesen bleibt ein identisches, intaktes Original bestehen. Fehlende oder
beschädigte Dateien werden atomar durch die geprüften Bytes ersetzt.
Die Importer bleiben unabhängig von GRETL.

## Archiv manuell bereinigen

Für den Erstimport ist keine Bereinigung nötig. Das Archiv muss ausschliesslich
zum ausgewählten Datenbestand gehören. Während einer Nachführung, bei noch
ausstehendem Wiederanlauf oder vor dem Import vorbereiteter Originale darf
keine Bereinigung laufen. Zu diesen Zeitpunkten können benötigte Dateien im
Archiv liegen, die PostgreSQL noch nicht kennt.

Zuerst den Probelauf starten. Beide Aufrufe benötigen ein jeweils neues
`runDir`. Das übergeordnete Verzeichnis muss existieren.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target cleanupArchive --param dbSchema=solex \
    --param archive=/daten/solex/archive --param runDir=/daten/solex/cleanup-001 \
    --param cleanupReport=/daten/solex/cleanup.csv --param dryRun=true
```

`dryRun=true` ist voreingestellt. Der Task ermittelt die nicht referenzierten
Dateien aus beiden frisch exportierten Inventaren. Die CSV-Datei enthält
`sha256,sizeBytes`. Das Log weist auch fehlende Originale aus. Vor dem Löschen
die Datenbankzuordnung, Bestandszahlen und Kandidaten prüfen. Bei unerwarteten
Abweichungen zuerst die Ursache abklären.

Die Begleitdatei `cleanup.csv.sha256` bindet den Bericht an Archivpfad, Schemanamen
und die Information, welche Quellen Daten enthalten. Beide Dateien unverändert
aufbewahren. Für einen neuen Probelauf einen neuen Berichtsnamen wählen.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target cleanupArchive --param dbSchema=solex \
    --param archive=/daten/solex/archive --param runDir=/daten/solex/cleanup-002 \
    --param cleanupReport=/daten/solex/cleanup.csv --param dryRun=false
```

Der Löschlauf exportiert beide Inventare erneut. Er prüft Grösse und SHA-256
aller weiterhin überflüssigen Kandidaten vor dem ersten Löschen. Neue Kandidaten,
erneut referenzierte Dateien, fremde Dateien und symbolische Links bleiben erhalten.
Zwei leere Inventare sperren den Löschlauf. Filter, eine einzelne Quelle sowie
`prepared=true`, `offline=true` oder `force=true` sind unzulässig. Das Löschen im
Dateisystem ist nicht transaktional. Nach einer Unterbrechung kann der Löschlauf
mit demselben Bericht und einem neuen Laufverzeichnis wiederholt werden.

## RRB beschaffen und Änderungen erkennen

Der Zeitraum bezieht sich auf das Sitzungsdatum inklusive beider
Grenzen. Innerhalb der Publikationsfrist von 17 Tagen warnt der Job und
behält den Zeitraum bei. Er prüft bei der Suche die Seitenbereiche und
die Gesamtzahl der Treffer. Ein fehlender Eintrag führt zu einer Warnung
und keiner Löschung. Bei einer nicht abrufbaren Einzelnummer bricht der
Lauf ab. Explizit nicht öffentliche Beschlüsse werden übersprungen und
gezählt. Bei öffentlichen Beschlüssen muss genau ein RRB-Haupttext vorliegen.

Der Fetch-Task lädt die Detailseiten und alle zugehörigen PDF-Dateien
erneut. Die Originale werden anhand von SHA-256 archiviert. Auch eine rein
technisch geänderte HTML-Datei kann dadurch bis zur Bereinigung im Archiv
liegen. Nur fachliche Änderungen führen zu einer neuen JSON-Datei. Die
[Vergleichsregeln und Betriebsarten](examples/README.md) beschreiben
`force` und `offline` (beide standardmässig `false`). Ohne Netz prüft der
Task die Originale gegen das Inventar. Mit `--param offline=true --param force=true`
erzeugt er zusätzlich die Eingaben aus dem lokalen Bestand.

## BGS beschaffen und Änderungen erkennen

Ohne Auswahl liest `SoLexBgsFetch` den LexWork-Katalog einschliesslich
aufgehobener Erlasse. Mit `--param bgsNumbers=711.1,131.45` prüft er nur
die genannten Erlasse direkt. Für jede frühere, aktuelle oder künftige
Fassung prüft er das LexWork-JSON, das PDF und die aktiven Einzelanhänge.
Die Versions-IDs im Inventar ergeben sich aus den PDF-URLs. Dadurch bleibt
auch ein Wechsel der aktuellen Fassung nachvollziehbar.

Bei gültiger archivierter Prüfsumme und vorhandenem ETag sendet der Task
`If-None-Match`. Bei HTTP 304 verwendet er das archivierte Original.
Ändern sich URL, Format, SHA-256 oder der Dokumentbestand, entsteht eine
JSON-Datei für den ganzen Erlass. Ein neues Abrufdatum oder ETag allein
löst keinen Import aus. Mit `--param force=true` werden alle ausgewählten
Erlasse ausgegeben. Der bedingte Abruf bleibt aktiv.

Fehlt im Prüfumfang ein bisheriger Erlass oder eine bisherige Versions-ID,
bricht der gesamte Lauf ab. Der Task veröffentlicht das Ausgabeverzeichnis
erst nach erfolgreichem Abschluss. Bereits archivierte Dateien bleiben erhalten.

Mit `--param offline=true` prüft der Task nur die Originale gegen das CSV.
Mit zusätzlichem `--param force=true` rekonstruiert er die JSON-Eingaben.

## Persistente Volltextsuche

Nach Installation der GRETL-Erweiterung und erfolgreichem Dokumentimport ausführen.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --param indexDir=/daten/solex/index --target reindex
```

[Suche über die CLI und Quellenzuordnung](../search/README.md#lucene)

## Alte Indexgenerationen bereinigen

Der Probelauf ist voreingestellt. `cleanupIndexes` benötigt nur das lokale
Indexverzeichnis und die installierte GRETL-Erweiterung. Die Datenbank und
`dbSchema` werden für dieses Ziel nicht benötigt.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target cleanupIndexes --param indexDir=/daten/solex/index
```

**Vor dem Löschlauf alle MCP-Server und CLI-Leser dieses Verzeichnisses stoppen.**
Sie können noch ältere Generationen geöffnet haben. Der Task erkennt laufende
Leser nicht. Die Löschliste wird bei jedem Aufruf neu ermittelt.

```sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target cleanupIndexes --param indexDir=/daten/solex/index --param dryRun=false
```

Anschliessend den MCP-Server wieder starten. Der Task öffnet beide aktuellen
Indizes und prüft die Lucene-Dateiprüfsummen. Bei fehlendem oder ungültigem
`CURRENT` oder einer beschädigten aktiven Generation bricht er ab.
Er berücksichtigt nur vollständige ältere Verzeichnisse nach dem Muster
`index-[0-9]+` mit den beiden Lucene-Indizes `rrb` und `bgs`. Symbolische
Links, unerwartete Dateien und unvollständige Generationen bleiben erhalten.
Einträge mit `SKIP` im Log bei Bedarf manuell prüfen.

`cleanupIndexes` und `reindex` verwenden dieselbe Schreibsperre, auch beim
Probelauf. Die leere Datei `maintenance.lock` kann danach bestehen bleiben.
Für beide Ziele dieselbe aktualisierte GRETL-Erweiterung einsetzen.
