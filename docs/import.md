# Import und Quelldokumente

[JSON-Eingaben und CSV-Inventare](examples/README.md) · [GRETL-Betrieb](operations.md)

## RRB einlesen und als XTF ausgeben

Das Modul [rrb-import](../rrb-import/src/main/java/ch/so/agi/solex/rrb/) verarbeitet
lokale JSON-Dateien und Originale unter `<Archiv>/<erste zwei SHA-256-Zeichen>/<SHA-256>.bin`.
Die Eingabeprüfung gleicht die amtliche Detailseite mit dem Auftrag ab und prüft
alle Dateiprüfsummen vor der ersten Extraktion. Nur der Haupttext wird extrahiert.

```java
var importer = new RrbImporter(archiveDirectory);
importer.writeXtf(inputDirectory, modelDirectory, outputDirectory);
```

`checkInputs(inputDirectory)` prüft die Eingaben auch separat. Für eine einzelne
PDF-Datei liefert `RrbText.extract(pdfPath)` die Gliederung direkt. Abschnitts-
und Seitenpositionen beginnen bei 1. Die Quellenbereiche verwenden nullbasierte
Zeichenpositionen mit exklusivem Ende. Die Textpositionen zählen Unicode-Codepoints.
Die Gliederung ist regelbasiert. Bei engem Zeilenabstand kann ein Titel als Teil
eines nummerierten Absatzes erscheinen. Der Wortlaut bleibt im Abschnitt erhalten.
Ein Bild ohne auslesbaren Text liefert keine Textabschnitte.

`writeXtf` kompiliert die lokalen INTERLIS-Dateien aus [model](../model/) einmal
pro nicht leerem Lauf. Das Ausgabeverzeichnis muss neu oder leer sein. Nach der
Extraktion aller RRB erhält es je Dataset eine gleichnamige XTF-Datei mit den
Basket Core, Decisions, Structure und Citations. Bei Fehlern das ganze Ergebnis verwerfen.
Mehrseitige Textabschnitte erhalten einen `Seitenbereich` pro belegter Seite.
Bei einseitigen Abschnitten reichen die Seitenangaben am Abschnitt. Ein
eingefügter Seitenumbruch allein belegt keine Seite. Die Seitenhinweise
beziehen sich auf das Haupt-PDF. `KeinText` bedeutet ausschliesslich Leerraum
oder keinen Text, `WenigText` weniger als 30 Buchstaben bei vorhandenem Text.
Auch eine einzelne gedruckte Seitenzahl gilt als Text. U+FFFD ergibt einmal
pro Seite den zusätzlichen Hinweis `Ersatzzeichen`.

`SourceText.reading()` erzeugt bei Bedarf Lesetext mit Rückführung auf die
Originalpositionen. Die Heuristik erkennt alleinstehende, zur physischen
Seite passende Seitenzahlen unmittelbar nach einem Seitenwechsel. Sie erhält
unter anderem Ergänzungsstriche vor «und» und Bindestriche vor Grossbuchstaben.
`RrbMapping.getOrCreateFundstelle` verwendet den Originalausschnitt samt
Seiten und teilt identische Belege. Freie Suchtreffer werden nicht vorsorglich als Fundstellen gespeichert.

[Citations.java](../rrb-import/src/main/java/ch/so/agi/solex/rrb/Citations.java)
erkennt Normen, Erlasse, Entscheide, Publikationsangaben und Gliederungsstellen
regelbasiert im Lesetext jedes einzelnen Abschnitts. Der Importer führt die
Treffer auf den ursprünglichen Text zurück. Sammelzitate können mehrere
Verweise mit gemeinsamer Fundstelle ergeben. Untergliederungen einer Norm
stehen in geordneten Normteilen. Für Kürzeldefinitionen wird ein zusätzlicher
Beleg gespeichert. Die Beziehungen zu direkt genannten Erlassen und
Entscheiden gelten innerhalb des Abschnitts. Nicht eindeutige Dokumentbezüge
bleiben offen. Der Importer benötigt weder Register noch Zieldatenbank.
Die Auflösung gegen den Bestand ist Aufgabe des SQL-Linkers.

Die UUIDs sind reproduzierbar. Die Geschäftsnummer identifiziert den Beschluss,
die zusätzliche Prüfsumme des Haupt-PDFs seine Fassung. Gliederungselemente
verwenden Eltern-UUID, Extraktionstyp, Nummer (ersatzweise Titelprüfsumme)
und Vorkommen unter gleich bezeichneten Geschwistern. Dadurch kann sich der
Pfad bei eingefügten Geschwistern ändern, ohne dass sich die UUID ändert.
Bei identischen Geschwistern zählt die Reihenfolge. Die UUID des Textabschnitts
berücksichtigt zusätzlich Textposition, SHA-256 des unveränderten Texts und
die Zeichenbereiche pro physischer Seite. Fundstellen verwenden Abschnitts-UUID
und Originalpositionen. Verweise verwenden Fundstellen-UUID und Reihenfolge
innerhalb des Sammelzitats, Normteile die Verweis-UUID und ihre Position.

Die Modultests laufen mit `./gradlew :rrb-import:test`.

## BGS einlesen und als XTF ausgeben

Das Modul [bgs-import](../bgs-import/src/main/java/ch/so/agi/solex/bgs/) liest
pro Erlass eine JSON-Datei mit allen Fassungen. Die Archivstruktur ist dieselbe
wie beim RRB-Importer. Die Auswahl der Erlasse und die Beschaffung der
Originale sind Aufgaben des vorgelagerten Fetch-Tasks. Der Importer arbeitet
offline und benötigt keine Datenbank.

```sh
./gradlew :bgs-import:installDist
cli=bgs-import/build/install/bgs-import/bin/bgs-import
"$cli" check /pfad/eingaben /pfad/archiv
"$cli" import /pfad/eingaben /pfad/archiv model /pfad/ausgabe
```

Die Java-Schnittstelle ist auch für GRETL verfügbar.

```java
var importer = new BgsImporter(archiveDirectory);
importer.writeXtf(inputDirectory, modelDirectory, outputDirectory);
```

`checkInputs(inputDirectory)` und der CLI-Befehl `check` führen die gemeinsame
Vorprüfung aus. `import` schliesst sie ein. Jede Datei muss zum fachlichen
Schlüssel passen, beispielsweise `bgs-711.1.json`. Die Vorprüfung sammelt
Fehler über alle Eingabedateien, prüft SHA-256, Dokumentrollen anhand der
LexWork-Verknüpfungen und die Vollständigkeit der Versionslisten. Die
[Beispieldaten](../docs/examples/) zeigen den Vertrag mit synthetischen Prüfsummen.
Für den Import braucht es die tatsächlichen Originaldateien.

Alle Fassungen werden neu verarbeitet. Das Ergebnis ist ein vollständiges
XTF je Erlass mit den Körben Core, Legislation und Structure. Die Ausgabe
muss neu oder leer sein. Erst nach erfolgreicher Verarbeitung der ganzen
Auswahl wird das Ausgabeverzeichnis veröffentlicht. Vor dem Laden sind
alle XTF mit ilivalidator zu prüfen. Der Dataset-Name für Ili2pgReplace
entspricht dem Dateinamen ohne `.xtf`.

### Quellen und Struktur

- Bei strukturierten Fassungen ist die LexWork-Antwort der Haupttext mit
  `Gliederungsherkunft = Amtlich`. Das verknüpfte PDF ist die Druckausgabe.
  Der Importer übernimmt Gliederung, Texte, Tabellen, Fussnoten und
  Anhangstellen. Eine aufgehobene Anhangstelle bleibt ohne Dateiverweis.
- Bei reinen PDF-Fassungen enthält die LexWork-Antwort die Metadaten. PDFBox
  liest das Haupt-PDF seitenweise. Die Kennzeichnung `Rekonstruiert` gilt
  auch für RRB-Haupttexte. Nummerierung, Einzug, Schrift und Schriftgrösse
  liefern Anhaltspunkte für die Hierarchie. Erkennt der Importer im ersten
  Durchgang keine Norm, sucht er nach gleich gesetzten Folgen ab § 1 und § 2
  beziehungsweise Art. 1 und Art. 2 (auch ausgeschrieben). Er berücksichtigt
  dabei unterschiedliche Seitenränder auf geraden und ungeraden Seiten.
  Fehlt eine solche Folge, können Dezimalgliederungen mit Unterziffern
  zusätzliche Abschnitte liefern. Fehlende oder doppelte Nummern
  sind möglich. Die Positionspfade bleiben je Quelle eindeutig.
- PDF-Text ausserhalb erkannter Bestimmungen bleibt am Dokument erhalten.
  Zeilenumbrüche und Worttrennungen bleiben im Inhalt. Der XTF-Export
  bereinigt Randabstände und ersetzt in XML unzulässige Steuerzeichen durch
  U+FFFD. Seitenbereiche zählen Unicode-Codepunkte ab null mit exklusivem Ende.
  Leere Seiten erhalten einen Hinweis ohne künstlichen Textabschnitt.
  Unter 30 Buchstaben auf einer nicht leeren Seite ergibt sich `WenigText`.
  Ein Ersatzzeichen löst einen eigenen Hinweis aus. Es gibt keine OCR.
- Die Fassung ist über Erlass und LexWork-ID identifiziert. Eine Änderung der
  Quelldatei unter derselben URL ändert über SHA-256 die UUID der Quelle und
  aller daraus abgeleiteten Strukturelemente und Belege. Eine andere
  LexWork-ID ergibt eine neue Fassung. Das Abrufdatum und der ETag sind
  keine Bestandteile der Identität.

Die Modultests laufen mit `./gradlew :bgs-import:test`.
