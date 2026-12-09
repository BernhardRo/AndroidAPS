package app.aaps.plugins.assistant

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.Html
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun reportDirectory(context: Context) = File(context.filesDir, "assistant-reports")

internal suspend fun listAssistantReports(context: Context): List<File> = withContext(Dispatchers.IO) {
    reportDirectory(context).listFiles()
        ?.filter { it.isFile && it.extension == "html" }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()
}

internal suspend fun saveAssistantReport(context: Context, report: AssistantReport, language: String): File =
    withContext(Dispatchers.IO) {
        val directory = reportDirectory(context)
        check(directory.isDirectory || directory.mkdirs())
        val createdAt = Instant.now()
        val file = File.createTempFile("aaps-report-", ".writing", directory)
        val outputFile = File(directory, "${file.nameWithoutExtension}.html")
        try {
            val notice = context.getString(R.string.assistant_review_check)
            file.writeText(buildAssistantReportHtml(report, language, createdAt, notice))
            check(file.renameTo(outputFile))
            outputFile
        } finally {
            if (file.exists()) file.delete()
        }
    }

internal suspend fun readAssistantReportContext(file: File): String = withContext(Dispatchers.IO) {
    val content = file.readText().substringAfter("<main>", "").substringBefore("</main>")
    Html.fromHtml(content, Html.FROM_HTML_MODE_COMPACT).toString().trim().take(36_000).also { check(it.isNotBlank()) }
}

internal fun openAssistantReport(context: Context, file: File): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "text/html")
        clipData = ClipData.newRawUri("AAPS", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // Ask Android for the normal web handler first. The web address is only used for intent resolution.
    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aaps-report.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE)
    val browser = context.packageManager.resolveActivity(webIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    return (browser != null && browser != "android" && context.launchReport(Intent(intent).setPackage(browser))) ||
        context.launchReport(intent)
}

private fun Context.launchReport(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
