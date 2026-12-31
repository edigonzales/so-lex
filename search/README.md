# Deterministische Recherche

## A · Erlasse und Fassungen

Die [fünf SQL-Dateien](src/main/resources/sql) lesen direkt aus dem INTERLIS-Fachschema.
In DBeaver das Fachschema als aktives Schema wählen, die Datei als einzelne
Anweisung ausführen und die benannten Parameter binden. Nicht benötigte
Werte als SQL-NULL übergeben, auch bei Datum, UUID und Boolean.
Für alle Abfragen derselben Recherche denselben Datenstand verwenden.

| Datei | Eingaben | Ergebnis |
|---|---|---|
| [find_law.sql](src/main/resources/sql/find_law.sql) | `:query` z. B. PBG, BGS 711.1 oder 711.1 | Eine Zeile je Erlass. Exakter Vergleich ohne Beachtung der Grossschreibung mit amtlichen Titeln und Kurzbezeichnungen aller Fassungen. Kommagetrennte Kurzbezeichnungen und Registerkürzel werden einzeln berücksichtigt. Bei mehreren Treffern den Erlass explizit wählen. |
| [list_versions.sql](src/main/resources/sql/list_versions.sql) | `:bgs` als Text, z. B. 711.1 | Alle Fassungen absteigend nach Beginn, einschliesslich künftiger Fassungen. |
| [get_version.sql](src/main/resources/sql/get_version.sql) | `:bgs`, `:as_of`, `:version` | Stichtag oder Versionskennung (z. B. LexWork:5470), sonst CURRENT_DATE der Datenbanksitzung. Gültig ab einschliesslich, Ende und Aufhebung ausschliesslich. Eine explizite Versionskennung erlaubt auch historische und künftige Fassungen. |
| [read_provision.sql](src/main/resources/sql/read_provision.sql) | `:version_id`, `:element_id`, `:kind`, `:number`, `:paragraph`, `:letter`, `:item`, `:full_context` | Originaltext in Quellreihenfolge, eine Zeile pro Textabschnitt bzw. Gliederungselement ohne eigenen Text. |
| [get_outline.sql](src/main/resources/sql/get_outline.sql) | `:version_id`, `:root_id` | Abschnitte einschliesslich Kapitel und Teile sowie Paragraphen und Artikel. Optional nur der Teilbaum ab der Element-UUID inklusive Wurzel. Eine fremde Wurzel oder fehlende Gliederung ergibt keine Zeilen. |

## Beispiel für § 18 Abs. 2 PBG

1. Mit `PBG` den Erlass finden. Die Spalte `bgs` enthält `711.1`.
2. In get_version für `711.1` den Stichtag `2024-10-01` und NULL für die Version einsetzen.
   Bei `ok` die UUID aus `version_id` für den Wortlaut und die Gliederung übernehmen.
   `version` enthält die separate LexWork-Kennung.
3. In read_provision `element_id=NULL`, `kind=Paragraph`, `number=18`, `paragraph=2` wählen.
   Für Artikel gilt `kind=Artikel`. Absatz, Buchstabe und Ziffer sind optionale
   Textwerte entlang der tatsächlichen Hierarchie. NULL für `letter`, `item`
   und `full_context` liefert den Absatz mit seinen Untergliederungen.
   Mit TRUE erscheint der ganze Paragraph. `in_selection` markiert die
   angefragte Stelle und deren Kinder. Alternativ `element_id` aus dem
   Verweisziel angeben und alle fachlichen Adressparameter auf NULL setzen.
   Beide Varianten verlangen dieselbe `version_id`. Bei Fassungen ohne
   Normstruktur kann die UUID eines texttragenden Elements für den
   Direktabruf des eigenen Textes verwendet werden.
4. In get_outline zunächst NULL für `root_id` setzen. Für den Teilbaum
   Ortsplanung die `element_id` dieser Zeile als Wurzel übernehmen.

`invalid_request` bezeichnet die gleichzeitige Eingabe von Stichtag und
Versionskennung. Bei `no_version` oder `ambiguous_version` fehlt eine
eindeutige Fassung. Die Normabfrage unterscheidet `no_structure`
(keine nummerierten Normen), `no_element`, `ambiguous_element`,
`repealed` und `no_text` (Platzhalter). Bei diesen Status bleibt der
Wortlaut leer. Ein Platzhalter allein belegt keine Aufhebung.

`source_url` und `print_url` sind die archivierten Quelladressen. Eine
LexWork-Adresse ohne Versionsnummer kann später andere Inhalte liefern.
Für reproduzierbare Belege Versionskennung und `source_sha256` aufbewahren.
Bei PDF-Fassungen stehen Seitenangaben am Textabschnitt. `structure_origin`
kennzeichnet insbesondere rekonstruierte Gliederungen.

## Integrationstest A

Im Repository-Stamm mit Python 3 und einem psql-Client ausführen.
Der Test verwendet ausschliesslich lesende Transaktionen und benötigt den
vollständigen BGS-Pilotbestand vom Dezember 2026. Die Sollzahlen sind an
diesen Bestand gebunden. Die Verbindung kann auch über PG-Umgebungsvariablen
konfiguriert werden.

```sh
python3 tests/search/check.py psql -v schema=solex -d solex
# Alternativ mit dem psql-Client des Containers
python3 tests/search/check.py docker exec -i "$CONTAINER" psql -U solex -d solex -v schema=solex
```

Die Bestandsprüfung liest jede BGS-Nummer, jede Fassung und alle
Inhaltsverzeichnisse. Für den Wortlaut prüft sie pro Fassung die erste
nummerierte Norm in Dokumentreihenfolge, ersatzweise den Status bei
fehlender Struktur. Einzelne Referenzfälle ergänzen diesen technischen Test.

## B · Entscheide finden und lesen

Die bestehenden SQL-Dateinamen und der Parameter :rrb bleiben erhalten.
Der interne Schlüssel der View decision_lookup lautet beispielsweise
2024/460 für einen RRB oder GER:4/2014 für eine Publikation. Bei rrb_metadata,
related_rrb und related_sections beschränkt :allowed die Treffer auf ein
text[] mit diesen Schlüsseln. NULL lässt sämtliche Entscheide zu.
Die folgenden Beispiele und Rangfolgen beziehen sich auf den Pilotbestand vor
der [Erweiterung um GER](../docs/ger.md).

Alle folgenden Dateien liegen im [gleichen SQL-Verzeichnis](src/main/resources/sql).
Sie lesen direkt aus dem Fachschema. In DBeaver die SQL-Datei öffnen, das
Fachschema aktivieren und die Anweisung ausführen. Die Beispiele unten geben
die Parameterwerte für den Bindungsdialog an. Nicht verwendete Parameter
als SQL-NULL binden. UUIDs sind INTERLIS-Objektidentifikatoren.

| Datei | Parameter und Beispiel | Ergebnis |
|---|---|---|
| [rrb_metadata.sql](src/main/resources/sql/rrb_metadata.sql) | `:rrb`, `:title` = `planung balsth`, `:from_date` und `:to_date` = `2024-03-26`, `:department` = `BJD`, `:page` = 1 | RRB 2024/460. Maximal zehn Treffer pro Seite mit Gesamtzahl je Zeile. Die erste Seite ist 1. Auf leeren Seiten enthält eine Zeile mit `rrb=NULL` die Gesamtzahl. |
| [get_rrb_documents.sql](src/main/resources/sql/get_rrb_documents.sql) | `:rrb` = `2017/1940` | Haupttext, Detailseite und weitere Quelldokumente mit Prüfsumme, `has_text` je Dokument und allfälligen Seitenhinweisen. |
| [get_rrb_outline.sql](src/main/resources/sql/get_rrb_outline.sql) | `:rrb` = `2024/460`, `:number` oder `:element_id` für Teilbaum, sonst beide NULL | Elemente in Lesereihenfolge mit Eltern-UUID, Rolle und Seiten des eigenen Textes. Das Dokument ist die Wurzel. |
| [read_rrb.sql](src/main/resources/sql/read_rrb.sql) | `:rrb` = `2024/460`, `:number` = `3.2` oder `:element_id` aus der Gliederung, `:full_context` = true | 38 Textabschnitte auf Seiten 6–52. Ohne Untergliederung enthält die Ziffer hier nur die Überschrift. |

Alle Metadatenfilter sind optional und werden mit UND kombiniert. Die
Geschäftsnummer hat die Form Jahr/Nummer. Jedes Titelwort muss als wörtlicher
Teilstring vorkommen, unabhängig von Reihenfolge und Grossschreibung. Beide
Sitzungsdaten sind eingeschlossen. Die Federführung akzeptiert den vollen Namen
oder ein Kürzel aus dem mit `updateRegister` importierten Register. Bei
`has_text=false` bleibt der RRB über Metadaten recherchierbar.

`read_rrb` verlangt genau eine Ziffer oder UUID. `invalid_input`, `not_found`,
`ambiguous_element` und `no_text` liefern keinen Wortlaut. Bei Mehrdeutigkeit
die UUID aus der Gliederung verwenden. Für das ganze Dokument die Wurzel-UUID
mit `full_context=true` übergeben. Die Abschnittsrolle beschreibt die Gliederung.
Sie beweist nicht, wer eine bestimmte Aussage gemacht hat.

## C · Ausgehende Verweise

| Datei | Parameter und Beispiel | Ergebnis |
|---|---|---|
| [get_rrb_references.sql](src/main/resources/sql/get_rrb_references.sql) | `:rrb` = `2024/460`, optional `:element_id` und `:full_context` wie beim Lesen | Alle Ziele je Zitat in `targets`. Ohne UUID alle 543 Zitate, einschliesslich offener und mehrdeutiger Verweise. |
| [get_reference.sql](src/main/resources/sql/get_reference.sql) | `:reference_id` aus der Verweisliste, z. B. `39633b0d-dd6e-3c81-b1c0-b8f0246fc666` | Eine Zeile je Ziel mit Status, Grund, Zuordnungsregel, zusätzlichen Fundstellen und Belegfassungen. Ohne Ziel bleibt eine Zeile mit leerer Ziel-UUID. |

Die UUIDs in `supporting_evidence` lassen sich einzeln mit `get_evidence`
nachlesen. `supporting_versions` belegt die Zuordnung eines Kürzels.
Die verknüpfte Fassung steht in `version_id`. Bei einem Bereich kann ein
einziger Verweis mehrere Ziele haben.

## D · Eingehende Verweise

| Datei | Parameter und Beispiel | Ergebnis |
|---|---|---|
| [find_rrb_by_provision.sql](src/main/resources/sql/find_rrb_by_provision.sql) | `:bgs` = `721.521`, optional `:version` = `LexWork:5292`, `:kind` = `Artikel`, `:number` = `1`, `:paragraph` = `2` | RRB 2015/1969, Seite 2. `kind` und `number` zusammen angeben. Alternativ nur `:version_id` und `:element_id` für einen Teilbaum setzen. Für § 9 PBG die Werte `711.1`, `Paragraph`, `9` verwenden. |
| [find_rrb_by_decision.sql](src/main/resources/sql/find_rrb_by_decision.sql) | `:rrb` = `2024/460` | RRB 2025/1213, Seite 9. Alternativ `:court` und `:decision_number` oder `:collection` mit `:volume`, `:division`, `:page_number` (BGE) bzw. `:year`, `:number` (SOG/BVGE). Optional `:consideration` exakt. Unbenutzte Parameter mit NULL belegen. |

Eine Zeile entspricht einem Ziel. Für die Anzahl verschiedener Entscheide nach
`rrb` gruppieren. Ohne Normangabe genügen belegte Erlassziele, ohne Fassung
werden alle Fassungen berücksichtigt. Bei einer Norm zählen auch verknüpfte
Untergliederungen. Eine bloss vermutete Absatznummer genügt nicht. Bei
`TeilweiseAufgeloest` die tatsächlich erreichte Ebene und den Grund prüfen.

## E · Gemeinsame Ziele und Originalstellen

| Datei | Parameter und Beispiel | Ergebnis |
|---|---|---|
| [related_rrb.sql](src/main/resources/sql/related_rrb.sql) | `:rrb` = `2024/460` | Bis zu zehn andere RRB nach Summe der IDF-Gewichte gemeinsamer Ziele. |
| [related_sections.sql](src/main/resources/sql/related_sections.sql) | `:rrb` = `2024/460`, `:element_id` = `976a4fa0-2836-34dc-b243-188210f63d98` (Ziffer 3.2.2.3) | Bis zu zehn andere RRB mit der jeweils ähnlichsten Erwägung oder dem ähnlichsten Buchstaben. |
| [get_evidence.sql](src/main/resources/sql/get_evidence.sql) | `:evidence_id` = `3af09230-7afe-3289-979d-528497a512d9`, `:context` = 120 | Wortlaut, Seiten, Quellenadresse, Prüfsumme und bis zu 120 Zeichen davor und danach im selben Textabschnitt. |

### Gewichtung und Auswahl

Beide Abfragen fassen aufgelöste BGS-Ziele nach BGS-Nummer, Normart und
Normnummer über alle Fassungen zusammen. Absätze zählen zur übergeordneten
Norm. Eine übereinstimmende Nummer garantiert keinen identischen Wortlaut.
Jedes Ziel erhält das Gewicht `ln(N / df)`. N ist die Zahl aller RRB im
Fachschema. df zählt die unterschiedlichen RRB mit diesem Ziel, auch bei
Zitaten ausserhalb von Erwägungen. Bei einer Nachführung können sich die
Gewichte ändern.

- `related_rrb` berücksichtigt zusätzlich gemeinsam zitierte RRB. Jedes
  gemeinsame Ziel zählt einmal, unabhängig von der Zahl der Zitate.
  `idf_score` ist die Summe seiner Gewichte. Reine Erlassverweise und
  interne Gliederungsstellen tragen nichts bei.
- `related_sections` vergleicht ausschliesslich BGS-Normen. Jede Fundstelle
  gehört zum nächsten Buchstaben innerhalb einer Erwägung, sonst zur
  nächsten Erwägung. Die übergeordnete Erwägung erbt die Verweise ihrer
  Buchstaben nicht. Pro Einheit zählt jede Norm einmal. `similarity` ist die
  gemeinsame Gewichtssumme geteilt durch die Quadratwurzel aus dem Produkt
  beider Gewichtssummen. Bei Gleichstand innerhalb eines RRB gewinnt die
  erste Stelle in Dokumentreihenfolge.

Beide Abfragen liefern nur Treffer mit positivem Gewicht. Für die Sortierung
werden die Werte auf zwölf Nachkommastellen gerundet. Bei Gleichstand folgen
das neuere Sitzungsdatum und dann die Geschäftsnummer. `shared_count` nennt
die Anzahl gemeinsamer Ziele. `shared` enthält je Ziel das Gewicht und zwei
Beispielbelege für `get_evidence` (`source_evidence` und `related_evidence`).

### Fundstelle und Kontext

Die Eingabe-UUID aus `get_rrb_outline` muss zu einer Erwägung oder einem
Buchstaben innerhalb einer Erwägung des angegebenen RRB gehören. Eine fremde
UUID oder eine Stelle ohne gewichtete Normen liefert keine Treffer.

1. Die gefundene Stelle mit `read_rrb` abrufen. Dazu die zurückgegebenen
   Werte `rrb` und `element_id` übernehmen und `number` leer lassen.
2. Für den Zusammenhang `section_id` als `element_id` und `full_context=true`
   übergeben. So erhält man die ganze Erwägung mit den benachbarten Buchstaben.
   In RRB 2026/1476 steht unter 2.3.2.2 b die Rechtsgrundlage und unter c
   die konkrete Prüfung der Begründungspflicht.

Die Rangfolge misst gemeinsame Verweisziele. Ob die Aussagen fachlich
vergleichbar sind, muss anhand der Originalstellen beurteilt werden.

`verified` vergleicht den gespeicherten Wortlaut mit dem Ausschnitt im
importierten Originaltext. Offsets zählen Unicode-Codepunkte ab null, das
Ende ist exklusiv. Die Übereinstimmung mit der PDF-Darstellung muss bei
Bedarf am Original kontrolliert werden.

## Integrationstest B–E

Der Test setzt zusätzlich die 150 Pilot-RRB, das aktualisierte Register
und einen erfolgreichen Lauf von `relink` voraus. Er verwendet dieselbe
psql-Schnittstelle wie A und ausschliesslich lesende Transaktionen.

```sh
python3 -B tests/search/rrb.py psql -v schema=solex -d solex
```

## Lucene

Die [GRETL-Erweiterung](../gretl-tasks/src/main/java/ch/so/agi/solex/gretl/SoLexReindex.java)
liest über [index_text.sql](src/main/resources/sql/index_text.sql) sämtliche Haupttexte
in einer schreibgeschützten PostgreSQL-Transaktion. Die Originaldateien werden für
den Aufbau nicht benötigt. Bei Dokumentänderungen nach `load` explizit
[`reindex` ausführen](../docs/operations.md#persistente-volltextsuche). Ein reines `relink` ändert die Texte nicht.

### Lokal suchen

Im Repository-Stamm mit JDK 25 und dem bereits aufgebauten Index ausführen.

```sh
./gradlew :search:installDist
index=/daten/solex/index
cli=search/build/install/search/bin/search
"$cli" "$index" rrb 'Nichteinzonung Reservezonenanteils 1865'
"$cli" "$index" bgs 'Industriereservezone Eigenbedarf Unternehmen' 2005-01-01
"$cli" "$index" bgs 'Abstellplätze Neubau verkehrsintensive Anlagen Personenwagen'
java -cp 'search/build/install/search/lib/*' tests/search/FullTextPilot.java "$index"
```

Beim RRB kann das vierte Argument eine auszuschliessende Geschäftsnummer sein.
Bei der BGS gilt ohne Datumsargument der lokale Kalendertag. Der Pilot-Test
verwendet festgelegte Stichtage und benötigt die entsprechenden Fassungen.

### Treffer verstehen

[FullText](src/main/java/ch/so/agi/solex/search/FullText.java) öffnet einen vorhandenen
Index und liefert bis zu zehn verschiedene Entscheide oder Bestimmungen.
GermanAnalyzer und BM25 (1,2 und 0,75) werten bis zu 64 unterschiedliche, im Index
vorhandene Terme aus. Die Auswahl gewichtet Häufigkeit im Suchtext und Seltenheit
im Bestand. Mindestens ein Term muss vorkommen. Bei der BGS gelten Fassungsbeginn
einschliesslich, Fassungsende und Aufhebung ausschliesslich. Die Termstatistik
umfasst alle Fassungen. Der beste Treffer bestimmt den Rang der Gruppe.

`decisions` liefert pro RRB ein `Decision` mit Geschäftsnummer und `hits`.
Die Liste umfasst die besten Fenster von höchstens drei verschiedenen
Gliederungselementen, absteigend nach BM25. Entscheidend ist die Element-UUID.
So dürfen zwei Buchstaben «a» aus verschiedenen Teilbäumen erscheinen.
Mehrere Fenster derselben Erwägung belegen nur einen Platz. Auch bei
`limit=1` werden bis zu drei Stellen des ersten RRB gesucht. Die Fundstellen
können unterschiedliche Beschwerden im selben Beschluss betreffen.
Bei `provisions` bleibt es beim besten Treffer pro Bestimmung.

- RRB verwenden je Textabschnitt bis zu acht nichtleere Originalzeilen mit vier
  Zeilen Schrittweite pro Seite. Ein Zusatzfenster umfasst bis zu vier Zeilen
  beidseits des Seitenwechsels. Die Normalisierung folgt `SourceText.reading()`.
- Paragraphen und Artikel liefern eine Einheit je erkanntem Absatz samt gemeinsamem
  Text und untergeordneten Buchstaben und Ziffern. Ohne Absatz bleibt die Norm
  zusammen. Platzhalter werden übersprungen. Bei PDF-Fassungen ohne Normstruktur
  werden Textfenster gebildet und nach Gliederungselement gruppiert.
- `Hit.reading` ist der normalisierte Lesetext. Ein Fenster kann mitten im Wort
  beginnen. Für Belege im Original nachlesen. Jede `Source` nennt Textabschnitt-UUID,
  Pfad, Beginn ab null und exklusives Ende in Unicode-Codepoints sowie physische
  PDF-Seiten ab eins. Beim strukturierten LexWork-Text bleiben die Seiten leer.
  Die Bereiche bezeichnen die beteiligten Originalstellen der Sucheinheit.
  Sie sind keine Hervorhebung einzelner Suchwörter. URL und SHA-256 gehören zum
  Haupttext. `versionId` und `elementId` ermöglichen den SQL-Direktabruf.

### Betrieb

Ein Schreiber, persistentes lokales Dateisystem mit atomarem Umbenennen.
Jeder Aufbau erzeugt unter `indexDir` eine eigene Generation mit `rrb` und `bgs`.
Erst nach erfolgreichem Öffnen beider Indizes wechselt die Datei `CURRENT`.
Bereits offene Leser behalten ihre Generation. Nach erfolgreicher Nachführung
Leser neu öffnen. Bei einem Abbruch den Index vor einer Freigabe erneut aufbauen,
da Datenbank und bisherige Generation voneinander abweichen können.
Frühere Generationen bei gestoppten Lesern über
[`cleanupIndexes`](../docs/operations.md#alte-indexgenerationen-bereinigen) entfernen.
Unvollständige Verzeichnisse aus abgebrochenen Läufen separat prüfen.
