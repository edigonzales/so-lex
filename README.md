# SO-LEX

SO-LEX verbindet Solothurner Regierungsratsbeschlüsse (RRB) mit den zitierten
Bestimmungen der Bereinigten Gesetzessammlung (BGS). Der erste technische
Schritt M1 prüft das [INTERLIS-Modell](model/SO_AGI_Legal_20261222.ili)
und den vollständigen Austausch eines Erlasses mit synthetischen Daten.

## M1 ausführen

Voraussetzungen sind JDK 25, Bash, OpenSSL, Docker mit Unterstützung für
`linux/amd64` und eine installierte GRETL-CLI. Für die Prüfung wurde
[gretl-runtime](https://github.com/edigonzales/gretl-runtime) mit Revision
`aeba63d8418fb867149f879baa6a5d8fb07b2eca` und dem Gradle-Ziel
`:gretl-cli:installDist` gebaut. Die Installation enthält ili2c 5.6.8,
ili2pg 5.5.1, ilivalidator 1.15.0 und iox-ili 1.24.4.

```sh
export GRETL_HOME=/pfad/zu/gretl-runtime/gretl-cli/build/install/gretl-runtime
./gradlew clean test
./gretl/verify.sh
```

Gradle prüft den Projektaufbau. Die fünf Teilprojekte `rrb-import`,
`bgs-import`, `search`, `mcp` und `gretl-tasks` sind für die nächsten
Schritte vorbereitet und enthalten noch keinen Java-Code.

[verify.sh](gretl/verify.sh) kompiliert das Modell, führt die
[Modellprüfungen](gretl/ModelChecks.java) aus und startet den
[GRETL-Job](gretl/job.groovy) mit einer temporären Datenbank
(`postgis/postgis:18-3.6`, zufälliger Port auf 127.0.0.1). Der Container
wird nach dem Lauf entfernt. Unter `build/m1.*/` bleiben `model.log`,
`job.log`, die GRETL-Berichte und der Gesamttransfer `all.xtf` verfügbar.
Die [Beispiele](gretl/testdata/) verwenden fiktive Texte, Nummern, Adressen,
UUIDs und Prüfsummen. Es werden keine Originaldokumente abgerufen.

### Mit eigener Prüfdatenbank

Eine separate PostgreSQL-Datenbank mit PostGIS und der Erweiterung
`uuid-ossp` im Schema `public` bereitstellen. Die [Beispielkonfiguration](gretl/runtime.example.json)
als `build/runtime.json` kopieren und die Verbindung im Alias `m1` anpassen.
Das Passwort über die Umgebungsvariable `M1_PASS` übergeben.

```sh
"$GRETL_HOME/bin/gretl" run gretl/job.groovy --config build/runtime.json \
  --param dbSchema=m1_beispiel --param transfer="$PWD/build/gesamt.xtf"
```

Beide Schemas (`m1_beispiel` und `m1_beispiel_copy`) müssen neu sein.
Der Job bricht bei vorhandenen Schemas ab und löscht sie auch nach einem Fehler
nicht. Jede GRETL-Operation hat ihre eigene Transaktion. Für einen neuen Lauf
ein frisches Schemapaar und einen freien Ausgabepfad wählen.

## Was der Austausch nachweist

Ein BGS-Dataset enthält beide Fassungen. Jeder RRB bildet ein eigenes Dataset.
Das Register enthält die Erlassregel für TGX und das Departementskürzel BJD.
GRETL legt mit `Ili2pgImport` einmalig das Dataset `links` mit einem leeren
Basket an. Die vier übrigen Datasets lädt `Ili2pgReplace`. Die Zitate gehören
zum jeweiligen RRB. Der [SQL-Testlinker](gretl/sql/link/resolve.sql) bestimmt
für § 18 TGX die am Entscheiddatum gültige Fassung mit exklusiver Obergrenze.

| Synthetischer RRB | Stichtag | Fassung | Vorher | Nach Korrektur und Wiederholung |
| --- | --- | --- | --- | --- |
| 2024/9001 | 30.09.2024 | LexWork:1 | drei Tage | zehn Tage |
| 2024/9002 | 01.10.2024 | LexWork:2 | neun Tage | neun Tage |

Vor jedem Ersetzen leert der Job die berechneten Beziehungen. Der Links-Basket
bleibt erhalten. Die korrigierte Lieferung enthält den ganzen Erlass mit
neuer UUID für die geänderte Quelle, das Element und den Text. Die Fassungs-UUIDs
bleiben stabil. Die [Prüfungen](gretl/sql/checks/) vergleichen die RRB und das
Register einschliesslich interner Schlüssel, prüfen den Wortlaut anhand der
Zeichenpositionen und vertauschen zur Gegenprobe beide Zielpaare in einer
Untertransaktion. Eine unerkannte Vertauschung stoppt den Job.

Nach der Wiederholung validiert GRETL die Datenbank und den vollständigen
XTF-Export und liest ihn in das zweite Schema ein. Der Vergleich ersetzt
technische Fremdschlüssel durch UUIDs, berücksichtigt die Basket-Zuordnung und
zählt auch mehrfach vorhandene Beziehungen mit `EXCEPT ALL`. Erwartet werden
13 Baskets, 42 Objekte mit UUID und sechs Belegbeziehungen ohne eigene UUID.
Der Gesamttransfer erhält die Baskets. Die fünf ursprünglichen Dataset-Namen
werden beim gemeinsamen Wiederimport nicht wiederhergestellt.

## Eindeutigkeit und Grenzen

Bei [`--createUnique`](https://github.com/claeis/ili2db/blob/master/docs/ili2db.rst)
erzeugt ili2pg 5.5.1 nur die abbildbaren Bedingungen. Bei den folgenden vier
Regeln enthält der Schlüssel eine Rolle der Klasse. Der
[Schema-Konverter](https://github.com/claeis/ili2db/blob/2ee4413c5be30411a59b684e351729d2e5d8dffd/src/ch/ehi/ili2db/fromili/FromIliRecordConverter.java#L673-L725)
behandelt `PathElAssocRole`, die vier Rollen liegen als
`PathElAbstractClassRole` vor. Auch der
[Referenzvergleich](https://github.com/claeis/iox-ili/blob/8e966a086a72e7e2990a312b1229ee5878fd5994/src/main/java/ch/interlis/iox_j/validator/AttributeArray.java#L100-L109)
in iox-ili 1.24.4 übersieht die vier Duplikate im Testbestand.

| Klasse | Eindeutiger Schlüssel |
| --- | --- |
| Gliederungselement | Quelle, Pfad |
| Fundstelle | Textquelle, Beginn, EndeExklusiv |
| Seitenhinweis | Quelle, Seite, Art |
| Normteil | Normverweis, Position |

Die Regeln stehen im INTERLIS-Modell. [role-keys.sql](gretl/sql/role-keys.sql)
ergänzt sie in beiden Schemas vor dem Import. Die vier Diagnosefälle in
`model.log` dokumentieren das Verhalten des Validators getrennt von den
22 gültigen und 42 ungültigen Modellfällen. [duplicates.sql](gretl/sql/checks/duplicates.sql)
verlangt bei jedem Duplikat den Fehler der zugehörigen SQL-Bedingung.
Zwei verschiedene Hinweisarten auf derselben Seite sind zulässig.
Bei einem Versionswechsel die Diagnose und die vom Schemaimport erzeugten
Schlüssel erneut prüfen. Der spätere Schema-Job muss dieselben Garantien bieten.

Das Modell verlangt unter anderem genau einen Haupttext je Fassung,
zusammengehörige Seitenangaben sowie passende Attribute je Verweisart.
Die künftigen Importer müssen Originaldateien, Prüfsummen, Identitäten,
vollständige Fassungsfolgen, Text- und Seitenpositionen, Hierarchien und
die gemeinsame Reihenfolge von Text und Gliederung prüfen. Der Testlinker
deckt nur den eindeutigen Beispielsfall ab. Mehrdeutigkeiten, weitere
Zitierarten und die fachliche Auswahl von Belegen folgen beim Ausbau des
SQL-Linkers. Die [zusätzlichen Belege](gretl/sql/checks/evidence.sql)
dienen hier der Prüfung beider n:m-Assoziationen.

## Fremdkomponenten

- Gradle Wrapper 9.9.4 unter [Apache 2.0](LICENSES/Gradle-Wrapper-Apache-2.0.txt).
- [ObjectPool_V1_0.ili](model/ObjectPool_V1_0.ili) stammt unverändert aus
  [iox-ili](https://github.com/edigonzales/iox-ili/blob/54c7109f7dd05d6be8331c081cc94aa12e79d2e8/src/test/data/validator/ObjectPool_V1_0.ili)
  unter [MIT](LICENSES/iox-ili-MIT.txt). Die Funktion `filter` zählt zusammen
  mit `INTERLIS.objectCount` die Haupttexte.
