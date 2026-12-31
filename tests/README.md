# SO-LEX prüfen

Alle Befehle im Repository-Stamm ausführen. Die Tests benötigen kein LLM.

| Prüfung | Voraussetzungen | Aufruf |
|---|---|---|
| Unit-Tests | JDK 25, beim ersten Build Internet | `./gradlew test` |
| [Modell und Austausch](model/README.md) | GRETL, Docker, Bash und OpenSSL | `./gradlew installGretl && ./tests/model/verify.sh` |
| [Lokaler Durchlauf](../docs/local.md) | RRB 2024/460, PBG, Links, Index und Python 3 | `python3 tests/mcp/local.py` |
| Pilotliste und Direktabruf | 150 RRB, PBG, Links und Index | `python3 tests/mcp/local.py --pilot` |
| Fachliche Regression | 150 RRB und vollständige BGS | Siehe unten |

## Pilotbestand aufbauen

[rrb.txt](rrb.txt) enthält die 150 Geschäftsnummern des Piloten von 2009
bis 2026, eine pro Zeile. Die Liste fixiert die Auswahl. Die amtlichen
Dateien können sich ändern. Für einen bytegleichen Wiederanlauf die
Originale und die zugehörigen JSON-Eingaben separat aufbewahren.
Eine fehlende Nummer untersuchen und keinesfalls durch einen anderen RRB ersetzen.

Für eine eigene leere Datenbank die Schritte 1 bis 3 der
[lokalen Installation](../docs/local.md) ausführen. Anstelle von Schritt 4
folgenden Aufruf verwenden. Er lädt die 150 RRB und alle Fassungen des PBG.
Für den vollständigen Pilotbestand vor dem Start `--param bgsNumbers=711.1`
weglassen. Dann wird die gesamte BGS beschafft.

```sh
export SOLEX_INDEX_DIR="$SOLEX_HOME/index"
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target load --param dbSchema=solex --param archive="$SOLEX_HOME/archive" \
    --param runDir="$SOLEX_HOME/pilot-001" \
    --param rrbNumbers="$(paste -sd, tests/rrb.txt)" --param bgsNumbers=711.1
build/gretl/bin/gretl run gretl/job.groovy --config "$SOLEX_HOME/runtime.json" \
    --target reindex --param dbSchema=solex --param indexDir="$SOLEX_INDEX_DIR"
export SOLEX_SCHEMA=solex SOLEX_USER=solex
export SOLEX_JDBC_URL="jdbc:postgresql://127.0.0.1:${SOLEX_PORT:-5432}/solex"
python3 tests/mcp/local.py --pilot
docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -v schema=solex -U solex -d solex < tests/linker/check.sql
```

Bei einem erneuten Lauf ein neues Laufverzeichnis wählen. Der Import entfernt
keine zusätzlichen RRB aus bestehenden Datenbanken. Die Prüfung über
`decision_metadata` vergleicht alle 15 Ergebnisseiten mit der Geschäftsnummernliste.

## Weitere Prüfungen mit vollständiger BGS

Die folgenden Prüfungen enthalten konkrete Erwartungen an den Pilotbestand.
Bei geänderten amtlichen Quellen zuerst die Abweichungen prüfen.

```sh
docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -v schema=solex -U solex -d solex < tests/linker/pilot.sql
python3 tests/search/check.py docker compose exec -T db psql -U solex -d solex -v schema=solex
python3 tests/search/rrb.py docker compose exec -T db psql -U solex -d solex -v schema=solex
./gradlew :search:installDist
java -cp 'search/build/install/search/lib/*' tests/search/FullTextPilot.java "$SOLEX_INDEX_DIR"
python3 tests/mcp/search_rrb.py
```

Der [Rückzugstest](mcp/withdrawal.py) prüft vor und nach einem gezielten
Rückzug den Zustand über MCP. Nur auf einer separaten Testdatenbank nach
der [Betriebsanleitung](../docs/operations.md) ausführen.

Die [GER-Prüfung](../docs/ger.md#prüfung) setzt den erweiterten Bestand mit 229 Entscheidpublikationen voraus.
