package app.hscd.utils

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.hscd.BuildConfig
import app.hscd.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short diary of what each transfer did, so a failure can be reported without a computer.
 * Never put file names, Wi-Fi passwords or addresses in here: people will post it publicly.
 */
object Diag {
    private const val MAX_LINES = 250
    private val lines = ArrayDeque<String>()
    private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        val f = File(context.filesDir, "report.txt")
        file = f
        try {
            if (f.exists()) lines.addAll(f.readLines().takeLast(MAX_LINES))
        } catch (e: Exception) {
            Log.w("Diag", "Could not read old report", e)
        }
    }

    @Synchronized
    fun log(message: String, error: Throwable? = null) {
        val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())
        val causes = generateSequence(error) { it.cause }.take(4)
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
        lines.addLast(if (error == null) "$time $message" else "$time $message | $causes")
        while (lines.size > MAX_LINES) lines.removeFirst()
        Log.i("HSCD", message, error)
        try {
            file?.writeText(lines.joinToString("\n"))
        } catch (e: Exception) {
            Log.w("Diag", "Could not save report", e)
        }
    }

    @Synchronized
    fun text(): String = "HSCD ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, " +
            "Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})\n" + lines.joinToString("\n")

    fun share(context: Context) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text())
        context.startActivity(
            Intent.createChooser(send, context.getString(R.string.share_report))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
