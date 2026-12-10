# Technische Dokumentation zum AI Assistant

Das Android-Modul `:plugins:assistant` enthält die Einstellungen, den Mahlzeitenchat, die Anbieteradapter und die ChatGPT-Anmeldung. Der Zweig `dev_ai` baut auf `dev41` auf. AAPS öffnet den Assistenten aus der Schnellstartleiste oder der Behandlungsübersicht und verwendet für die Übernahme den bestehenden Bolusrechner mit dessen Schutzabfrage und Bestätigung.

[Bedienung und Screenshots](README.md)

## KI in der Hauptsuche

Die Android-App ergänzt die Hauptsuche über einen Compose-Slot. Der KI-Aufruf verwendet die bestehende Anbieterverbindung. Vorhandene Treffer aus der offiziellen AAPS-Dokumentation dienen als Kontext zur Frage. Die strukturierte Antwort unterscheidet Mahlzeiten von allgemeinen Fragen. Nur bestätigte Mahlzeitenklassifikationen wechseln in den vorhandenen Mahlzeitenassistenten, der das Ergebnis zur Prüfung anzeigt. Kamera, Galerie und Diktat verwenden dieselben Android-Activity-Result-Verträge wie der Mahlzeitenassistent.

## Verlaufsanalyse

Der Android-NavHost registriert die Route für den Eintrag **KI-Assistent** im linken Menü. Der Analysebildschirm startet die Übertragung erst beim Senden. Das Plugin liest die wirksamen Profile samt Namen, Glukose, Behandlungen und Loop-Modi aus der lokalen Datenbank sowie eine feste Auswahl von Algorithmus-Einstellungen. Der Export enthält Zeitreihen im gewählten Zeitraum, die Zeitzone, die installierte Version aus Config.VERSION_NAME und Angaben zur Abdeckung. Der Export enthält Mahlzeitennotizen aus gültigen Kohlenhydrat- und Bolusrechner-Einträgen mit positivem KH-Anteil im gewählten Zeitraum. Zugangsdaten, andere Notizen und Gerätekennungen bleiben außen vor.

Die Verlaufsanalyse nutzt die vorhandene Anbieterauthentifizierung und HTTP-Transportschicht mit längerer Antwortfrist. Beide Assistenten verwenden die je Anbieter gespeicherte Reasoning-Stufe, sofern das ausgewählte Modell sie unterstützt. Der Prompt bindet Befunde an Zeitraum, Datenabdeckung und wirksames Profil. Er trennt Loop-Vorschläge, Prognosen und protokollierte Behandlungen, begrenzt Folgefragen auf konkrete Datenlücken und priorisiert höchstens drei Prüfschritte. Optional ergänzt der Export stündliche Zählwerte zu Loop-Entscheidungen, eine Stichprobe pro Vier-Stunden-Block mit kompakten Prognosen und ausgewählte strukturierte Therapieereignisse. Rohlogs, Ereignisnotizen und Automationsprotokolle werden dabei nicht übertragen. Für längere Zeiträume enthält der Export 30-Minuten-CGM-Zusammenfassungen mit Anzahl, Minimum, Maximum, deren exakten Zeitpunkten und Mittelwert. Das Modell liefert JSON mit einer Chatnachricht und optional einem strukturierten Bericht. Ein neuer Analysechat nutzt dieselbe lokale Datenerhebung für Folgefragen. Anfragen enthalten den aktuellen Bericht und bis zu sechs vorherige Nachrichtenpaare. Beim Öffnen eines gespeicherten Berichts als Chat-Kontext werden sein Text und neue Nachrichten übermittelt. AAPS rendert HTML mit escaped Text, eingebettetem CSS, einem appseitig lokalisierten KI-Hinweis und anklickbaren Links zur offiziellen AAPS-Dokumentation. Berichte liegen im privaten App-Speicher, sind von Android-Backups und Gerätetransfers ausgeschlossen und werden per Content-URI mit temporärem Leserecht geöffnet. Die Analyse hat keine Anbindung an Schreiboperationen für Profile, Behandlungen oder Einstellungen.

## Architektur

```mermaid
flowchart LR
    subgraph Android["Android-App"]
        Config["Konfiguration → Kommunikation"]
        Treatments["Schnellstart oder Behandlungen → KI-Symbol"]
        Host["AAPS-Plugin-Navigation"]
    end
    subgraph Plugin["plugins/assistant"]
        Connection["AssistantConnectionScreen"]
        Chat["AssistantMealScreen"]
        Coordinator["AssistantPlugin"]
        SecretStore["Private SharedPreferences<br/>mit SecureEncrypt"]
        Auth["OpenAiAccountAuth"]
        Api["MealAnalysisApi"]
    end
    subgraph Providers["Anbieter"]
        OpenAI["OpenAI"]
        Claude["Anthropic"]
        Gemini["Google Gemini"]
    end
    Wizard["AAPS-Bolusrechner<br/>Schutzabfrage und Bestätigung"]

    Config --> Connection
    Treatments --> Host --> Chat
    Connection --> Coordinator
    Chat --> Coordinator
    Coordinator --> SecretStore
    Coordinator --> Auth
    Coordinator --> Api
    Auth --> SecretStore
    Auth --> OpenAI
    Api --> OpenAI
    Api --> Claude
    Api --> Gemini
    Chat -->|"Geprüfte KH und eCarbs"| Host --> Wizard
```

| Komponente | Aufgabe |
| --- | --- |
| [AssistantPlugin](src/androidMain/kotlin/app/aaps/plugins/assistant/AssistantPlugin.kt) | Metro-Registrierung als Kommunikationsplugin, zentrale Verbindungseinstellungen und Auswahl von Schlüssel oder Kontositzung |
| [AssistantConnectionScreen](src/androidMain/kotlin/app/aaps/plugins/assistant/AssistantConnectionScreen.kt) | Anbieterwahl, Kontoanmeldung, Modell-Dropdown und Fehleranzeige |
| [AssistantMealScreen](src/androidMain/kotlin/app/aaps/plugins/assistant/AssistantMealScreen.kt) | Chatverlauf, Kamera, Bildauswahl, Diktat, Medienaufbereitung und Übernahmeansicht |
| [MealAnalysisApi](src/androidMain/kotlin/app/aaps/plugins/assistant/MealAnalysisApi.kt) | Modellkataloge, gemeinsamer Prompt und JSON-Vertrag, HTTP-Adapter und Auswertung der Antwort |
| [OpenAiAccountAuth](src/androidMain/kotlin/app/aaps/plugins/assistant/OpenAiAccountAuth.kt) und [OpenAiLoopback](src/androidMain/kotlin/app/aaps/plugins/assistant/OpenAiLoopback.kt) | OAuth-Anmeldung, Tokenprüfung, Erneuerung und Sitzungswechsel |
| [ElementNavigator](../../appshell/src/commonMain/kotlin/app/aaps/appshell/navigation/ElementNavigation.kt) | Standardnavigation für Plugin-Schnellstart und geschützte Übergabe an den Rechner |
| [WizardDialogViewModel](../../ui/src/commonMain/kotlin/app/aaps/ui/compose/wizardDialog/WizardDialogViewModel.kt) | Übernimmt Mahlzeitentyp oder individuelle eCarbs, prüft die Eingabe gegen das KH-Limit und verwendet die reguläre Berechnung |

Der Assistent registriert sein Symbol und den Mahlzeitenchat über `PluginDescription`. Die vorhandene Schnellstart-Konfiguration führt den aktivierten Assistenten als `PluginAction`. Die Behandlungsübersicht öffnet dieselbe Plugin-Route. Beim Übernehmen übergibt die Plugin-Oberfläche die kurze vorgeschlagene Mahlzeitennotiz zum Bearbeiten und sendet eine `NavigationRequest.BolusWizard` an den Host.

## Aufbau des Mahlzeitenchats

```mermaid
flowchart TB
    subgraph Screen["KI-Mahlzeitenassistent"]
        Header["Titelleiste"]
        subgraph Scroll["Scrollbarer Verlauf"]
            User["Nachricht oder Anhang"]
            Answer["Antwortkarte<br/>Begründung, Aufnahme und eCarbs-Vorschlag"]
            Question["Hervorgehobene Rückfrage, falls vorhanden"]
            Review["Bearbeitung<br/>KH jetzt, eCarbs, Start und Dauer oder Mahlzeitentyp"]
        end
        subgraph Composer["Feste Eingabe am unteren Rand"]
            Draft["Texteingabe für Mahlzeit oder Antwort"]
            Actions["Links Kamera und Bildauswahl<br/>Rechts Diktat und Senden"]
            Transfer["KH jetzt, eCarbs und Bolusrechner öffnen"]
        end
    end
    Header --> User --> Answer
    Answer -.-> Question
    Answer --> Review
    Question -.-> Draft
    Review --> Transfer
    Draft --> Actions
```

Die Rückfrage gehört zur jeweiligen Antwortkarte. Der nächste Sendevorgang greift den Verlauf wieder auf. Bei geöffneter Tastatur blendet die Oberfläche die Übernahmeleiste aus, um Platz für den Chat zu lassen.

## Ablauf einer Analyse

```mermaid
sequenceDiagram
    actor Person as Nutzer
    participant Chat as AssistantMealScreen
    participant Api as MealAnalysisApi
    participant Provider as Gewählter Anbieter
    participant Wizard as AAPS-Bolusrechner

    Person->>Chat: Text oder Anhang senden
    Chat->>Chat: Anhang lesen und für den Upload aufbereiten
    Chat->>Api: Mahlzeit, Chatkontext und AAPS-Sprachkennung
    Api->>Provider: Prompt, Medien und JSON-Ausgabeschema
    Provider-->>Api: Strukturierte Antwort
    Api-->>Chat: Validierte Schätzung oder Fehler
    opt Rückfrage vorhanden
        Chat-->>Person: Begründung und Rückfrage anzeigen
        Person->>Chat: Ergänzung senden
    end
    opt Nutzer übernimmt gültige Werte
        Person->>Chat: Eingaben prüfen und Bolusrechner öffnen
        Chat->>Wizard: KH und eCarbs nach Schutzabfrage übergeben
        Wizard-->>Person: Reguläre Berechnung und Bestätigung
    end
```

- **Medien**. Kamera und Bildauswahl liefern Android-URIs. Die Kamera speichert ihr Bild vorübergehend im privaten Cache und gibt der Kamera-App über den FileProvider Zugriff darauf. Für den Upload wird das Bild als JPEG ohne die ursprünglichen Metadaten neu kodiert. Maximale Kantenlänge und Größe sind 1.600 Pixel und 5 MiB. Gemini akzeptiert über die Dateiauswahl zusätzlich WAV, MP3, AAC, M4A, Ogg und FLAC bis 5 MiB. Diktat liefert Text über den Android-Spracherkenner.
- **Kontext**. Der Bildschirm hält bis zu 20 Chatwechsel im Speicher. Pro Anfrage sendet er bis zu sechs frühere Texte, Begründungen und Rückfragen sowie den neuen Text und den weiterhin ausgewählten Anhang. Der Assistent lädt keine Glukose-, Profil- oder Pumpendaten in den Prompt.
- **Sprache**. Der Bildschirm liest die erste Locale der aktuellen Android-Konfiguration als BCP-47-Sprachkennung. Der Prompt verlangt diese Sprache für `explanation` und `follow_up`. Die JSON-Feldnamen und Enum-Werte bleiben stabil.
- **Fehler**. Bei einem Medien-, Netzwerk- oder Antwortfehler bleibt der Nachrichtentext für einen erneuten Versuch erhalten. Für den ChatGPT-Modellkatalog unterscheidet die Oberfläche unter anderem Netzwerkfehler, Berechtigungsprobleme und unerwartete Katalogantworten. Eine vorhandene OpenAI-Anfrage-ID wird angezeigt.

## Anbieter und Modellkataloge

| Anbieter | Modellkatalog | Analyse |
| --- | --- | --- |
| OpenAI | `GET /v1/models` | `POST /v1/responses` mit JSON-Schema und `store: false`. Bei der Kontoverbindung liest AAPS den Stream bis zum Ereignis `response.completed`. |
| Anthropic | `GET /v1/models` mit Seitenwechsel | `POST /v1/messages` mit JSON-Schema in `output_config`. |
| Google Gemini | `GET /v1beta/models` mit Seitenwechsel | `POST /v1beta/models/{model}:generateContent` mit `responseJsonSchema` und optionalen Inline-Medien. |

API-Schlüssel-Kataloge werden je Anbieter nach den verfügbaren Modellmerkmalen gefiltert. Bei OpenAI berücksichtigt AAPS beispielsweise bekannte spezialisierte Modellfamilien und das Abschaltdatum. Bei Anthropic berücksichtigt es die gemeldeten Bild- und Ausgabe-Fähigkeiten, bei Gemini die Unterstützung von `generateContent`. Die ChatGPT-Kontovariante übernimmt freigegebene Listeneinträge aus dem Kontokatalog. Die tatsächliche Eignung für eine Anfrage hängt vom ausgewählten Modell und dem Konto ab. [Offizielle OpenAI-Dokumentation zu Modellkatalog und Inferenz](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)

## JSON-Vertrag und Übergabe

| Felder | Verarbeitung |
| --- | --- |
| `carbs_grams`, `carbs_min_grams`, `carbs_max_grams` | Gesamt-KH als ganze Gramm von 0 bis 1.000 oder `null`. Eine Spanne bleibt intern nur erhalten, wenn sie die Gesamtschätzung einschließt. |
| `glycemic_index`, `absorption` | `LOW`, `MEDIUM`, `HIGH` beziehungsweise `FAST`, `NORMAL`, `DELAYED`. |
| `ecarbs_potentially_useful`, `ecarbs_grams`, `ecarbs_delay_minutes`, `ecarbs_duration_hours` | Ein Vorschlag setzt `true`, eine gültige Gesamtschätzung und drei gültige Ganzzahlen voraus. Der erweiterte Anteil liegt zwischen 1 g und weniger als den Gesamt-KH. Start 0–720 Minuten, Dauer 1–10 Stunden. |
| `meal_type` | Optionaler AAPS-Mahlzeitentyp `BREAD`, `CAKE` oder `PIZZA`. |
| `explanation`, `follow_up` | Begründung mit höchstens 1.500 Zeichen und optionale Rückfrage mit höchstens 400 Zeichen. |

```mermaid
flowchart LR
    Estimate["Validierte Schätzung"]
    Custom["Individuelle eCarbs<br/>KH jetzt = Gesamt-KH minus eCarbs"]
    Preset["AAPS-Mahlzeitentyp<br/>KH jetzt nach CarbsType"]
    CustomInput["Editierte KH jetzt<br/>und ExtendedCarbInput"]
    PresetInput["Mahlzeitenwert und CarbsType"]
    Check["Schutzabfrage und regulärer Bolusrechner"]

    Estimate --> Custom --> CustomInput --> Check
    Estimate --> Preset --> PresetInput --> Check
```

Bei individuellen eCarbs übergibt die Oberfläche die unmittelbar anzurechnenden Gramm separat von `ExtendedCarbInput`. Vor der Übergabe müssen beide Mengen gemeinsam in das AAPS-KH-Limit passen. Bei einem Mahlzeitentyp erhält der Rechner den zugehörigen Eingabewert und `CarbsType`, damit er seine vorhandene Aufteilung genau einmal anwendet. Der Prompt fordert Mahlzeitenschätzungen und schließt Insulindosen sowie Änderungen von Therapieeinstellungen aus. Die Analyse schreibt selbst keine Behandlung. [AAPS-Dokumentation zum Verhalten der Mahlzeitentypen](https://wiki.aaps.app/en/dev/DailyLifeWithAaps/ExtendedCarbs.html)

## ChatGPT-Kontoverbindung

```mermaid
sequenceDiagram
    participant App as AAPS
    participant Browser as Browser
    participant Auth as OpenAI Auth
    participant Api as OpenAI API

    App->>Browser: Anmeldung mit PKCE und lokaler Rückleitung öffnen
    Browser->>Auth: Identität und optionale Tarif-Freigabe
    Auth-->>Browser: Rückleitung mit Autorisierungscode
    Browser->>App: Loopback-Callback an 127.0.0.1
    App->>App: Callback-Pfad und State prüfen
    App->>Auth: Code mit PKCE-Verifier tauschen
    Auth-->>App: Token und registrierte Client-ID
    App->>App: Token prüfen und Sitzung verschlüsselt speichern
    App->>Api: Modellkatalog mit berechtigtem Zugriffstoken abrufen
```

Die Rückleitung verwendet einen dynamischen Port auf `127.0.0.1` und den Pfad `/auth/callback`. Der Listener endet nach Rückleitung, Abbruch oder spätestens nach drei Minuten. AAPS prüft das ID-Token mit OpenAIs JWKS und bindet es an Aussteller, Client und Nonce. Für Anfragen mit dem ChatGPT-Tarif braucht die Sitzung die Berechtigung `chatgpt.tokens.use.direct`. AAPS hält die ausgestellte Client-ID für die Token-Erneuerung vor und versucht beim Abmelden, das Refresh-Token zu widerrufen. [OpenAI-Dokumentation zu Anmeldung und Registrierung](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) · [OpenAI-Dokumentation zu Konten und Sitzungen](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions)

API-Schlüssel und ChatGPT-Registrierungen liegen verschlüsselt in den privaten Android-SharedPreferences `ai_assistant`. Der Speicher liegt außerhalb des AAPS-Einstellungsexports. Der Mahlzeitenverlauf bleibt im Bildschirmzustand und wird vom Assistenten nicht als dauerhaftes Audit-Protokoll gespeichert.

## Prüfpfad für Änderungen

```text
gradlew :plugins:assistant:testAndroidHostTest
gradlew :appshell:testAndroidHostTest --tests "*AppNavGraphTest"
gradlew :ui:testAndroidHostTest --tests "*WizardDialog*Test"
```

Die Assistenten-Tests decken Modellfilter, Modellkataloge, Token- und Callback-Validierung sowie die Auswertung von KH- und eCarbs-Vorschlägen ab. Für einen Gerätetest eignet sich eine Sitzung mit einer Rückfrage, danach die Prüfung von **KH jetzt**, eCarbs, Start und Dauer im Bolusrechner. Ein Live-Test mit einem berechtigten ChatGPT-Konto ist separat erforderlich.
