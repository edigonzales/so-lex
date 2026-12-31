# SO-LEX MCP · Entscheide und BGS

Lokaler Server über stdio mit dem Java-MCP-SDK 2.2.1. JDK 25 und das Fachschema
sind erforderlich. Ohne `SOLEX_INDEX_DIR` stehen die vierzehn direkten
PostgreSQL-Abfragen bereit. Für `search_decisions` und `search_bgs` den Pfad einer mit `reindex`
veröffentlichten Generation setzen. Für die Datenbank genügt ein Lesekonto. Das Passwort über die
Umgebung des Prozesses als `SOLEX_PASSWORD` setzen.

```sh
./gradlew :mcp:installDist
export SOLEX_INDEX_DIR=/daten/solex/index
export SOLEX_JDBC_URL=jdbc:postgresql://localhost:5432/solex
export SOLEX_SCHEMA=solex
export SOLEX_USER=solex
mcp/build/install/mcp/bin/mcp
```

Beim Start liest der Server `CURRENT` einmal für beide Suchwerkzeuge.
Nach einem Indexwechsel den Server neu starten. Vor dem
[Löschen alter Generationen](../docs/operations.md#alte-indexgenerationen-bereinigen)
alle Server und CLI-Leser stoppen. Die Suche prüft bei Treffern
die Zuordnung der Element-UUID zum Entscheid und die Prüfsumme der Quelle.
Ein fehlendes Element oder eine widersprechende Prüfsumme führt zum Fehler.
Das ersetzt keine Abstimmung zwischen Datenbank und Index nach einer Nachführung.

```json
{
  "name": "search_decisions",
  "arguments": {
    "query": "Wann kann der Regierungsrat auf die Durchführung eines Augenscheins verzichten?",
    "limit": 10
  }
}
```

`limit` ist optional und liegt zwischen 1 und 10, Standard 10. Die Antwort
enthält `results` in `structuredContent` und als JSON im Textteil. Ein leerer
Bestand an Treffern ergibt eine leere Liste. Je Entscheid erscheinen bis zu
drei verschiedene Gliederungselemente. Einträge ohne optionale Angaben lassen
die Felder weg. `page_from` und gegebenenfalls `page_to` beziehen sich auf das
Trefferfenster. Die Rolle stammt aus der Gliederung und kann bei Zitaten vom
Sprecher abweichen. Vor fachlicher Verwendung Originalstelle nachlesen.

Der UnifiedHighlighter arbeitet auf dem normalisierten Fenster. Für die
Satzgrenzen schützt der JDK-BreakIterator ausgewählte Abkürzungen und
Tageszahlen vor ausgeschriebenen Monaten. Bei fehlendem Satzschluss oder
mehr als 240 Codepoints kommt der Wortauszug mit höchstens 180 Codepoints
zum Einsatz. Dieser kann mitten im Satz beginnen oder enden.

## Gemeinsame Entscheidwerkzeuge

Die bisherigen RRB-Werkzeuge tragen jetzt die unten verwendeten Namen.
Die SQL-Dateinamen bleiben unverändert. Alle direkten Dokumentaufrufe
akzeptieren alternativ die `decision_id` des Informationsobjekts, `rrb`
oder die vollständige Publikationsangabe. Die Nummer ist Text, das Jahr
eine ganze Zahl. `decision_number` in einem GER-Treffer ist eine ergänzende
Geschäftsnummer. Für Folgeaufrufe empfiehlt sich `decision_id`.

~~~json
{"name":"decision_metadata","arguments":{"collection":"GER","decision_type":"Beschwerdeentscheid"}}
{"name":"get_decision_outline","arguments":{"collection":"GER","publication_year":2021,"publication_number":"1"}}
{"name":"read_decision","arguments":{"collection":"GER","publication_year":2021,"publication_number":"1","number":"2.2"}}
{"name":"search_decisions","arguments":{"collection":"GER","query":"Mitwirkungspflicht"}}
{"name":"find_decisions_by_decision","arguments":{"collection":"GER","publication_year":2009,"publication_number":"2"}}
~~~

Bei `decision_metadata`, `search_decisions` und `find_decisions_by_provision`
grenzt `collection` die Ergebnisse auf `GER` oder `RRB` (Originale) ein.
Bei `find_decisions_by_decision`, `related_decisions` und `related_sections`
heisst dieser Filter `source_collection`, da `collection` hier zum gewählten
Dokument gehört. `decision_type` und `authority` filtern nach exakter
Entscheidart und Instanz. `decision_type=RRB` umfasst auch die im GER
publizierten Regierungsratsbeschlüsse. Ohne Filter bleiben Mehrfachpublikationen
als getrennte Treffer sichtbar. Die IDF-Gewichte beziehen sich auf den Gesamtbestand.

## Volltextsuche in einem Entscheid

Die aktualisierte GRETL-Taskbibliothek installieren, `reindex` ausführen und
den Server neu starten. Die lokale Suche benötigt die neuen Lucene-Felder
`path` und `headingOnly`. Bei einer alten Generation wird der Aufruf mit
einem Fehler abgebrochen, damit kein ungefiltertes Ergebnis erscheint.

```json
{"name":"search_decisions","arguments":{"rrb":"2024/260","query":"rechtliches Gehör","limit":3}}
{"name":"search_decisions","arguments":{"rrb":"2024/260","number":"3.3.11.2","query":"rechtliches Gehör"}}
{"name":"search_decisions","arguments":{"rrb":"2024/260","element_id":"2a71531b-d4cf-397f-ad04-b03b92494374","query":"rechtliches Gehör"}}
```

Mit `rrb` zählt `limit` die verschiedenen Gliederungselemente (1 bis 10,
Standard 10). Das Feld `total_matches` im gefundenen RRB zählt alle
passenden Elemente vor der Begrenzung. Pro Element erscheint das beste
Fenster. Eine Übereinstimmung mit einem analysierten Suchterm genügt.
Besteht der gesamte bereinigte Textabschnitt nur aus Nummer und Titel,
erhalten seine Fenster bei der lokalen Suche die Hälfte des BM25-Werts.
Die globale Suche bleibt unverändert.

Optional schränkt `number` oder `element_id` auf die gewählte Stelle und
alle Nachkommen ein. Bei mehrdeutiger Nummer liefert die Suche
`ambiguous_element`. Die UUID lässt sich mit `get_decision_outline` feststellen.
Unbekannte Beschlüsse, fehlende Ziffern und fremde UUIDs ergeben
`not_found`. Eine gültige Suche ohne Treffer liefert `ok` und eine leere
Liste. Die Auszüge sind Suchhinweise. Zum Lesen `read_decision` verwenden.

## Metadaten und Quelldokumente

`decision_metadata` liefert `total`, `page` und bis zu zehn `results`, absteigend
nach Sitzungsdatum und bei gleichem Datum aufsteigend nach Geschäftsnummer.
Seite 1 ist der Standard. Bei einer leeren Seite bleibt die Gesamtzahl
erhalten. Ohne Filter erscheinen die neuesten Entscheide. Alle Filter sind
kombinierbar. `rrb` sucht die genaue Geschäftsnummer. Alle Wörter von
`title` müssen als Wortteile im Titel stehen. `department` akzeptiert
den Departementsnamen oder ein registriertes Kürzel. Beide Datumsgrenzen
sind eingeschlossen.

```json
{"name":"decision_metadata","arguments":{"title":"planung balsth","department":"BJD","from_date":"2024-03-01","to_date":"2024-03-31"}}
```

`get_decision_documents` liefert Haupttext, Metadaten und weitere Dokumente
inklusive URL, Prüfsumme, Abrufdatum und `page_notes`. Eine unbekannte
Nummer ergibt `not_found` und eine leere Dokumentliste. `has_text` bezieht
sich hier auf jedes einzelne Dokument, bei `decision_metadata` auf den Haupttext.
Es genügt ein Textabschnitt mit mindestens einem Zeichen ausser Leerraum.
Die Vollständigkeit der Extraktion lässt sich daraus nicht ableiten.

```json
{"name":"get_decision_documents","arguments":{"rrb":"2017/1940"}}
```

## Gliederung und Originaltext

`search_decisions` liefert bei untergeordneten Treffern auch `parent_id`. Diese UUID
als `element_id` an `get_decision_outline` übergeben, um Geschwister zu finden.
Ohne Selektor liefert das Werkzeug die ganze Gliederung. Mit `number` oder
`element_id` enthält `elements` das gewählte Element und alle Nachkommen
in Lesereihenfolge. `parent_id` kann ausserhalb des Teilbaums liegen.
`has_children` zeigt weitere Untergliederungen an. Seiten beziehen sich
jeweils auf den eigenen Text des Elements.

```json
{"name":"get_decision_outline","arguments":{"rrb":"2024/260","number":"3.3.11.2"}}
```

`read_decision` verlangt genau einen Selektor. Es liefert `source_url`,
`source_sha256` und unter `sections` pro Textabschnitt eine eigene Zeile
mit `text_id`, `element_id`, unverändertem `original` und verfügbaren
Gliederungs- und Seitenangaben. `include_children` ist standardmässig
false. Bei true werden alle Nachkommen, aber keine Geschwister einbezogen.

```json
{"name":"read_decision","arguments":{"rrb":"2024/260","number":"3.3.8.1","include_children":true}}
```

Beide Werkzeuge melden `ok`, `not_found` oder `ambiguous_element`.
Bei Mehrdeutigkeit eine UUID aus der Gliederung verwenden. Bei `no_text`
gegebenenfalls mit Unterelementen lesen. Ungültige Parameter führen zum
MCP-Fehler.

## Verweise und BGS-Originaltexte

`get_decision_references` liefert pro erkanntem Zitat eine Zeile in `references`.
Ohne `element_id` umfasst die Anfrage den ganzen RRB. Mit UUID ist sie auf
das Element beschränkt, bei `include_children: true` zusätzlich auf alle
Nachkommen. Ein gültiger Bereich ohne Zitate liefert `ok` mit leerer Liste.
Bei fremder oder unbekannter UUID lautet der Status `not_found`.

```json
{"name":"get_decision_references","arguments":{"rrb":"2018/440","element_id":"9418cd0e-7c27-3b44-86a8-f3917c8c836b"}}
```

`element_id` und `section` am Zitat bezeichnen die Quelle. `literal`,
`evidence_id` und Seiten belegen den Wortlaut. Der Status am Zitat und
gegebenenfalls `reason` stammen aus dem SQL-Linker. Auch offene und
mehrdeutige Zitate bleiben sichtbar. `targets` enthält alle ermittelten
Ziele. Bei einem BGS-Ziel mit Fassung und Gliederungselement die beiden
UUIDs **aus dem Ziel** übernehmen. Dessen `kind` und `number` beschreiben
die tiefste Stufe, beispielsweise Buchstabe c). Ein reiner Erlassverweis
enthält keine Normadresse. Ein Entscheid als Ziel hat eine eigene `rrb`.

Beide folgenden Aufrufe lesen dieselbe Stelle mit dem ganzen Paragraphen.

```json
{"name":"read_provision","arguments":{"version_id":"b3dcc2ff-8479-384b-afb3-68fdda5d014a","element_id":"abfcd436-11cb-341f-8515-2ece58021f8c","full_context":true}}
```

```json
{"name":"read_provision","arguments":{"version_id":"b3dcc2ff-8479-384b-afb3-68fdda5d014a","kind":"Paragraph","number":"5","paragraph":"1","letter":"c","full_context":true}}
```

Genau eine Variante verwenden. Die fachliche Adresse beginnt bei
`Paragraph` oder `Artikel` und folgt über `paragraph`, `letter` und `item`
der vorhandenen Hierarchie. Alle Nummern sind Strings. Die Fassung ist
obligatorisch. Eine fremde Element-UUID liefert `no_element`.
Standardmässig enthält `sections` die markierte Stelle und ihre Nachkommen.
Mit `full_context` kommen die übrigen Elemente des Paragraphen oder Artikels
hinzu. `in_selection` kennzeichnet die Auswahl. `valid_until_exclusive`
bezeichnet den ersten Tag ausserhalb der Gültigkeit. Bei historischen PDFs
die Gliederungsherkunft und die verfügbaren Seiten beachten.

## Eingehende Verweise und Fundstellen

`find_decisions_by_provision` sucht nach zugeordneten Verweiszielen. Eine BGS-Nummer
allein findet auch Verweise ohne bestimmte Fassung. `version` schränkt auf eine
LexWork-Fassung ein. `kind` (Paragraph oder Artikel) und `number` zusammen
angeben, optional mit `paragraph` für den Absatz. Alternativ die beiden UUIDs
einer Fassung und eines Elements übergeben. Beide Varianten berücksichtigen
Untergliederungen. Eine Zuordnung nur zum Erlass genügt für eine Normsuche nicht.

`find_decisions_by_decision` akzeptiert genau eine der folgenden Angaben.

| Suche | Parameter |
|---|---|
| Verknüpfter anderer RRB | `rrb` als Geschäftsnummer |
| Gerichtsentscheid | `court` und `decision_number` als Text wie im Import |
| Publizierter Entscheid | `collection` = `BGE` mit `volume` und `page_number` als Ganzzahlen und `division` als Text oder `SOG`/`BVGE` mit `year` als Ganzzahl und `number` als Text |

RRB erfordern weiterhin ein aufgelöstes Verweisziel. Bei Gerichtsentscheiden
und publizierten Entscheiden genügt das strukturierte Zitat. Die Quelle ist
der zitierende RRB. Es wird kein Originalurteil oder Verweisziel erzeugt.
Für die BGE-Abteilung werden `la` und `lb` wie `Ia` und `Ib` gesucht.
Der Originalwortlaut bleibt unverändert.

Optional filtert `consideration` exakt nach der erkannten Erwägungsnummer
ohne Präfix. `3.1` schliesst `3.1.2` aus. Ein `f.` oder `ff.` erweitert
den Vergleich nicht. Eine Erwägung muss über `Entscheidbezug` genau dieser
Nennung zugeordnet sein. `considerations` enthält die passenden Erwägungen
mit eigenen Fundstellen. Ohne Filter erscheinen alle erkannten Erwägungen
oder eine leere Liste. `total_matches` zählt Urteilsnennungen über alle
Seiten. Mehrere Erwägungen einer Nennung erhöhen diese Zahl nicht.

```json
{"name":"find_decisions_by_provision","arguments":{"bgs":"711.1","kind":"Paragraph","number":"23","paragraph":"4"}}
{"name":"find_decisions_by_provision","arguments":{"version_id":"b3dcc2ff-8479-384b-afb3-68fdda5d014a","element_id":"abfcd436-11cb-341f-8515-2ece58021f8c"}}
{"name":"find_decisions_by_decision","arguments":{"rrb":"2024/460"}}
{"name":"find_decisions_by_decision","arguments":{"court":"Bundesgericht","decision_number":"1C_180/2022","consideration":"3.1.2"}}
{"name":"find_decisions_by_decision","arguments":{"collection":"BGE","volume":106,"division":"Ia","page_number":70}}
{"name":"find_decisions_by_decision","arguments":{"collection":"SOG","year":1996,"number":"29"}}
{"name":"find_decisions_by_decision","arguments":{"collection":"BVGE","year":2012,"number":"13","consideration":"3.2.4"}}
{"name":"get_evidence","arguments":{"evidence_id":"3af09230-7afe-3289-979d-528497a512d9","context":120}}
```

Beide Suchen zählen in `total` unterschiedliche RRB. Jede Seite (`page` ab 1)
enthält bis zu zehn Entscheide, neueste zuerst. In `matches` steht jede Verknüpfung
in Lesereihenfolge. Bei Bereichen können mehrere `target_id` zur gleichen
`reference_id` gehören. Dieselben IDs stehen in `get_decision_references`.
Mit `element_id` und `rrb` die zitierende Stelle über `read_decision` lesen.
Für `read_provision` die `target_element_id` als `element_id` mit `version_id`
übergeben, sofern beide vorhanden sind.

`get_evidence` liefert den gespeicherten Wortlaut und auf jeder Seite bis zu
120 Unicode-Codepoints Kontext im selben Textabschnitt. `context: 0` unterdrückt
den Kontext. Die Offsets zählen ab null, das Ende ist exklusiv. `verified`
prüft die Zeichenfolge im extrahierten Originaltext. Die fachliche Richtigkeit
der Zuordnung und die PDF-Extraktion sind separat zu prüfen. Unbekannte
Fundstellen ergeben `not_found`, Suchen ohne Treffer eine leere Liste.

## BGS-Recherche

Für die Fassungsfilterung nach dem Upgrade einmal mit der aktualisierten
GRETL-Taskbibliothek `reindex` ausführen. Ein älterer Index speichert
`versionId` nur zur Anzeige. Die Suche mit `version_id` meldet dann einen
Fehler. Nach dem Wechsel der Indexgeneration den Server neu starten.

| Werkzeug | Eingabe | Rückgabe |
|---|---|---|
| `find_law` | `query` | `results` mit einem Eintrag pro Erlass, `matched_by` und `matched_value` |
| `get_version` | `bgs`, optional genau eines von `as_of`, `version` oder `list_all: true` | Eine Fassung oder `versions` absteigend nach Beginn |
| `get_bgs_outline` | `version_id`, optional `element_id` | `elements` in Dokumentreihenfolge bis zur Norm, auf Wunsch Teilbaum inklusive Wurzel |
| `search_bgs` | `query`, optional `as_of` oder `version_id`, optional `limit` von 1 bis 10 | Ein Auszug je gefundenem Gliederungselement, standardmässig höchstens zehn |

Die Erlasssuche vergleicht Nummern, vollständige Titel und Kurzbezeichnungen
aller Fassungen sowie deren durch Kommas getrennte Kürzel. Bei gleicher
Erlassidentität haben amtliche Namen Vorrang vor Registerkürzeln.
Registertreffer sind Suchkandidaten unabhängig von der für die automatische
Verknüpfung erforderlichen Beleglage. Bei Mehrdeutigkeit alle Kandidaten
prüfen. Der SQL-Linker bleibt unverändert.

```json
{"name":"find_law","arguments":{"query":"PAG"}}
{"name":"get_version","arguments":{"bgs":"711.18","as_of":"2021-03-16"}}
{"name":"get_version","arguments":{"bgs":"711.18","list_all":true}}
{"name":"get_bgs_outline","arguments":{"version_id":"dc9a1f68-e580-3f3a-9c84-b3e44a7a7416"}}
{"name":"search_bgs","arguments":{"query":"Fälligkeit","version_id":"dc9a1f68-e580-3f3a-9c84-b3e44a7a7416"}}
{"name":"search_bgs","arguments":{"query":"Unterschreitung Waldabstand","as_of":"2018-03-27"}}
```

Ohne Auswahl gilt für Fassung und Volltextsuche das Datenbankdatum.
`as_of` ist ein ISO-Datum. Die explizite Versionskennung, etwa
`LexWork:4722`, oder eine einzelne `version_id` erlauben auch die Suche
in historischen und künftigen Fassungen. Eine eindeutige Fassung ist
Voraussetzung für die Gliederung. Fehlende Version, fehlende Struktur
und unbekannte Wurzel ergeben `no_version`, `no_structure` und `no_element`.

Bei einer Suche innerhalb einer Fassung greift der Lucene-Filter vor der
Rangbildung. `paragraph` bezeichnet den gefundenen Absatz. `element_id`
führt zur gesamten Norm. Für eine fachliche Aussage die Originalstelle
über `read_provision` mit `version_id` und `element_id` nachlesen.
PDF-Fassungen ohne Normgliederung enthalten Textfenster. Beim Direktabruf
ihrer UUID gibt `read_provision` nur die Texte dieses Elements mit
`text_only: true` zurück. Die fachliche Normadresse bleibt in solchen
Fassungen nicht verfügbar.

## Vergleichbare Entscheide und Erwägungen

```json
{"name":"related_decisions","arguments":{"rrb":"2024/460","limit":3}}
{"name":"related_sections","arguments":{"rrb":"2024/460","number":"3.2.2.3","limit":3}}
{"name":"related_sections","arguments":{"rrb":"2024/460","element_id":"976a4fa0-2836-34dc-b243-188210f63d98","include_evidence":true}}
```

`related_decisions` zählt jede gemeinsame BGS-Bestimmung und jeden gemeinsam
zitierten RRB einmal. `idf_score` summiert die Gewichte. Selten zitierte
Ziele erhalten mehr Gewicht. `related_sections` vergleicht die Normen
einer Erwägung oder eines darin enthaltenen Buchstabens. Die gewichtete
Kosinusähnlichkeit `similarity` berücksichtigt auch die Normen, die nur
eine der beiden Stellen zitiert. Ein Buchstabe bildet eine eigene Einheit.
Pro anderem Entscheid erscheint nur die beste Stelle. Die Rangfolge folgt den
SQL-Werten vor der Rundung auf vier Nachkommastellen. Bei gleichem Wert
folgen neuere Entscheide zuerst.

Beide Abfragen vergleichen über Fassungen hinweg auf Ebene Paragraph
oder Artikel. `limit` liegt zwischen 1 und 10 (Standard 10). `shared_count`
zählt alle gemeinsamen Ziele. `shared` zeigt höchstens die fünf mit dem
höchsten Gewicht. Bei `include_evidence: true` enthält jedes Ziel je eine
Beispiel-Fundstelle im Ausgangsentscheid (`source_evidence`) und im Treffer
(`related_evidence`). Beide IDs können direkt als `evidence_id` an
`get_evidence` übergeben werden.

Für `related_sections` genau eine `number` oder `element_id` angeben.
Bei `ambiguous_element` mit `get_decision_outline` die UUID ermitteln.
Unbekannte RRB und fremde Elemente liefern `not_found`. Bekannte Elemente
ohne vergleichbare Normen ergeben `ok` mit leerer Trefferliste.
Seitenangaben und Rolle beziehen sich auf das gefundene Element.
Mit `read_decision` die Stelle über `element_id` nachlesen, für den Kontext
eines Buchstabens den direkten Elternknoten mit `parent_id` als
`element_id` und `include_children: true` abrufen. Liegt dazwischen ein
Abschnitt, identifizieren `section_id` und `section` zusätzlich die
übergeordnete Erwägung. `parent_role` gehört ausschliesslich zum Elternknoten. Gemeinsame Normen
allein belegen keine übereinstimmende rechtliche Beurteilung.

## Integrationstest

Der [Pilot-Test](../tests/mcp/search_rrb.py) startet den Server selbst.
Nach dem Build mit den obigen Umgebungsvariablen im Projektstamm
`python3 tests/mcp/search_rrb.py` ausführen. Er setzt den Pilotbestand
mit 150 RRB, BGS und aufgebauten Links voraus. Er prüft die sieben Sachfragen über das MCP-Protokoll,
die Navigation und den Direktabruf für 209 RRB- und 70 BGS-Treffer sowie Fehlerfälle.

[Aufbau des Pilotbestands](../tests/README.md)

## Publikation und Originalentscheid

Die Entscheidangaben enthalten bei GER 4/2014 unter `original_decision`
die `decision_id` von RRB 2014/345, `rrb` und die Zuordnungsregel `method`.
Beim Original enthält `publications` je Publikation die `decision_id`,
`collection`, `publication_year` und `publication_number`. Die Gegenrichtung
wird jeweils nur eine Ebene tief ausgegeben. Ohne Zuordnung entfällt das
jeweilige Feld. Für den Abruf des anderen Dokuments dessen `decision_id`
verwenden. Das Fachschema muss [Links.Publikationsbezug](../docs/ger.md)
enthalten.
