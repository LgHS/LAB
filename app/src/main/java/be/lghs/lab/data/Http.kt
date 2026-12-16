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
 * Le message omet les paramètres de l'URL, qui portent parfois un jeton (Nuki).
 * [retryAfterSec] : délai demandé par le serveur (en-tête Retry-After, quota dépassé).
 */
class HttpStatusException(val code: Int, url: String, val retryAfterSec: Long? = null) :
    IOException("HTTP $code ${url.substringBefore('?')}")

object Http {
    private const val USER_AGENT = "little-android-brother/0.3 (Android; +https://lghs.be)"

    suspend fun <T> get(
        url: String,
        readTimeoutMs: Int = 20_000,
        accept: String = "application/json",
        headers: Map<String, String> = emptyMap(),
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
                headers.forEach(conn::setRequestProperty)
                if (conn.responseCode != 200) {
                    throw HttpStatusException(conn.responseCode, url, conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
                }
                conn.inputStream.use(read) // gzip décompressé de manière transparente
            }
        } finally {
            closer.cancel()
        }
    }

    suspend fun getText(url: String, readTimeoutMs: Int = 20_000): String =
        get(url, readTimeoutMs) { it.readBytes().decodeToString() }
}
