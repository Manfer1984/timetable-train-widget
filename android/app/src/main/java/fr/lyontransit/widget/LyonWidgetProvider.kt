package fr.lyontransit.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Données publiées par GitHub Pages (aucun identifiant dans l'application).
private const val BASE = "https://manfer1984.github.io/timetable-train-widget/"
private const val STALE_MIN = 30L
private val PARIS: ZoneId = ZoneId.of("Europe/Paris")

// Un BroadcastReceiver ne doit pas rester actif plus d'environ 10 s.
private const val HTTP_TIMEOUT_MS = 5_000
private const val DEADLINE_S = 9L

private const val WHITE = 0xFFFFFFFF.toInt()
private const val GRAY = 0xFF9E9E9E.toInt()
private const val RED = 0xFFFF5252.toInt()

private val BJ_IDS = intArrayOf(R.id.bj_1, R.id.bj_2, R.id.bj_3)
private val PD_IDS = intArrayOf(R.id.pd_1, R.id.pd_2, R.id.pd_3, R.id.pd_4)
private val DATA_IDS =
    intArrayOf(R.id.tram_t6, R.id.bj_header, R.id.pd_header, R.id.footer) + BJ_IDS + PD_IDS

private class Snapshot(
    val t3: String,
    val t6: String,
    val toBourgoin: List<String>,
    val toPartDieu: List<String>,
    val ageMin: Long,
)

class LyonWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // Premier affichage immédiat, avant le réseau.
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, loadingViews(context))
        }

        val pendingResult = goAsync()
        Thread {
            val executor = Executors.newSingleThreadExecutor()
            try {
                val views = render(context, loadWithDeadline(executor))
                for (id in appWidgetIds) {
                    appWidgetManager.updateAppWidget(id, views)
                }
            } finally {
                executor.shutdownNow()
                pendingResult.finish()
            }
        }.start()
    }
}

// null = erreur (réseau, JSON invalide ou délai dépassé).
@Volatile private var lastError: String = ""

private fun loadWithDeadline(executor: ExecutorService): Snapshot? =
    try {
        executor.submit<Snapshot> { load() }.get(DEADLINE_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
        lastError = (e.cause ?: e).toString().take(180)
        null
    }

private fun fetch(url: String): String {
    val c = URL("$url?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
    c.connectTimeout = HTTP_TIMEOUT_MS
    c.readTimeout = HTTP_TIMEOUT_MS
    try {
        if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

private fun minutes(hhmm: String): Int {
    val p = hhmm.split(":")
    return p[0].toInt() * 60 + p[1].toInt()
}

private fun train(t: JSONObject): String {
    val flag = if (t.optBoolean("cancelled")) " (supprimé)" else ""
    return "${t.getString("departure")} → ${t.getString("arrival")}$flag"
}

private fun load(): Snapshot {
    val pj = JSONObject(fetch(BASE + "passages.json"))
    val tj = JSONObject(fetch(BASE + "trains.json"))

    val generated = OffsetDateTime.parse(pj.getString("generated_at"))
    val age = Duration.between(generated, OffsetDateTime.now()).toMinutes()
    val n = ZonedDateTime.now(PARIS)
    val now = n.hour * 60 + n.minute

    // Passages T3/T6 : les 3 prochains de chaque ligne.
    val passages = pj.getJSONArray("data")
    val rows = (0 until passages.length()).map { passages.getJSONObject(it) }
    fun tram(line: String): String {
        val next = rows
            .filter { it.getString("line") == line && !it.isNull("time") }
            .filter { minutes(it.getString("time")) >= now - 1 }
            .take(3)
        if (next.isEmpty()) return "$line  aucun passage"
        return "$line  " + next.joinToString("  ") { p ->
            val arrow = if (p.getString("direction") == "outbound") "↑" else "↓"
            val star = if (p.optString("source") == "scheduled") "*" else ""
            p.getString("time") + arrow + star
        }
    }

    // Trains TER.
    val data = tj.getJSONObject("data")
    val toBj = data.getJSONArray("to_bourgoin")
    val toBjList = (0 until minOf(3, toBj.length())).map { train(toBj.getJSONObject(it)) }
    val toPd = data.getJSONArray("to_part_dieu")
    val toPdList = (0 until toPd.length())
        .map { toPd.getJSONObject(it) }
        .filter { minutes(it.getString("arrival")) in (17 * 60) until (18 * 60) }
        .take(4)
        .map { train(it) }

    return Snapshot(tram("T3"), tram("T6"), toBjList, toPdList, age)
}

private fun RemoteViews.line(id: Int, text: String, color: Int) {
    setTextViewText(id, text)
    setTextColor(id, color)
    setViewVisibility(id, View.VISIBLE)
}

// Affiche un message seul : titre + une ligne, tout le reste masqué.
private fun message(context: Context, title: String, detail: String, color: Int): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_lyon)
    views.line(R.id.title, title, color)
    views.line(R.id.tram_t3, detail, GRAY)
    for (id in DATA_IDS) views.setViewVisibility(id, View.GONE)
    return views
}

private fun loadingViews(context: Context): RemoteViews =
    message(context, "Villeurbanne · Part-Dieu", "Chargement...", WHITE)

private fun RemoteViews.trains(ids: IntArray, trains: List<String>) {
    ids.forEachIndexed { i, id ->
        when {
            i < trains.size -> line(id, trains[i], WHITE)
            i == 0 -> line(id, "aucun train", GRAY)
            else -> setViewVisibility(id, View.GONE)
        }
    }
}

private fun render(context: Context, s: Snapshot?): RemoteViews {
    if (s == null) {
        return message(context, "Données indisponibles", lastError.ifEmpty { "Vérifiez la connexion." }, RED)
    }
    val views = RemoteViews(context.packageName, R.layout.widget_lyon)
    views.line(R.id.title, "Villeurbanne · Part-Dieu", WHITE)
    views.line(R.id.tram_t3, s.t3, WHITE)
    views.line(R.id.tram_t6, s.t6, WHITE)
    views.setViewVisibility(R.id.bj_header, View.VISIBLE)
    views.trains(BJ_IDS, s.toBourgoin)
    views.setViewVisibility(R.id.pd_header, View.VISIBLE)
    views.trains(PD_IDS, s.toPartDieu)

    val stale = s.ageMin > STALE_MIN
    val footer = (if (stale) "⚠ données anciennes · " else "") + "maj il y a ${s.ageMin} min"
    views.line(R.id.footer, footer, if (stale) RED else GRAY)
    return views
}
