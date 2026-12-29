# Modell und Dataset-Austausch

Alle Befehle im Repository-Stamm ausführen.

Voraussetzungen sind JDK 25, Bash, OpenSSL und Docker für
`linux/arm64` oder `linux/amd64`. Der Test verwendet standardmässig
`build/gretl`. Optional wählt `GRETL_HOME` eine vorhandene Installation.

```sh
./gradlew clean test installGretl
./tests/model/verify.sh
```

[verify.sh](verify.sh) kompiliert das Modell, führt die
[Modellprüfungen](ModelChecks.java) aus und startet den
[GRETL-Job](job.groovy) mit einer temporären Datenbank
(`sogis/postgis:16-3.4`, zufälliger Port auf 127.0.0.1). Der Container
wird nach dem Lauf entfernt. Unter `build/m1.*/` bleiben `model.log`,
`job.log`, die GRETL-Berichte und der Gesamttransfer `all.xtf` verfügbar.
Die [Beispiele](testdata/) verwenden fiktive Texte, Nummern, Adressen,
UUIDs und Prüfsummen. Es werden keine Originaldokumente abgerufen.

### Mit eigener Prüfdatenbank

Eine separate PostgreSQL-Datenbank mit PostGIS und der Erweiterung
`uuid-ossp` im Schema `public` bereitstellen. Die [Beispielkonfiguration](runtime.example.json)
als `build/runtime.json` kopieren und die Verbindung im Alias `m1` anpassen.
Das Passwort über die Umgebungsvariable `M1_PASS` übergeben.

```sh
build/gretl/bin/gretl run tests/model/job.groovy --config build/runtime.json \
  --param dbSchema=m1_beispiel --param transfer="$PWD/build/gesamt.xtf"
```

Beide Schemas (`m1_beispiel` und `m1_beispiel_copy`) müssen neu sein.
Der Job bricht bei vorhandenen Schemas ab und löscht sie auch nach einem Fehler
nicht. Jede GRETL-Operation hat ihre eigene Transaktion. Für einen neuen Lauf
ein frisches Schemapaar und einen freien Ausgabepfad wählen.
