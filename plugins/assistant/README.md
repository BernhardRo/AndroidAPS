# AI Assistant für AAPS 4.1

Der **KI-Mahlzeitenassistent** in `dev_ai` schätzt Kohlenhydrate aus einer Beschreibung oder einem Foto. Er erklärt, worauf seine Schätzung beruht, und kann bei unklaren Portionen oder Zutaten nachfragen. Die geprüften Werte lassen sich in den AAPS-Bolusrechner übernehmen.

## Verbindung einrichten

1. Öffne **Konfiguration → Kommunikation** und aktiviere **AI Assistant**.
2. Tippe beim Plugin auf **Einstellungen** und wähle den Anbieter.
3. Hinterlege einen API-Schlüssel oder melde dich bei OpenAI mit einem berechtigten ChatGPT-Konto an.
4. Tippe auf **Modelle aktualisieren**, wähle ein Modell aus der Liste und speichere die Verbindung. Unter der Modellwahl stellst du **Reasoning** je Anbieter auf Niedrig, Mittel oder Hoch. Standard ist Mittel. Wenn das Modell die Stufe nicht unterstützt, verwendet AAPS den Modellstandard.

| Anbieter | Anmeldung in AAPS | Eingaben |
| --- | --- | --- |
| OpenAI | API-Schlüssel oder ChatGPT-Konto mit Freigabe zur Nutzung des Tarifs | Text und Bild |
| Anthropic | API-Schlüssel | Text und Bild |
| Google Gemini | API-Schlüssel | Text, Bild und Audiodatei |

**Diktieren** steht bei allen drei Anbietern zur Verfügung. Android wandelt deine Sprache in Entwurfstext um. Du kannst ihn vor dem Senden korrigieren. Erklärungen und Rückfragen orientieren sich an der eingestellten AAPS-Oberflächensprache.

<img src="docs/screenshots/connection-api-key.png" width="285" alt="AI Assistant mit Google Gemini, leerem API-Schlüsselfeld und Modellwahl"> <img src="docs/screenshots/connection-chatgpt.png" width="285" alt="OpenAI-Verbindung mit ausgewählter Kontoanmeldung vor der Anmeldung">

*Verbindungseinstellungen im englischsprachigen Android-Emulator. Die Felder enthalten keine Zugangsdaten.*

### Mit ChatGPT anmelden

Wähle **OpenAI → ChatGPT-Konto → Mit ChatGPT anmelden**. Erteile im Browser die Freigabe zur Tarifnutzung und kehre nach der Rückmeldung zu AAPS zurück. Wenn dein Konto angezeigt wird, kannst du die Modelle aktualisieren und die Verbindung speichern.

Eine erfolgreiche Anmeldung bestätigt zunächst die Identität. Ob dein Tarif für die Modellnutzung in AAPS freigegeben ist, entscheidet OpenAI. Die Kontoverbindung gibt AAPS keinen Zugriff auf deine vorhandenen ChatGPT-Unterhaltungen. [OpenAI-Anleitung zur Kontoanmeldung](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt)

## Profil, Einstellungen und Verlauf analysieren

Öffne das linke Seitenmenü und tippe auf **KI-Assistent**. Wähle 3, 7 oder 14 Tage und ergänze bei Bedarf eine Frage. Beim Senden erhält der gewählte Anbieter den Glukoseverlauf, die Behandlungen, die wirksamen Profile mit ihren Namen und Profilwechseln, den Loop-Modus, die installierte AAPS-Version und ausgewählte aktuelle Einstellungen. Gespeicherte Mahlzeitennotizen aus dem gewählten Zeitraum fließen ebenfalls ein. Andere Behandlungsnotizen und Gerätekennungen werden weggelassen.

Aktiviere bei Bedarf **Loop-Ergebnisse, Prognosen und erfasste Ereignisse einbeziehen**. AAPS ergänzt stündliche Zählwerte, ausgewählte Loop-Entscheidungen und Prognosezusammenfassungen sowie erfasste Bewegungs-, Hypo-, Sensor- und Pumpenereignisse. Den tatsächlichen Essenszeitpunkt oder weitere Beobachtungen kannst du im Chat ergänzen.

Der Bericht beschreibt Datenabdeckung, belastbare Glukose- und Insulinkennzahlen, wiederkehrende Muster und was gut funktioniert. Er priorisiert Hypoglykämien und nennt bis zu drei konkrete, begründete Verbesserungsvorschläge für Profil, Einstellungen, Nutzung oder Technik. Der Bericht weist darauf hin, dass die KI-Analyse Fehler enthalten kann. AAPS speichert den Bericht als mobiloptimierte HTML-Datei und öffnet ihn im Standardbrowser. Im Chat kann die KI Rückfragen stellen. Du kannst darauf antworten, Beobachtungen ergänzen oder dir Punkte erklären lassen. Ein überarbeiteter Bericht erscheint als eigener HTML-Link im Chat. Unter **Gespeicherte Berichte** kannst du ältere Berichte öffnen, eine HTML-Kopie speichern oder mit **Im Chat besprechen** einen Chat über einen früheren Bericht starten. Der Inhalt folgt der beim Senden eingestellten AAPS-Oberflächensprache. Zu besprochenen AAPS-Einstellungen und Parametern verlinkt der Bericht die passende AAPS-Dokumentation.

## Mahlzeitenassistent im Schnellstart

Öffne das Zahnrad in der **Schnellstartleiste**. Füge bei den verfügbaren Aktionen unter **Kommunikation** den **AI Assistant** hinzu. Das KI-Symbol in der Leiste öffnet jetzt direkt den Mahlzeitenassistenten. Der Eintrag ist verfügbar, sobald das Plugin aktiviert ist.

## KI in der Hauptsuche

Tippe auf die Hauptsuche und gib einen Suchbegriff wie bisher ein. Über das **KI-Symbol (Funkelsterne)** unter dem Suchfeld stellst du eine Frage zum AAPS-Menü, zu Einstellungen oder zur Diabetes-Dokumentation. Du kannst im Chat antworten und nachfragen oder zwischen Suchergebnissen und KI-Chat wechseln. Kamera, Galerie und Diktat stehen unter dem Suchfeld. Erkennt der Assistent eine Mahlzeit, öffnet er die Mahlzeitenanalyse mit der vorbereiteten Schätzung und dem Zugang zum Bolusrechner.

## Mahlzeit analysieren

1. Tippe auf das KI-Symbol in der **Schnellstartleiste** oder öffne **Behandlungen** und tippe dort auf das KI-Symbol neben dem **Bolusrechner**.
2. Beschreibe die Mahlzeit und, wenn bekannt, die Menge. Links kannst du ein Foto aufnehmen oder auswählen. Rechts findest du **Diktieren** und **Senden**.
3. Lies die Antwortkarte. Sie enthält eine Begründung und gegebenenfalls Angaben zur Aufnahme, zu eCarbs und zu Unsicherheiten. Wenn die KI nachfragt, antworte im Feld **Antwort oder Ergänzung**.
4. Prüfe **KH jetzt** und gegebenenfalls **eCarbs**, Start und Dauer. Alle Werte bleiben vor der Übergabe bearbeitbar.
5. Tippe auf **Bolusrechner öffnen**. Im regulären AAPS-Dialog kannst du die vorgeschlagene Notiz mit Mahlzeitennamen und kurzen Merkmalen prüfen und bearbeiten. AAPS speichert sie mit dem bestätigten Eintrag.

<img src="docs/screenshots/meal-chat-input.png" width="285" alt="Mahlzeiteneingabe bei geöffneter Tastatur mit Kamera, Bildauswahl, Audio, Diktat und Senden"> <img src="docs/screenshots/meal-chat.jpg" width="285" alt="Mahlzeitenchat mit Fotoanhang, Antwortkarte, Eingabezeile und getrenntem eCarbs-Vorschlag">

*Links die Eingabe im aktuellen Build. Rechts eine echte Mahlzeitenanalyse aus einem früheren Build, der noch Gesamt-KH anzeigte. In der aktuellen Übernahmeansicht steht „KH jetzt“.*

### KH jetzt und eCarbs

Bei einer individuellen Aufteilung zeigt **KH jetzt** die Menge für das KH-Feld im Bolusrechner. **eCarbs** stehen separat. Die KI kann für den verzögerten Anteil einen Start in Minuten und eine Dauer in Stunden vorschlagen. Diese Zeitwerte sind Schätzungen. Bei unvollständigen Vorschlägen bleiben die eCarbs-Felder leer. Über **Mahlzeitentyp verwenden** sind auch die AAPS-Vorgaben **Brot**, **Kuchen** und **Pizza** verfügbar. [AAPS-Dokumentation zu eCarbs und Mahlzeitentypen](https://wiki.aaps.app/en/dev/DailyLifeWithAaps/ExtendedCarbs.html)

## Wenn die Modellliste leer bleibt

- Prüfe den Anbieter und aktualisiere die Modelle mit dem hinterlegten Schlüssel oder dem ausgewählten ChatGPT-Konto.
- Wenn AAPS bei der Kontoanmeldung eine fehlende Tarif-Freigabe anzeigt, prüfe die Freigabe im Browser. Für OpenAI steht auch die Verbindung per API-Schlüssel zur Verfügung.
- Wenn AAPS eine OpenAI-Anfrage-ID anzeigt, kannst du sie zusammen mit der Fehlermeldung zur Fehlersuche weitergeben. API-Schlüssel und Anmeldedaten gehören dabei nicht in Screenshots oder Fehlerberichte.

## Was an den Anbieter gesendet wird

Erst beim Tippen auf **Senden** übermittelt der Assistent die Mahlzeitenbeschreibung, den aktuellen Anhang und bei einer Rückfrage den relevanten bisherigen Chatkontext an den ausgewählten Anbieter. Wenn ein Anhang noch ausgewählt ist, wird er auch bei einer Folgefrage mitgesendet. Die Antwort kann unvollständig sein. Prüfe die Schätzung anhand der Portionsgröße und der Nährwerte, bevor du sie übernimmst. Auf einem Foto ist die Portionsgröße oft schwer einzuschätzen. KI-Modelle neigen bei Mahlzeitenfotos dazu, die Kohlenhydratmenge zu überschätzen. [Studie zu KI-Schätzungen aus Mahlzeitenfotos](https://arxiv.org/html/2610.26538#S5.SS4)

[Technische Dokumentation mit Architektur- und Ablaufdiagrammen](TECHNICAL.md)
