# SO-LEX

SO-LEX verbindet Solothurner Regierungsratsbeschlüsse (RRB) und öffentliche
GER-Publikationen des BJD mit den zitierten
Bestimmungen der Bereinigten Gesetzessammlung (BGS). Die Recherche funktioniert
lokal über SQL, Lucene und einen MCP-Server. Sie benötigt weder ein Sprachmodell
noch eine Weboberfläche.

## Schnellstart

Mit JDK 25, Docker Compose und Python 3 der [lokalen Anleitung](docs/local.md)
folgen. Der erste Durchlauf lädt RRB 2024/460 und das Planungs- und Baugesetz
(BGS 711.1) mit allen Fassungen. Der MCP-Test folgt einer Fundstelle bis
zur Bestimmung in der am Entscheiddatum gültigen Fassung.

```sh
./gradlew test installGretl :mcp:installDist
```

## Datenfluss

1. GRETL vergleicht amtliche Quellen mit dem PostgreSQL-Inventar und archiviert die Originale.
2. Die Java-Importer erzeugen pro RRB, GER-Publikation und vollständigem Erlass ein XTF.
3. GRETL validiert die Dateien und ersetzt die betroffenen Datasets mit ili2pg.
4. Der SQL-Linker berechnet die Verweise. GRETL baut mit `reindex` die Lucene-Indizes auf.
5. Der MCP-Server liest Fachdaten aus PostgreSQL und öffnet die Indizes für die Volltextsuche.

## Dokumentation

- [INTERLIS-Modell und Dataset-Austausch](docs/model.md)
- [79 öffentliche GER importieren und prüfen](docs/ger.md)
- [Importer](docs/import.md) und [JSON- und CSV-Beispiele](docs/examples/README.md)
- [Betrieb, Nachführung und Wiederanlauf](docs/operations.md)
- [Kürzelregister und SQL-Linker](docs/linker.md)
- [SQL-Abfragen und Lucene](search/README.md)
- [MCP-Werkzeuge](mcp/README.md)
- [Tests und Pilotbestand mit 150 RRB](tests/README.md)

## Fremdkomponenten

- Gradle Wrapper 9.9.4 unter [Apache 2.0](LICENSES/Gradle-Wrapper-Apache-2.0.txt).
- [ObjectPool_V1_0.ili](model/ObjectPool_V1_0.ili) stammt unverändert aus
  [iox-ili](https://github.com/edigonzales/iox-ili/blob/54c7109f7dd05d6be8331c081cc94aa12e79d2e8/src/test/data/validator/ObjectPool_V1_0.ili)
  unter [MIT](LICENSES/iox-ili-MIT.txt). Die Funktion `filter` zählt zusammen
  mit `INTERLIS.objectCount` die Haupttexte.
