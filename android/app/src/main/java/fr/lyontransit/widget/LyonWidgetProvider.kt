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

// Un groupe de passages vers une même destination : un titre et ses lignes.
private class GroupIds(val header: Int, val rows: IntArray, val badges: IntArray, val times: IntArray)

private class TrainIds(val rows: IntArray, val times: IntArray, val seps: IntArray, val others: IntArray)

private val TRAM_GROUPS = listOf(
    GroupIds(
        header = R.id.group_header_1,
        rows = intArrayOf(R.id.group_row_1_1, R.id.group_row_1_2),
        badges = intArrayOf(R.id.group_badge_1_1, R.id.group_badge_1_2),
        times = intArrayOf(R.id.group_time_1_1, R.id.group_time_1_2),
    ),
    GroupIds(
        header = R.id.group_header_2,
        rows = intArrayOf(R.id.group_row_2_1, R.id.group_row_2_2),
        badges = intArrayOf(R.id.group_badge_2_1, R.id.group_badge_2_2),
        times = intArrayOf(R.id.group_time_2_1, R.id.group_time_2_2),
    ),
    GroupIds(
        header = R.id.group_header_3,
        rows = intArrayOf(R.id.group_row_3_1, R.id.group_row_3_2),
        badges = intArrayOf(R.id.group_badge_3_1, R.id.group_badge_3_2),
        times = intArrayOf(R.id.group_time_3_1, R.id.group_time_3_2),
    ),
    GroupIds(
        header = R.id.group_header_4,
        rows = intArrayOf(R.id.group_row_4_1, R.id.group_row_4_2),
        badges = intArrayOf(R.id.group_badge_4_1, R.id.group_badge_4_2),
        times = intArrayOf(R.id.group_time_4_1, R.id.group_time_4_2),
    ),
)
private val BUS_GROUPS = listOf(
    GroupIds(
        header = R.id.bus_header_1,
        rows = intArrayOf(R.id.bus_row_1_1, R.id.bus_row_1_2),
        badges = intArrayOf(R.id.bus_badge_1_1, R.id.bus_badge_1_2),
        times = intArrayOf(R.id.bus_time_1_1, R.id.bus_time_1_2),
    ),
    GroupIds(
        header = R.id.bus_header_2,
        rows = intArrayOf(R.id.bus_row_2_1, R.id.bus_row_2_2),
        badges = intArrayOf(R.id.bus_badge_2_1, R.id.bus_badge_2_2),
        times = intArrayOf(R.id.bus_time_2_1, R.id.bus_time_2_2),
    ),
)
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
    val tram: List<List<Passage>>,
    val bus: List<List<Passage>>,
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

    // TCL : passages groupés par destination (sinon par ligne), groupes dans l'ordre de
    // leur prochain passage, 2 groupes au plus par ligne.
    val upcoming = pj.getJSONArray("data").objects()
        .filter { !it.isNull("time") }
        .map { it to passageTime(it.getString("time")) }
        .filter { (_, at) -> !at.isBefore(now.minusMinutes(1)) }
        .sortedBy { (_, at) -> at.toInstant() }
        .map { (p, _) ->
            Passage(
                p.getString("line"),
                p.optString("destination_name"),
                p.getString("time"),
                p.optString("source") == "scheduled",
                p.optBoolean("cancelled"),
            )
        }

    fun groups(vararg lines: String): List<List<Passage>> {
        val perLine = mutableMapOf<String, Int>()
        return upcoming
            .filter { it.line in lines }
            .groupBy { it.line to it.destination }
            .values
            .filter {
                val line = it.first().line
                val count = (perLine[line] ?: 0) + 1
                perLine[line] = count
                count <= 2
            }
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
        groups("T3", "T6"),
        groups("TB12"),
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
private fun RemoteViews.passages(slots: List<GroupIds>, groups: List<List<Passage>>) {
    slots.forEachIndexed { g, ids ->
        val group = groups.getOrNull(g)
        show(ids.header, group != null)
        if (group != null) {
            val first = group.first()
            val title = if (first.destination.isEmpty()) first.line else "Vers ${first.destination}"
            setTextViewText(ids.header, title)
        }
        ids.rows.forEachIndexed { i, row ->
            val p = group?.getOrNull(i)
            val empty = groups.isEmpty() && g == 0 && i == 0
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

    views.passages(TRAM_GROUPS, s.tram)
    views.passages(BUS_GROUPS, s.bus)
    views.trains(BJ_IDS, s.toBourgoin, arrivalFirst = false)
    views.trains(PD_IDS, s.toPartDieu, arrivalFirst = true)

    val stale = failed || s.ageMin > STALE_MIN
    val footer = (if (stale) "⚠ " else "") + "Mis à jour il y a ${s.ageMin} min"
    views.text(R.id.footer, footer, if (stale) RED else LIGHT_GRAY)
    return views
}
