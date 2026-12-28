package fr.lyontransit.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

// Données publiées par GitHub Pages (aucun identifiant dans l'application).
private const val BASE = "https://manfer1984.github.io/timetable-train-widget/"
private const val STALE_MIN = 30L
private val PARIS: ZoneId = ZoneId.of("Europe/Paris")

data class Snapshot(
    val tram: List<Pair<String, String>>, // (ligne, texte)
    val toBourgoin: List<String>,
    val toPartDieu: List<String>,
    val ageMin: Long,
    val error: Boolean,
)

private fun fetch(url: String): String {
    val c = URL("$url?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
    c.connectTimeout = 15_000
    c.readTimeout = 15_000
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

private fun nowMinutes(): Int {
    val n = ZonedDateTime.now(PARIS)
    return n.hour * 60 + n.minute
}

private fun load(): Snapshot {
    return try {
        val pj = JSONObject(fetch(BASE + "passages.json"))
        val tj = JSONObject(fetch(BASE + "trains.json"))

        val generated = OffsetDateTime.parse(pj.getString("generated_at"))
        val age = Duration.between(generated, OffsetDateTime.now()).toMinutes()
        val now = nowMinutes()

        // Passages T3/T6 : on garde les passages à venir, deux par sens au maximum.
        val passages = pj.optJSONArray("data")
        val rows = (0 until (passages?.length() ?: 0)).map { passages!!.getJSONObject(it) }
        val tram = mutableListOf<Pair<String, String>>()
        for (line in listOf("T3", "T6")) {
            val next = rows
                .filter { it.getString("line") == line && !it.isNull("time") }
                .filter { minutes(it.getString("time")) >= now - 1 }
                .take(3)
            if (next.isEmpty()) {
                tram += line to "$line  aucun passage"
            } else {
                val txt = next.joinToString("  ") { p ->
                    val arrow = if (p.getString("direction") == "outbound") "↑" else "↓"
                    val star = if (p.optString("source") == "scheduled") "*" else ""
                    p.getString("time") + arrow + star
                }
                tram += line to "$line  $txt"
            }
        }

        // Trains TER.
        val data = tj.getJSONObject("data")
        val toBj = data.optJSONArray("to_bourgoin")
        val toBjList = (0 until minOf(3, toBj?.length() ?: 0)).map { i ->
            val t = toBj!!.getJSONObject(i)
            "${t.getString("departure")} → ${t.getString("arrival")}"
        }
        val toPd = data.optJSONArray("to_part_dieu")
        val toPdList = (0 until (toPd?.length() ?: 0))
            .map { toPd!!.getJSONObject(it) }
            .filter { minutes(it.getString("arrival")) in (17 * 60) until (18 * 60) }
            .map { "${it.getString("departure")} → ${it.getString("arrival")}" }

        Snapshot(tram, toBjList, toPdList, age, false)
    } catch (e: Exception) {
        Snapshot(emptyList(), emptyList(), emptyList(), 0L, true)
    }
}

class LyonWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Test sans réseau : texte fixe seulement.
        provideContent { SimpleTest(Snapshot(emptyList(), emptyList(), emptyList(), 0L, false)) }
    }
}

class LyonWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LyonWidget()
}

@Composable
private fun Content(s: Snapshot) {
    val white = ColorProvider(Color.White)
    val gray = ColorProvider(Color.Gray)
    val orange = ColorProvider(Color(0xFFFFA000))
    val cyan = ColorProvider(Color.Cyan)
    val red = ColorProvider(Color.Red)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(Color(0xFF14171F)))
            .padding(10.dp)
    ) {
        Text(
            text = "Villeurbanne · Part-Dieu",
            style = TextStyle(color = cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        )
        Spacer(GlanceModifier.height(4.dp))

        if (s.error) {
            Text(
                text = "Données indisponibles",
                style = TextStyle(color = red, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            )
            Text(text = "Vérifiez la connexion.", style = TextStyle(color = gray, fontSize = 11.sp))
        } else {
            for ((_, txt) in s.tram) {
                Text(text = txt, style = TextStyle(color = white, fontSize = 13.sp))
            }

            Spacer(GlanceModifier.height(6.dp))
            Text(
                text = "Vers Bourgoin (matin)",
                style = TextStyle(color = orange, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            )
            if (s.toBourgoin.isEmpty()) {
                Text(text = "aucun train", style = TextStyle(color = gray, fontSize = 12.sp))
            }
            for (t in s.toBourgoin) {
                Text(text = t, style = TextStyle(color = white, fontSize = 12.sp))
            }

            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = "Vers Part-Dieu (arrivée 17h-18h)",
                style = TextStyle(color = orange, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            )
            if (s.toPartDieu.isEmpty()) {
                Text(text = "aucun train", style = TextStyle(color = gray, fontSize = 12.sp))
            }
            for (t in s.toPartDieu.take(4)) {
                Text(text = t, style = TextStyle(color = white, fontSize = 12.sp))
            }
        }

        Spacer(GlanceModifier.height(4.dp))
        val stale = s.ageMin > STALE_MIN
        Text(
            text = (if (stale) "⚠ données anciennes · " else "") + "maj il y a ${s.ageMin} min",
            style = TextStyle(color = if (stale) red else gray, fontSize = 9.sp)
        )
    }
}

// Widget de test : texte simple, sans mise en forme, pour isoler un problème d'affichage.
@Composable
private fun SimpleTest(s: Snapshot) {
    Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp)) {
        Text(text = "Lyon Transit : test sans réseau OK")
        Text(text = "T3/T6 : ${s.tram.size} lignes")
        Text(text = "Erreur : ${s.error}")
    }
}
