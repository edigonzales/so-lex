# Verweise auflösen

[Register austauschen und Links neu aufbauen](operations.md)

## Kürzelregister

Im [Register](../gretl/kuerzelregister.xtf) stehen die sechs Kürzel der Federführung für die
RRB-Metadatensuche (BJD, DBK, DDI, FD, STK und VWD). Bestehende Datenbanken
erhalten diese Einträge über `updateRegister`.

Die 32 Regeln betreffen 30 Erlasskürzel. Für GO, ZPO und VWW ist
eine Definition im Dokument erforderlich. Für KDV genügt eine ausdrückliche
Nennung von BGS 436.11 im selben RRB (`ErlassnummerImDokument`). Alle
passenden Fundstellen werden als Zuordnungsbelege gespeichert. Eine
abweichende Definition hat Vorrang, widersprüchliche bleiben mehrdeutig.
Bei JaG ab 01.01.2018 und SubG
ab 01.07.2022 gilt die amtliche Kurzbezeichnung, davor die Definition im
Dokument. Die Obergrenze der älteren Regel ist jeweils exklusiv.
Für die übrigen Kürzel gilt die amtliche Kurzbezeichnung.

Beim Bearbeiten die Basket-UUID und die Objekt-UUIDs bestehender Regeln
beibehalten. Neue Regeln erhalten eigene UUIDs. Ein Replace ersetzt den
gesamten Registerinhalt einschliesslich allfälliger Federführungskürzel.

## Zuordnung und Belege

Für jedes Zitat aus RRB und [GER](ger.md) entsteht eine Auflösung. Direkt zugeordnete Erlassnummern
haben Vorrang vor den Definitionen im Beschluss und dem Kürzelregister.
Eine widersprüchliche Definition sperrt den Rückgriff auf das Register.
Fehlen sowohl eine Definition als auch eine gültige Regel für das vollständige
Kürzel, prüft der Linker bei der Endung `-SO` zusätzlich die Kurzform
(z. B. `KV` für `KV-SO`). Die Beleganforderungen bleiben dabei gleich.
Massgeblich sind der explizite Stand, das ganze zitierte Kalenderjahr oder
sonst das Entscheiddatum. Eine unklare Zeitangabe erlaubt höchstens den
eindeutig belegten Erlass. Die Belege bleiben getrennt vom eigentlichen Ziel.

Die Suche nach Gliederungselementen folgt der Reihenfolge im Haupttext
und berücksichtigt auch rekonstruierte PDF-Gliederungen. Bei einer Lücke
bleibt die letzte sichere Ebene mit ihrem Auflösungsgrund erhalten.
`f.` umfasst das nächste Element, `ff.` nur den Ausgangspunkt mit offenem
Ende. Mehrdeutige Zitate erhalten kein Ziel. Bei Gerichtsentscheiden und
weiteren Sammlungen ohne lokalen Zielbestand bleibt das Zitat erhalten.

Die [SQL-Prüfung](../tests/linker/check.sql) kontrolliert den fertigen Graphen
lesend. Aufruf mit `psql -v ON_ERROR_STOP=1 -v schema=solex -f tests/linker/check.sql`
und der gewünschten Datenbankverbindung. Für den vollständigen Pilotbestand
mit 150 RRB und BGS prüft [pilot.sql](../tests/linker/pilot.sql) zusätzlich
zehn konkrete Zitate einschliesslich EG ZGB und historischer PDF-Gliederung.
Nach einem Dokumentimport das separate Ziel `reindex` ausführen.
