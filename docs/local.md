# SO-LEX lokal einrichten

Der erste Durchlauf lädt RRB 2024/460 (Balsthal) und das Planungs- und
Baugesetz (BGS 711.1) mit sämtlichen Fassungen direkt von den amtlichen
Quellen. Er benötigt JDK 25, Docker mit Compose und für den abschliessenden
MCP-Test Python 3. Die Befehle aus dem Stammverzeichnis von SO-LEX in
derselben Bash- oder Zsh-Sitzung ausführen.

## 1. GRETL und SO-LEX bauen

Gradle bezieht die GRETL-API und die ZIP-Distribution anonym aus dem
[SOGEO-Repository](https://jars.sogeo.services/snapshots/). JDK 25 und
Internetzugang genügen für den ersten Build. Die gemeinsame Snapshot-Version
steht in [gradle.properties](../gradle.properties).

```sh
./gradlew installGretl :mcp:installDist
export SOLEX_HOME="$HOME/solex-local"
mkdir -p "$SOLEX_HOME"
cp gretl/runtime.example.json "$SOLEX_HOME/runtime.json"
```

`installGretl` synchronisiert die Distribution mit der SO-LEX-Erweiterung
nach `build/gretl`. Das Verzeichnis wird bei `clean` gelöscht. Dort keine
eigenen Dateien ablegen. Die folgenden Schritte halten die Konfiguration
und die Daten ausserhalb des Build-Verzeichnisses. Nach einem Update der
SO-LEX-Tasks den Gradle-Aufruf wiederholen. Für eine erneute Abfrage der
Snapshot-Artefakte `--refresh-dependencies` verwenden.

## 2. Lokale Datenbank starten

Ein eigenes lokales Passwort eingeben und für spätere Sitzungen aufbewahren.
Compose und GRETL verwenden dieselbe Umgebungsvariable. Der Container
initialisiert das Passwort beim ersten Anlegen des Datenvolumes.
Ein neuer Wert in der Shell ändert ein bestehendes Datenbankpasswort nicht.

```sh
printf 'Lokales Datenbankpasswort eingeben '
read -rs SOLEX_PASSWORD
echo
export SOLEX_PASSWORD
docker compose up -d --wait
docker compose ps
```

[Docker Compose](../docker-compose.yml) bindet den Port nur an
`127.0.0.1`. Bei belegtem Port 5432 vor dem Start z. B. `export SOLEX_PORT=55431`
setzen und denselben Port in `$SOLEX_HOME/runtime.json` eintragen.
Der lokale Benutzer `solex` administriert diese Testdatenbank. Für einen
produktiven MCP-Server ein separates Lesekonto einsetzen.

## 3. Leeres Schema und Register anlegen

```sh
build/gretl/bin/gretl run gretl/schema.groovy --config "$SOLEX_HOME/runtime.json"
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --param dbSchema=solex --target updateRegister
```

Der [Schema-Job](../gretl/schema.groovy) aktiviert PostGIS und `uuid-ossp`,
legt das Fachschema mit den lokalen INTERLIS-Modellen an und importiert
den leeren [Links-Basket](../gretl/links.xtf). Er lehnt ein vorhandenes
Schema ab. Nach einem abgebrochenen Aufbau das Protokoll und den Zustand
in PostgreSQL prüfen. Für ein weiteres leeres Schema bei **allen** Jobs
`--param dbSchema=anderer_name` verwenden und das Schema sowie den Indexpfad
auch beim MCP-Start anpassen.

Für den [Pilotbestand mit 150 RRB](../tests/README.md) ab hier die Testanleitung verwenden.

## 4. Erstimport und Indexierung

```sh
export SOLEX_INDEX_DIR="$SOLEX_HOME/index"
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target load --param dbSchema=solex --param archive="$SOLEX_HOME/archive" \
    --param runDir="$SOLEX_HOME/run-001" --param rrbNumbers=2024/460 --param bgsNumbers=711.1
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target reindex --param dbSchema=solex --param indexDir="$SOLEX_INDEX_DIR"
```

Der erste Aufruf exportiert beide Inventare, beschafft die Originale, prüft
und verarbeitet sie, validiert die XTF-Dateien, lädt die Datasets und baut
die Verknüpfungen auf. Für einen erneuten Abgleich ein neues Laufverzeichnis
wie `run-002` wählen. Bei unveränderten Eingaben ist `NO_DATA` zu erwarten.
Ein erneuter Schemaaufbau entfällt. Nach Änderungen die Indizes neu aufbauen.

## 5. MCP prüfen und starten

```sh
export SOLEX_SCHEMA=solex
export SOLEX_USER=solex
export SOLEX_JDBC_URL="jdbc:postgresql://127.0.0.1:${SOLEX_PORT:-5432}/solex"
python3 tests/mcp/local.py
```

Der Test startet den Server über stdio und beendet ihn am Schluss. Er
prüft beide Volltextsuchen, liest eine Originalstelle im RRB und folgt
einem Verweis zu einer Bestimmung des PBG in der Fassung am Entscheiddatum.
Eine erfolgreiche Ausgabe beginnt mit `OK` und nennt RRB und BGS-Nummer.

Für die weitere Nutzung startet der [MCP-Client](../mcp/README.md) das
Programm `mcp/build/install/mcp/bin/mcp` mit den fünf Variablen
`SOLEX_SCHEMA`, `SOLEX_USER`, `SOLEX_PASSWORD`, `SOLEX_JDBC_URL` und
`SOLEX_INDEX_DIR`. Beim direkten Aufruf wartet es auf JSON-RPC über stdin.

## Stoppen und wieder starten

Zuerst alle MCP-Prozesse stoppen. `docker compose down` behält das benannte
Datenvolume. Für einen Neustart die Umgebungsvariablen wieder setzen und
`docker compose up -d --wait` ausführen. Solange Datenbank und Index
unverändert sind, genügt danach der MCP-Start. Das lokale Archiv, die
Indexgenerationen und die GRETL-Laufdaten liegen unter `$SOLEX_HOME`.
