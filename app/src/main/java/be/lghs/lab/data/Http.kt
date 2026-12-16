package be.lghs.lab.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Réponse HTTP autre que 200 : le code permet de distinguer « absent » (404) d'une vraie panne.
 * Le message omet les paramètres de l'URL, qui portent parfois une clé ou un jeton (TEC, Nuki).
 */
class HttpStatusException(val code: Int, url: String) : IOException("HTTP $code ${url.substringBefore('?')}")

object Http {
    private const val USER_AGENT = "little-android-brother/0.3 (Android; +https://lghs.be)"

    suspend fun <T> get(
        url: String,
        readTimeoutMs: Int = 20_000,
        accept: String = "application/json",
        read: (InputStream) -> T,
    ): T = coroutineScope {
        val conn = URL(url).openConnection() as HttpURLConnection
        // Une lecture bloquante n'est pas interrompue par l'annulation : on coupe la connexion
        val closer = launch { try { awaitCancellation() } finally { conn.disconnect() } }
        try {
            withContext(Dispatchers.IO) {
                conn.connectTimeout = 10_000
                conn.readTimeout = readTimeoutMs
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", accept)
                if (conn.responseCode != 200) throw HttpStatusException(conn.responseCode, url)
                conn.inputStream.use(read) // gzip décompressé de manière transparente
            }
        } finally {
            closer.cancel()
        }
    }

    suspend fun getText(url: String, readTimeoutMs: Int = 20_000): String =
        get(url, readTimeoutMs) { it.readBytes().decodeToString() }
}
