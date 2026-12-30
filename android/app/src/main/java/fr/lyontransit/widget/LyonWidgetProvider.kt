package fr.lyontransit.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Données publiées par GitHub Pages (aucun identifiant dans l'application).
private const val BASE = "https://manfer1984.github.io/timetable-train-widget/"
private const val STALE_MIN = 30L
private const val REFRESH_WORK = "lyon-transit-refresh"
// Derniers JSON affichés avec succès, pour les réutiliser si le réseau échoue.
private const val PREFS = "lyon_widget"
private const val KEY_PASSAGES = "passages_json"
private const val KEY_TRAINS = "trains_json"
private val PARIS: ZoneId = ZoneId.of("Europe/Paris")

// Un BroadcastReceiver ne doit pas rester actif plus d'environ 10 s.
private const val HTTP_TIMEOUT_MS = 5_000
private const val DEADLINE_S = 9L

private const val DARK = 0xFF1D2330.toInt()
private const val GRAY = 0xFF6B7280.toInt()
private const val LIGHT_GRAY = 0xFF9CA3AF.toInt()
private const val RED = 0xFFDC2626.toInt()

// Une colonne : les passages d'une ligne à un arrêt, donc dans un seul sens.
private class ColumnIds(
    val line: String,
    val stopId: String,
    val terminus: String,
    val header: Int,
    val rows: IntArray,
    val badges: IntArray,
    val times: IntArray,
)

private class TrainIds(val rows: IntArray, val times: IntArray, val seps: IntArray, val others: IntArray)

// Colonne de gauche = aller, colonne de droite = retour (arrêts du GTFS TCL).
private val T3_OUT = ColumnIds(
    line = "T3",
    stopId = "35664",
    terminus = "Meyzieu",
    header = R.id.tram_left_header_t3,
    rows = intArrayOf(R.id.tram_left_row_t3_1, R.id.tram_left_row_t3_2),
    badges = intArrayOf(R.id.tram_left_badge_t3_1, R.id.tram_left_badge_t3_2),
    times = intArrayOf(R.id.tram_left_time_t3_1, R.id.tram_left_time_t3_2),
)
private val T3_IN = ColumnIds(
    line = "T3",
    stopId = "35665",
    terminus = "Part-Dieu Villette",
    header = R.id.tram_right_header_t3,
    rows = intArrayOf(R.id.tram_right_row_t3_1, R.id.tram_right_row_t3_2),
    badges = intArrayOf(R.id.tram_right_badge_t3_1, R.id.tram_right_badge_t3_2),
    times = intArrayOf(R.id.tram_right_time_t3_1, R.id.tram_right_time_t3_2),
)
private val T6_OUT = ColumnIds(
    line = "T6",
    stopId = "48283",
    terminus = "La Doua",
    header = R.id.tram_left_header_t6,
    rows = intArrayOf(R.id.tram_left_row_t6_1, R.id.tram_left_row_t6_2),
    badges = intArrayOf(R.id.tram_left_badge_t6_1, R.id.tram_left_badge_t6_2),
    times = intArrayOf(R.id.tram_left_time_t6_1, R.id.tram_left_time_t6_2),
)
private val T6_IN = ColumnIds(
    line = "T6",
    stopId = "48284",
    terminus = "Debourg",
    header = R.id.tram_right_header_t6,
    rows = intArrayOf(R.id.tram_right_row_t6_1, R.id.tram_right_row_t6_2),
    badges = intArrayOf(R.id.tram_right_badge_t6_1, R.id.tram_right_badge_t6_2),
    times = intArrayOf(R.id.tram_right_time_t6_1, R.id.tram_right_time_t6_2),
)
private val TB12_OUT = ColumnIds(
    line = "TB12",
    stopId = "50240",
    terminus = "Kimmerling",
    header = R.id.bus_left_header_tb12,
    rows = intArrayOf(R.id.bus_left_row_tb12_1, R.id.bus_left_row_tb12_2),
    badges = intArrayOf(R.id.bus_left_badge_tb12_1, R.id.bus_left_badge_tb12_2),
    times = intArrayOf(R.id.bus_left_time_tb12_1, R.id.bus_left_time_tb12_2),
)
private val TB12_IN = ColumnIds(
    line = "TB12",
    stopId = "50241",
    terminus = "Part-Dieu V.Merle",
    header = R.id.bus_right_header_tb12,
    rows = intArrayOf(R.id.bus_right_row_tb12_1, R.id.bus_right_row_tb12_2),
    badges = intArrayOf(R.id.bus_right_badge_tb12_1, R.id.bus_right_badge_tb12_2),
    times = intArrayOf(R.id.bus_right_time_tb12_1, R.id.bus_right_time_tb12_2),
)
private val COLUMNS = listOf(T3_OUT, T3_IN, T6_OUT, T6_IN, TB12_OUT, TB12_IN)
private val BJ_IDS = TrainIds(
    rows = intArrayOf(R.id.bj_row_1, R.id.bj_row_2, R.id.bj_row_3),
    times = intArrayOf(R.id.bj_time_1, R.id.bj_time_2, R.id.bj_time_3),
    seps = intArrayOf(R.id.bj_sep_1, R.id.bj_sep_2, R.id.bj_sep_3),
    others = intArrayOf(R.id.bj_other_1, R.id.bj_other_2, R.id.bj_other_3),
)
private val PD_IDS = TrainIds(
    rows = intArrayOf(R.id.pd_row_1, R.id.pd_row_2, R.id.pd_row_3, R.id.pd_row_4),
    times = intArrayOf(R.id.pd_time_1, R.id.pd_time_2, R.id.pd_time_3, R.id.pd_time_4),
    seps = intArrayOf(R.id.pd_sep_1, R.id.pd_sep_2, R.id.pd_sep_3, R.id.pd_sep_4),
    others = intArrayOf(R.id.pd_other_1, R.id.pd_other_2, R.id.pd_other_3, R.id.pd_other_4),
)

private class Passage(
    val line: String,
    val stopId: String,
    val destination: String,
    val time: String,
    val scheduled: Boolean,
    val cancelled: Boolean,
)

private class Train(
    val departure: String,
    val arrival: String,
    val cancelled: Boolean,
)

private class Payload(val passages: String, val trains: String)

private class Snapshot(
    val passages: List<Passage>,
    val toBourgoin: List<Train>,
    val toPartDieu: List<Train>,
    val ageMin: Long,
)

class LyonWidgetProvider : AppWidgetProvider() {
    // Premier widget ajouté : planifie la mise à jour toutes les 15 minutes (minimum de WorkManager).
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            REFRESH_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    // Dernier widget retiré : arrête la mise à jour.
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WorkManager.getInstance(context).cancelUniqueWork(REFRESH_WORK)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // Aussi ici : les widgets posés avec une ancienne version n'ont pas reçu onEnabled.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            REFRESH_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
        )

        // Affichage immédiat, avant le réseau : les dernières données si elles existent,
        // "Chargement…" seulement au tout premier affichage.
        val cached = loadStored(context)
        val first = if (cached == null) loadingViews(context) else render(context, cached, failed = false)
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, first)
        }

        val pendingResult = goAsync()
        Thread {
            val executor = Executors.newSingleThreadExecutor()
            try {
                val fresh = loadWithDeadline(executor)
                if (fresh != null) store(context, fresh.first)
                val views = render(context, fresh?.second ?: loadStored(context), failed = fresh == null)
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
private fun loadWithDeadline(executor: ExecutorService): Pair<Payload, Snapshot>? =
    try {
        executor.submit<Pair<Payload, Snapshot>> { load() }.get(DEADLINE_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
        null
    }

private fun store(context: Context, payload: Payload) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        .putString(KEY_PASSAGES, payload.passages)
        .putString(KEY_TRAINS, payload.trains)
        .apply()
}

// null = rien d'enregistré (ou illisible).
private fun loadStored(context: Context): Snapshot? {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val passages = prefs.getString(KEY_PASSAGES, null) ?: return null
    val trains = prefs.getString(KEY_TRAINS, null) ?: return null
    return try {
        parse(Payload(passages, trains))
    } catch (e: Exception) {
        null
    }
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

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

private fun load(): Pair<Payload, Snapshot> {
    val payload = Payload(fetch(BASE + "passages.json"), fetch(BASE + "trains.json"))
    return payload to parse(payload)
}

private fun parse(payload: Payload): Snapshot {
    val pj = JSONObject(payload.passages)
    val tj = JSONObject(payload.trains)

    val generated = OffsetDateTime.parse(pj.getString("generated_at"))
    val age = Duration.between(generated, OffsetDateTime.now()).toMinutes()
    val now = ZonedDateTime.now(PARIS)

    // Les heures "HH:mm" sont datées à partir de la génération du fichier, pour que
    // 00:05 vienne après 23:55 et qu'un fichier ancien ne redevienne pas "à venir".
    val base = generated.atZoneSameInstant(PARIS)
    fun passageTime(hhmm: String): ZonedDateTime {
        val sameDay = base.with(LocalTime.parse(hhmm))
        return if (sameDay.isBefore(base.minusHours(1))) sameDay.plusDays(1) else sameDay
    }

    // TCL : passages à venir, dans l'ordre chronologique.
    val upcoming = pj.getJSONArray("data").objects()
        .filter { !it.isNull("time") }
        .map { it to passageTime(it.getString("time")) }
        .filter { (_, at) -> !at.isBefore(now.minusMinutes(1)) }
        .sortedBy { (_, at) -> at.toInstant() }
        .map { (p, _) ->
            Passage(
                p.getString("line"),
                p.optString("stop_id"),
                // Les trams limités à Mermoz sont affichés avec ceux de Debourg.
                p.optString("destination_name").let { if (it == "Mermoz") "Debourg" else it },
                p.getString("time"),
                p.optString("source") == "scheduled",
                p.optBoolean("cancelled"),
            )
        }

    // TER : les heures sont celles du jour "date" du fichier.
    // "data" est une liste vide si la collecte des trains a échoué.
    val data = tj.optJSONObject("data")
    val day = data?.let { LocalDate.parse(it.getString("date")) } ?: now.toLocalDate()

    fun trains(key: String, filterOn: String, max: Int): List<Train> = (data?.getJSONArray(key) ?: JSONArray())
        .objects()
        .filter {
            val time = LocalTime.parse(it.getString(filterOn))
            // Avant 05:00 : train parti après minuit, donc le lendemain.
            val date = if (time.hour < 5) day.plusDays(1) else day
            !ZonedDateTime.of(date, time, PARIS).isBefore(now)
        }
        .take(max)
        .map { Train(it.getString("departure"), it.getString("arrival"), it.optBoolean("cancelled")) }

    return Snapshot(
        upcoming,
        trains("to_bourgoin", "departure", BJ_IDS.rows.size),
        trains("to_part_dieu", "arrival", PD_IDS.rows.size),
        age,
    )
}

private fun RemoteViews.text(id: Int, text: String, color: Int) {
    setTextViewText(id, text)
    setTextColor(id, color)
}

private fun RemoteViews.show(id: Int, visible: Boolean) {
    setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
}

private fun badge(line: String): Int = when (line) {
    "T3" -> R.drawable.bg_badge_t3
    "T6" -> R.drawable.bg_badge_t6
    else -> R.drawable.bg_badge_tb12
}

// Sans passage, la première ligne reste affichée avec "Aucun passage".
private fun RemoteViews.column(ids: ColumnIds, passages: List<Passage>) {
    val own = passages.filter { it.line == ids.line && it.stopId == ids.stopId }.take(ids.rows.size)
    val destination = own.firstOrNull()?.destination.orEmpty().ifEmpty { ids.terminus }
    show(ids.header, true)
    setTextViewText(ids.header, "Vers $destination")
    ids.rows.forEachIndexed { i, row ->
        val p = own.getOrNull(i)
        val empty = own.isEmpty() && i == 0
        show(row, p != null || empty)
        show(ids.badges[i], p != null)
        if (p == null) {
            text(ids.times[i], if (empty) "Aucun passage" else "", GRAY)
        } else {
            setTextViewText(ids.badges[i], p.line)
            setInt(ids.badges[i], "setBackgroundResource", badge(p.line))
            val time = p.time + if (p.scheduled) "*" else ""
            text(ids.times[i], if (p.cancelled) "$time · Annulé" else time, if (p.cancelled) RED else DARK)
        }
    }
}

// L'heure en gros est l'arrivée vers Part-Dieu, le départ vers Bourgoin.
private fun RemoteViews.trains(ids: TrainIds, trains: List<Train>, arrivalFirst: Boolean) {
    ids.rows.forEachIndexed { i, row ->
        val t = trains.getOrNull(i)
        show(row, t != null || i == 0)
        if (t == null) {
            text(ids.times[i], "", DARK)
            text(ids.seps[i], "", GRAY)
            text(ids.others[i], "Aucun train", GRAY)
        } else {
            val main = if (arrivalFirst) t.arrival else t.departure
            val other = if (arrivalFirst) "départ ${t.departure}" else t.arrival
            text(ids.times[i], main, if (t.cancelled) GRAY else DARK)
            text(ids.seps[i], if (arrivalFirst) "·" else "→", GRAY)
            text(ids.others[i], if (t.cancelled) "$other · supprimé" else other, if (t.cancelled) RED else GRAY)
        }
    }
}

// Affiche un message seul, tout le reste masqué.
private fun message(context: Context, title: String?, detail: String): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_lyon)
    views.show(R.id.status_title, title != null)
    views.setTextViewText(R.id.status_title, title ?: "")
    views.show(R.id.status_detail, true)
    views.setTextViewText(R.id.status_detail, detail)
    for (id in intArrayOf(R.id.body, R.id.footer)) views.show(id, false)
    return views
}

private fun loadingViews(context: Context): RemoteViews = message(context, null, "Chargement…")

private fun render(context: Context, s: Snapshot?, failed: Boolean): RemoteViews {
    if (s == null) {
        return message(context, "Données indisponibles", "Vérifiez la connexion.")
    }
    val views = RemoteViews(context.packageName, R.layout.widget_lyon)
    views.show(R.id.status_title, false)
    views.show(R.id.status_detail, false)
    for (id in intArrayOf(R.id.body, R.id.footer)) views.show(id, true)

    for (column in COLUMNS) views.column(column, s.passages)
    views.trains(BJ_IDS, s.toBourgoin, arrivalFirst = false)
    views.trains(PD_IDS, s.toPartDieu, arrivalFirst = true)

    val stale = failed || s.ageMin > STALE_MIN
    val footer = (if (stale) "⚠ " else "") + "Mis à jour il y a ${s.ageMin} min"
    views.text(R.id.footer, footer, if (stale) RED else LIGHT_GRAY)
    return views
}
