package app.aaps.plugins.assistant

import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class AssistantHtmlReportTest {

    @Test
    fun rendersLocalizedReportAsResponsiveHtmlWithEscapedContent() {
        val sections = JSONArray()
        repeat(8) {
            sections.put(JSONObject()
                .put("heading", "Befund ${it + 1}")
                .put("paragraphs", JSONArray().put("<script>alert('unsafe')</script>"))
                .put("rows", JSONArray().put(JSONObject().put("label", "Mittelwert").put("value", "140 mg/dL & 7,8 mmol/L"))))
        }
        val report = parseAssistantReport(JSONObject().put("title", "AAPS-Auswertung").put("sections", sections).toString())
        val html = buildAssistantReportHtml(
            report, "de-DE", Instant.parse("2026-12-08T10:00:00Z"), "Diese KI-Analyse kann Fehler enthalten."
        )

        assertEquals(8, Regex("<section>").findAll(html).count())
        assertTrue(html.contains("<html lang=\"de-DE\""))
        assertTrue(html.contains("<title>AAPS-Auswertung</title>"))
        assertTrue(html.contains("<h2>Befund 8</h2>"))
        val notice = html.indexOf("<p class=\"notice\">Diese KI-Analyse kann Fehler enthalten.</p>")
        assertTrue(notice in 0 until html.indexOf("<section>"))
        assertTrue(html.contains("width=device-width"))
        assertTrue(html.contains("<dt>Mittelwert</dt><dd>140 mg/dL &amp; 7,8 mmol/L</dd>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("default-src 'none'"))
        assertFalse(html.contains("<script>"))
    }

    @Test
    fun acceptsAQuestionWithoutCreatingAReport() {
        val reply = parseAssistantReviewReply(
            """{"message":"Wann hast du tatsächlich gegessen?","report":{"title":"","sections":[]}}"""
        )
        assertEquals("Wann hast du tatsächlich gegessen?", reply.message)
        assertNull(reply.report)
    }

    @Test
    fun followUpUsesTheSavedReportAndOnlyRecentTurnsWhenNoSnapshotIsAvailable() {
        val history = List(8) { AssistantReviewTurn("Frage $it", "Antwort $it") }
        val payload = JSONObject(buildReviewChatInput(null, "Bericht mit Befunden", history, "Erkläre Punkt 4."))
        assertTrue(payload.isNull("data_snapshot"))
        assertEquals("Bericht mit Befunden", payload.getString("current_report"))
        assertEquals("Erkläre Punkt 4.", payload.getString("latest_user_message"))
        val turns = payload.getJSONArray("recent_conversation")
        assertEquals(6, turns.length())
        assertEquals("Frage 2", turns.getJSONObject(0).getString("user"))
        assertEquals("Antwort 7", turns.getJSONObject(5).getString("assistant"))
    }

    @Test
    fun onlyOfficialDocumentationUrlsBecomeLinks() {
        val link = "https://androidaps.readthedocs.io/en/dev/SettingUpAaps/Preferences.html#loop"
        val suspicious = "https://androidaps.readthedocs.io.invalid/phishing"
        val report = AssistantReport("Report", listOf(AssistantReportSection("Loop", listOf("$link. $suspicious"), emptyList())))
        val html = buildAssistantReportHtml(report, "en", Instant.EPOCH, "AI analysis may contain errors.")

        assertTrue(html.contains("<a href=\"$link\" rel=\"noreferrer\">$link</a>."))
        assertFalse(html.contains("href=\"$suspicious"))
    }

    @Test
    fun rejectsReportsWithMissingSections() {
        assertThrows(IllegalArgumentException::class.java) {
            parseAssistantReport("""{"title":"AAPS-Auswertung","sections":[]}""")
        }
    }
}
