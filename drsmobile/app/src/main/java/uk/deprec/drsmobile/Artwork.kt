package uk.deprec.drsmobile

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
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
 * Cover art for a recording, found on the web by its title: German Wikipedia → English Wikipedia → iTunes.
 * No match → the Ö1 logo. Results are cached (hits forever, misses 30 days). Uses its own HTTP client:
 * the Cloudflare token must never go to third parties.
 */
class Artwork(context: Context) {
    private val prefs = context.getSharedPreferences("artwork", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    @Volatile private var blockedUntil = 0L
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", UA).build()) }
        .build()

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

    /** Looks the title up on the web (if not cached) and returns the art URL, or null if offline / rate-limited. */
    suspend fun lookup(title: String): String? = mutex.withLock {
        cached(title)?.let { return it }
        if (System.currentTimeMillis() < blockedUntil) return null
        withContext(Dispatchers.IO) {
            try {
                ensureFallback()
                val q = ArtMatch.query(title)
                val hit = wiki("de", q) ?: ArtMatch.umlautVariant(q).takeIf { it != q }?.let { wiki("de", it) }
                    ?: wiki("en", q) ?: itunes(q)
                prefs.edit().putString(key(title), hit ?: (MISS + System.currentTimeMillis())).apply()
                Log.i(TAG, "art '$q' -> ${hit ?: "fallback"}")
                hit ?: prefs.getString(FALLBACK_KEY, null)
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

    private fun wikiUrl(lang: String) = "https://$lang.wikipedia.org/w/api.php".toHttpUrl().newBuilder()
        .addQueryParameter("action", "query").addQueryParameter("format", "json")
        .addQueryParameter("prop", "pageimages").addQueryParameter("piprop", "thumbnail")
        .addQueryParameter("pithumbsize", "600").addQueryParameter("redirects", "1")

    private fun wiki(lang: String, q: String): String? {
        val url = wikiUrl(lang).addQueryParameter("generator", "search")
            .addQueryParameter("gsrsearch", q).addQueryParameter("gsrlimit", "10").build().toString()
        val pages = json(url).optJSONObject("query")?.optJSONObject("pages") ?: return null
        return pages.keys().asSequence().map { pages.getJSONObject(it) }
            .sortedBy { it.optInt("index", 99) }
            .firstOrNull { it.has("thumbnail") && ArtMatch.matches(q, it.optString("title")) }
            ?.getJSONObject("thumbnail")?.optString("source")
    }

    private fun itunes(q: String): String? {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", q).addQueryParameter("media", "music").addQueryParameter("limit", "10")
            .build().toString()
        val results = json(url).optJSONArray("results") ?: return null
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i)
            val text = listOf("artistName", "collectionName", "trackName").joinToString(" ") { r.optString(it) }
            if (ArtMatch.matches(q, text)) return r.optString("artworkUrl100").replace("100x100bb", "600x600bb").ifEmpty { null }
        }
        return null
    }

    /** Ö1 logo from the "Österreich 1" Wikipedia article, fetched once. */
    private fun ensureFallback() {
        if (prefs.getString(FALLBACK_KEY, null) != null) return
        val url = wikiUrl("de").addQueryParameter("titles", "Österreich 1").build().toString()
        val pages = json(url).optJSONObject("query")?.optJSONObject("pages") ?: return
        val src = pages.keys().asSequence().map { pages.getJSONObject(it) }
            .firstNotNullOfOrNull { it.optJSONObject("thumbnail")?.optString("source") } ?: return
        prefs.edit().putString(FALLBACK_KEY, src).apply()
    }

    private class RateLimited : IOException("429")

    companion object {
        private const val TAG = "Artwork"
        private const val UA = "drsMOBILE/1.1 (personal Android radio archive player)"
        private const val MISS = "-miss:"
        private const val MISS_TTL = 30L * 24 * 3600 * 1000
        private const val FALLBACK_KEY = "#fallback"
    }
}
