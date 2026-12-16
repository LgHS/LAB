package be.lghs.lab.data

import be.lghs.lab.Config
import be.lghs.lab.Secrets
import org.json.JSONArray
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Porte ouverte par une personne : nom de l'autorisation Nuki (app, clavier, badge). */
data class DoorOpening(val id: String, val name: String, val epochSec: Long)

/**
 * Journal de la serrure via Nuki Web (le bridge local ne donne pas qui a ouvert), lu
 * seulement quand le bridge voit la porte bouger ([doorActivity]). Jeton
 * `nukiweb.token` en lecture seule du journal (scope smartlock.log), voir Secrets.
 */
object NukiWebRepository {
    private const val URL = "https://api.nuki.io/smartlock/log?limit=20"

    /** Déverrouiller, ouvrir (gâche), lock'n'go avec ouverture. */
    private val OPENING_ACTIONS = setOf(1, 3, 5)

    /**
     * Ouvertures annoncées : app (0 système = app en Bluetooth, 4 web, 5 app) et clavier (255).
     * Ignorées : manuelle (1, bouton tourné), bouton de la serrure (2), automatique (3, 6).
     */
    private val APP_OR_KEYPAD = setOf(0, 4, 5, 255)

    suspend fun fetch(): List<DoorOpening> {
        val token = Secrets.nukiWebToken
        if (token.isBlank()) throw IOException("Jeton Nuki Web absent (nukiweb.token, voir Secrets)")
        val json = Http.get(URL, headers = mapOf("Authorization" to "Bearer $token")) { it.readBytes().decodeToString() }
        return parse(json)
    }

    /**
     * Ouvertures nominatives de la porte d'entrée, par l'app ou le clavier. Ignorées : autres
     * serrures, ouvertures manuelles, actions sans personne (capteur de porte : pas d'authId).
     */
    internal fun parse(json: String, nukiId: Long = Config.NUKI_PORTE_ID): List<DoorOpening> {
        val entries = JSONArray(json)
        return (0 until entries.length()).map { entries.getJSONObject(it) }
            // smartlockId Nuki Web = type d'appareil (bits 32+) puis nukiId du bridge
            .filter { it.optLong("smartlockId") and 0xFFFF_FFFFL == nukiId }
            .filter { it.optInt("action") in OPENING_ACTIONS && it.optInt("trigger", -1) in APP_OR_KEYPAD }
            .filter { it.optString("authId").isNotBlank() }
            .mapNotNull { e ->
                val name = e.optString("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val time = epochSec(e.optString("date")) ?: return@mapNotNull null
                DoorOpening(e.getString("id"), name, time)
            }
    }

    /** "2026-12-16T18:21:20.000Z" (UTC) → secondes. */
    private fun epochSec(date: String): Long? {
        if (date.length < 19) return null
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return runCatching { format.parse(date.substring(0, 19))!!.time / 1000 }.getOrNull()
    }
}

/**
 * Ouvertures pas encore annoncées. Celles d'avant [startedAtSec] (démarrage de l'app) sont
 * ignorées : pas de rejeu de l'historique. Une ouverture arrivée trop tard dans le journal
 * ([maxAgeSec]) n'est plus annoncée.
 */
class WelcomeDetector(private val startedAtSec: Long, private val maxAgeSec: Long = 180) {
    private val announced = HashSet<String>()

    fun newOpenings(openings: List<DoorOpening>, nowSec: Long): List<DoorOpening> =
        openings.filter { it.epochSec >= startedAtSec && nowSec - it.epochSec <= maxAgeSec && it.id !in announced }
            .sortedBy { it.epochSec }
            .onEach { announced += it.id }
}
