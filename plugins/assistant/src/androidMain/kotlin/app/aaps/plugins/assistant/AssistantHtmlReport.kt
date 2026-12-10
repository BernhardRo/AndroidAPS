package app.aaps.plugins.assistant

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal data class AssistantReport(val title: String, val sections: List<AssistantReportSection>)
internal data class AssistantReportSection(val heading: String, val paragraphs: List<String>, val rows: List<AssistantReportRow>)
internal data class AssistantReportRow(val label: String, val value: String)
internal data class AssistantReviewReply(val message: String, val report: AssistantReport?)
internal data class AssistantReviewTurn(val user: String, val assistant: String)

internal fun parseAssistantReviewReply(text: String): AssistantReviewReply {
    val root = JSONObject(text)
    val report = root.getJSONObject("report")
    val hasSections = report.getJSONArray("sections").length() > 0
    return AssistantReviewReply(root.requiredText("message"), if (hasSections) parseAssistantReport(report.toString()) else null)
}

internal fun assistantReportContext(report: AssistantReport): String = buildString {
    appendLine(report.title)
    report.sections.forEach { section ->
        appendLine(section.heading)
        section.rows.forEach { appendLine("${it.label}: ${it.value}") }
        section.paragraphs.forEach { appendLine(it) }
    }
}.take(36_000)

internal fun parseAssistantReport(text: String): AssistantReport {
    val root = JSONObject(text)
    val sections = root.getJSONArray("sections")
    require(sections.length() == 8)
    return AssistantReport(root.requiredText("title"), List(sections.length()) { index ->
        val section = sections.getJSONObject(index)
        val paragraphs = section.getJSONArray("paragraphs")
        val rows = section.getJSONArray("rows")
        val content = List(paragraphs.length()) { paragraphs.getString(it).trim().also { text -> require(text.isNotEmpty()) } }
        require(content.isNotEmpty() || rows.length() > 0)
        AssistantReportSection(section.requiredText("heading"), content, List(rows.length()) { rowIndex ->
            val row = rows.getJSONObject(rowIndex)
            AssistantReportRow(row.requiredText("label"), row.requiredText("value"))
        })
    })
}

private fun JSONObject.requiredText(name: String): String = getString(name).trim().also { require(it.isNotEmpty()) }

internal fun buildAssistantReportHtml(report: AssistantReport, language: String, createdAt: Instant, notice: String): String {
    val locale = Locale.forLanguageTag(language)
    val date = formattedReportDate(createdAt, locale)
    val title = report.title.htmlEscaped()
    return buildString {
        appendLine("<!doctype html>")
        appendLine("<html lang=\"${locale.toLanguageTag().htmlEscaped()}\" dir=\"auto\">")
        appendLine("<head><meta charset=\"utf-8\">")
        appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        appendLine("<meta name=\"referrer\" content=\"no-referrer\">")
        appendLine("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'\">")
        appendLine("<title>$title</title>")
        appendLine("""
            <style>
            :root { color-scheme: light dark; --bg: #f4f6fb; --surface: #fff; --text: #19253c; --subtle: #465777; --line: #d7dfed; --accent: #244e99; }
            @media (prefers-color-scheme: dark) {
              :root { --bg: #111827; --surface: #1c2639; --text: #ebf1fe; --subtle: #b7c5df; --line: #3a4964; --accent: #b7ceff; }
            }
            *, *::before, *::after { box-sizing: border-box; }
            body { margin: 0; background: var(--bg); color: var(--text); font: 1rem/1.6 system-ui, sans-serif; overflow-wrap: anywhere; }
            main { max-width: 46rem; margin-inline: auto; padding: 1rem; }
            header, section { background: var(--surface); border: 1px solid var(--line); border-radius: .9rem; padding: clamp(1rem, 3vw, 1.65rem); margin-block-end: 1rem; }
            header { border-block-start: .25rem solid var(--accent); }
            .notice { margin-block-start: .8rem; padding: .65rem .8rem; border-inline-start: .2rem solid var(--accent); background: var(--bg); color: var(--text); }
            h1, h2 { margin: 0 0 .55rem; line-height: 1.22; }
            h1 { font-size: clamp(1.65rem, 5vw, 2.45rem); }
            h2 { font-size: 1.2rem; }
            time, dt { color: var(--subtle); }
            p { margin: .55rem 0 0; white-space: pre-wrap; }
            dl { margin: .7rem 0 0; }
            dl > div { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.5fr); gap: .75rem; border-block-start: 1px solid var(--line); padding-block: .5rem; }
            dd { margin: 0; }
            a { color: var(--accent); }
            @media (max-width: 28rem) { dl > div { grid-template-columns: 1fr; gap: .1rem; } }
            </style>
        """.trimIndent())
        appendLine("</head><body><main>")
        appendLine("<header><h1>$title</h1><time datetime=\"$createdAt\">${date.htmlEscaped()}</time>")
        appendLine("<p class=\"notice\">${notice.htmlEscaped()}</p></header>")
        report.sections.forEach { section ->
            appendLine("<section><h2>${section.heading.htmlEscaped()}</h2>")
            if (section.rows.isNotEmpty()) {
                appendLine("<dl>")
                section.rows.forEach { row ->
                    appendLine("<div><dt>${row.label.htmlEscaped()}</dt><dd>${row.value.htmlWithDocumentationLinks()}</dd></div>")
                }
                appendLine("</dl>")
            }
            section.paragraphs.forEach { paragraph -> appendLine("<p>${paragraph.htmlWithDocumentationLinks()}</p>") }
            appendLine("</section>")
        }
        appendLine("</main></body></html>")
    }
}

internal fun formattedReportDate(instant: Instant, locale: Locale): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale).withZone(ZoneId.systemDefault()).format(instant)

private fun String.htmlEscaped(): String =
    replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

internal val documentationLink = Regex("""https://(?:androidaps\.readthedocs\.io|wiki\.aaps\.app)/[A-Za-z0-9._~/%?#=&+-]+""")

private fun String.htmlWithDocumentationLinks(): String = buildString {
    var position = 0
    documentationLink.findAll(this@htmlWithDocumentationLinks).forEach { match ->
        val url = match.value.trimEnd('.')
        append(this@htmlWithDocumentationLinks.substring(position, match.range.first).htmlEscaped())
        append("<a href=\"${url.htmlEscaped()}\" rel=\"noreferrer\">${url.htmlEscaped()}</a>")
        position = match.range.first + url.length
    }
    append(this@htmlWithDocumentationLinks.substring(position).htmlEscaped())
}
