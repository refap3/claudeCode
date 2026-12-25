package uk.deprec.drsmobile

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.TimeUnit

/** Pure title ↔ candidate matching, so a search hit is only used when it is really about the recording. */
object ArtMatch {
    private val STOP = setOf(
        "der", "die", "das", "und", "mit", "von", "vom", "im", "am", "an", "in", "des", "dem", "den", "ein", "eine",
        "einer", "zum", "zur", "fuer", "fur", "ueber", "aus", "seinem", "seiner", "ihrem", "the", "of", "and", "to", "on", "teil",
    )

    fun fold(s: String): List<String> {
        var t = s.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return t.split(Regex("[^a-z0-9]+")).filter { it.length > 1 }
    }

    fun significant(s: String) = fold(s).filter { it !in STOP && !it.all(Char::isDigit) }

    /** At least two significant title words (one for one-word titles) must appear in the candidate. */
    fun matches(title: String, candidate: String): Boolean {
        val q = significant(title).toSet()
        val need = minOf(2, q.size)
        return need > 0 && q.intersect(fold(candidate).toSet()).size >= need
    }

    /** Search text: underscores (the recorder's replacement for ':' and apostrophes) become spaces. */
    fun query(title: String) = title.replace('_', ' ').replace(Regex("\\s+"), " ").trim()

    /** "Guenter Tolar" → "Günter Tolar": a second Wikipedia query; wrong guesses are harmless (results are re-checked). */
    fun umlautVariant(q: String) = q.replace("ae", "ä").replace("oe", "ö").replace("ue", "ü")
        .replace("Ae", "Ä").replace("Oe", "Ö").replace("Ue", "Ü")
}

/**
 * Cover art for a recording, found on the web by the names in its title or the title itself (see [ArtFinder]).
 * No match → the Ö1 logo. Results are cached (hits forever, misses 30 days). Uses its own HTTP client:
 * the Cloudflare token must never go to third parties.
 */
class Artwork(context: Context) {
    private val dir = File(context.cacheDir, "art")
    private val prefs = context.getSharedPreferences("artwork", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    @Volatile private var blockedUntil = 0L
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", UA).build()) }
        .build()

    private val finder = ArtFinder(::json)

    init {
        // A better search makes old results obsolete, misses and hits alike. The logo stays.
        if (prefs.getInt(VERSION_KEY, 1) != VERSION) {
            val logo = prefs.getString(FALLBACK_KEY, null)
            prefs.edit().clear().putInt(VERSION_KEY, VERSION).apply { if (logo != null) putString(FALLBACK_KEY, logo) }.apply()
        }
    }

    private fun key(title: String) = ArtMatch.fold(title).joinToString(" ")

    /** Cached art URL (or the fallback logo for a known miss); null if never looked up. */
    fun cached(title: String): String? {
        val v = prefs.getString(key(title), null) ?: return null
        if (v.startsWith(MISS)) {
            val at = v.substring(MISS.length).toLongOrNull() ?: 0
            if (System.currentTimeMillis() - at > MISS_TTL) return null
            return prefs.getString(FALLBACK_KEY, null)
        }
        return v
    }

    /** What to put into media items: the square version of the picture at [url], served by [ArtProvider]. */
    fun uri(url: String): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(id(url)).build()

    private fun id(url: String) =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg"

    /** The square picture for an id from [uri], made on first use; null if the id is unknown. Blocking. */
    @Synchronized
    fun squareFile(id: String): File? {
        val url = prefs.all.values.firstOrNull { it is String && it.startsWith("http") && id(it) == id } as String? ?: return null
        val file = File(dir, id)
        if (file.exists()) return file
        val data = client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body!!.bytes()
        }
        val square = SquareArt.make(data) ?: throw IOException("not a picture: $url")
        dir.mkdirs()
        val part = File(dir, "$id.part")
        part.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (!part.renameTo(file)) throw IOException("rename failed")
        return file
    }

    /** Looks the title up on the web (if not cached) and returns the art URL, or null if offline / rate-limited. */
    suspend fun lookup(title: String): String? = mutex.withLock {
        cached(title)?.let { return it }
        if (System.currentTimeMillis() < blockedUntil) return null
        withContext(Dispatchers.IO) {
            try {
                ensureFallback()
                val hit = finder.find(title)
                prefs.edit().putString(key(title), hit ?: (MISS + System.currentTimeMillis())).apply()
                Log.i(TAG, "art '$title' -> ${hit ?: "fallback"}")
                (hit ?: prefs.getString(FALLBACK_KEY, null))?.also { url ->
                    runCatching { squareFile(id(url)) }.onFailure { Log.w(TAG, "picture not loaded: $url", it) } // so it shows at once
                }
            } catch (e: RateLimited) {
                blockedUntil = System.currentTimeMillis() + 10 * 60_000L
                null
            } catch (e: IOException) {
                null // offline: try again next time
            } catch (e: Exception) {
                Log.w(TAG, "art lookup failed for $title", e); null
            }
        }
    }

    private fun json(url: String): JSONObject {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 429) throw RateLimited()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return JSONObject(r.body!!.string())
        }
    }

    /** Ö1 logo, fetched once. */
    private fun ensureFallback() {
        if (prefs.getString(FALLBACK_KEY, null) == null) finder.logo()?.let { prefs.edit().putString(FALLBACK_KEY, it).apply() }
    }

    private class RateLimited : IOException("429")

    companion object {
        private const val TAG = "Artwork"
        private const val AUTHORITY = "uk.deprec.drsmobile.art" // as in the manifest
        private const val UA = "drsMOBILE/1.6 (personal Android radio archive player)"
        private const val MISS = "-miss:"
        private const val MISS_TTL = 30L * 24 * 3600 * 1000
        private const val FALLBACK_KEY = "#fallback"
        private const val VERSION_KEY = "#version"
        private const val VERSION = 2 // raise when ArtFinder changes what it finds
    }
}
