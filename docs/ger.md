# Öffentliche GER des Bau- und Justizdepartements

Der [Katalog](../gretl/ger.tsv) fixiert die 79 Publikationen des
[BJD im GER-Portal](https://ger.so.ch/?tx_solr%5Bfilter%5D%5B1%5D=department%3ABau-+und+Justizdepartement).
Die Portalrubrik bezeichnet das Departement. Die entscheidende Instanz
und die Art ergeben sich aus dem veröffentlichten Dokument. Der Pilot umfasst
25 Regierungsratsbeschlüsse, 48 als Beschwerdeentscheid eingeordnete
Departementsentscheide und sechs sonstige Entscheide, darunter fünf
der Anwaltskammer. Die Einordnung ist eine Arbeitsgrundlage für die fachliche Abnahme.

## Erstimport und Nachführung

Zuerst ein neues Fachschema mit dem aktualisierten Modell, der View
`decision_lookup` und dem Register gemäss [lokaler Anleitung](local.md)
einrichten. Ein älteres Schema kann die neuen Attribute nicht aufnehmen.
Bestehende Datenbanken und Archive bis zur Abnahme aufbewahren.

~~~sh
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target load --param dbSchema=solex --param source=ger \
    --param archive="$SOLEX_HOME/archive" --param runDir="$SOLEX_HOME/ger-001"
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target reindex --param dbSchema=solex --param indexDir="$SOLEX_INDEX_DIR"
~~~

Danach den MCP-Server neu starten. Für jeden Online-Lauf ein neues
Laufverzeichnis wählen. `source=both` behält die Bedeutung RRB und BGS.

1. `gerInventory` exportiert die vorhandenen GER aus dem Fachschema.
2. `SoLexGerFetch` lädt die im Katalog verzeichneten PDFs und vergleicht
   Metadaten, URL und SHA-256. Das Abrufdatum allein löst keinen Import aus.
   Neue Publikationen im Portal müssen zuerst im Katalog ergänzt werden.
   Fehlende Downloads, doppelte Publikationsnummern im Jahr oder weggefallene
   Katalogeinträge zum vorhandenen Bestand brechen den Online-Lauf ab.
3. Die Originale liegen separat unter `archive/ger/HH/SHA256.bin`. Die
   Archivbereinigung für RRB und BGS lässt sie unangetastet. Es gibt noch
   keine automatische Bereinigung dieses Unterverzeichnisses.
4. `SoLexGerImport` verarbeitet die ausgewählten JSON-Dateien zu XTF. Die
   gemeinsame Validierung erfolgt vor dem Löschen der abgeleiteten Links.
   `Ili2pgReplace` ersetzt jedes Dataset vollständig, danach läuft der SQL-Linker.
   Ohne Änderungen endet der Job vor der Validierung.
5. `offline=true` prüft die lokal archivierten Dateien anhand des Datenbankinventars.
   Mit `force=true` werden zusätzlich alle inventarisierten GER neu verarbeitet.
   Online erzwingt `force=true` die Verarbeitung des gesamten Katalogs.

## Identität und Belege

Die GER-Nummer bezeichnet die Publikation. GER 4/2014 hat den Schlüssel
`GER:4/2014` und das Dataset `ger-2014-4`. Das separate Original RRB 2014/345
behält sein eigenes Informationsobjekt. Die Geschäftsnummer kann in beiden
Dokumenten stehen. Der Linker sucht für ein RRB-Zitat ausschliesslich ein
Original. Für GER-Zitate verwendet er Sammlung, Jahr und Nummer. Laufende
Kopfzeilen und die Eigenangabe des publizierten RRB erzeugen kein Zitat.

Der [SQL-Linker](../gretl/sql/link/publications.sql) berechnet bei jedem
`relink` im Dataset `links` die Klasse `Links.Publikationsbezug` neu.
`RRB_NUMBER_DATE_AUTHORITY` verlangt genau ein RRB-Original mit derselben
Geschäftsnummer. Erst danach müssen Entscheiddatum und Instanz übereinstimmen.
Bei fehlenden Angaben oder mehreren Kandidaten bleibt die Zuordnung offen.
Eine Publikation hat höchstens ein Original, ein Original beliebig viele
Publikationen. Die UUID des Bezugs entsteht aus beiden Entscheid-UUIDs.

Im Pilot passt GER 4/2014 zu RRB 2014/345. Von den übrigen 24 als RRB
publizierten GER fehlt bei sechs die Geschäftsnummer und bei 18 das Original.

Das Publikationsjahr kann vom Entscheiddatum abweichen. Bei GER 20/1992
bleibt das Datum offen. Bei GER 4/2008 folgt der Katalog der PDF-Angabe
anstelle der abweichenden Jahresangabe im Portal. Eine fehlende Geschäftsnummer
wird nicht aus der Publikationsnummer abgeleitet.

Ein Gliederungselement mit Rolle Leitsatz bündelt die einzelnen Leitsätze als
Textabschnitte. Die Gliederung wird aus dem PDF rekonstruiert. GER 6/1997
ist ein zusammenfassender Auszug ohne separate nummerierte Erwägungen.
Unzulässige XML-Steuerzeichen werden vor der Offsetberechnung durch U+FFFD
ersetzt und als Seitenhinweis sichtbar. Die PDF-Dateien bleiben unverändert.

## Prüfung

Nach dem Pilotimport der 150 RRB, 1491 Erlasse und 79 GER mit den
[Umgebungsvariablen](local.md) für MCP ausführen.

~~~sh
docker compose exec -T db psql -U solex -v schema=solex < tests/ger/check.sql
python3 tests/mcp/local.py --ger
~~~

Zusätzliche Grenzfälle prüft `psql -v ON_ERROR_STOP=1 -f tests/ger/publications.sql`
mit einer lokalen psql-Verbindung zur Pilotdatenbank und temporären Tabellen.

Die bisherigen Rangtests mit 150 RRB laufen vor dem GER-Import. Neue Dokumente
verändern die Häufigkeiten im Volltextindex und im Verweisgraphen.
Dieser Aufbau ist ausschliesslich für die öffentlichen Quellen vorgesehen.

## Prüfergebnis für den öffentlichen Pilotbestand

Der kombinierte Test mit ARM64-PostGIS umfasste 1’491 Erlasse mit 3’335
Fassungen, 150 RRB und 79 GER. Der erste Aufbau verwendete vorhandene
XTF-Dateien. Wegen der unsortierten Dateiliste eines temporären Hilfsjobs
mussten die Dataset-Namen in der isolierten Testdatenbank über die fachlichen
Schlüssel korrigiert werden. Der Hilfsjob meldete nach dem erfolgreichen
Datenimport einen Klassenladefehler. Die SQL-Prüfung vergleicht Schlüssel,
Dataset und Basket. Die 150 RRB und 79 GER durchliefen anschliessend den
regulären Job. Ein vollständiger Neuimport der BGS aus den amtlichen Quellen
war nicht Teil dieser Prüfung.

| Prüfung | Ergebnis |
|---|---|
| GER-Gliederung | 189 Leitsätze in 78 Publikationen |
| GER-Zitate aller Arten | 1’822, davon 590 vollständig und 154 teilweise aufgelöst |
| Explizite GER-Zitate in RRB | 7 von 26 aufgelöst |
| Explizite GER-Zitate in GER | 4 von 5 aufgelöst |
| Fundstellen aus allen Quellen | 31’798 mit übereinstimmendem Wortlaut |
| Wiederholung im separaten Testschema mit PBG und RRB | 79 Offline-Ersetzungen, danach online keine Änderungen |

Die offenen GER-Zitate verteilen sich auf 5/1969, 4/1984, 9/1993, 4/1999,
4/2001 und 6/2010. Diese Publikationsschlüssel fehlen im BJD-Katalog.
Die technischen Prüfungen belegen die Konsistenz des extrahierten Texts.
Eine fachliche Prüfung jeder Erwägung und jeder Verknüpfung steht noch aus.
