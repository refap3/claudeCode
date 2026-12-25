package uk.deprec.drsmobile

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/**
 * Finds a picture for a recording title on the web. [json] fetches a URL (and throws on network errors).
 *  1. People named in the title: all candidates in one request to German Wikipedia, only pages about a person count.
 *  2. Title search: German Wikipedia → English Wikipedia → iTunes.
 * Credits (presenter, director, translator …) are ignored in both steps.
 */
class ArtFinder(private val json: (String) -> JSONObject) {
    private class Page(val title: String) {
        var person = false
        var image: String? = null
        var english: String? = null
        var views = 0L
    }

    fun find(title: String): String? {
        byName(title)?.let { return it }
        val q = ArtMatch.query(ArtNames.subject(title).replace(" . ", " "))
        if (ArtMatch.significant(q).isEmpty()) return null
        return wiki("de", q) ?: ArtMatch.umlautVariant(q).takeIf { it != q }?.let { wiki("de", it) } ?: wiki("en", q) ?: itunes(q)
    }

    private fun byName(title: String): String? {
        picture(people(ArtNames.fullNames(title), famousOnly = false))?.let { return it }
        return picture(people(ArtNames.surnames(title), famousOnly = true))
    }

    /** First person with a picture. German Wikipedia only has free images; the English one may have others. */
    private fun picture(people: List<Page>): String? =
        people.take(3).firstNotNullOfOrNull { p -> p.image ?: p.english?.let(::englishImage) }

    /** The candidates that have an article about a person, in the given order. */
    private fun people(names: List<String>, famousOnly: Boolean): List<Page> {
        val found = HashMap<String, Page>()
        // A long title can give many candidates; two batches of 50 (the API limit) are plenty.
        for (batch in names.flatMap(ArtNames::spellings).distinct().chunked(50).take(2)) {
            val pages = HashMap<String, Page>()
            val renamed = HashMap<String, String>()
            var more = emptyMap<String, String>()
            for (round in 0 until 6) {
                val url = api("de").addQueryParameter("titles", batch.joinToString("|"))
                    .addQueryParameter("prop", "pageimages|categories|langlinks" + if (famousOnly) "|pageviews" else "")
                    .addQueryParameter("piprop", "thumbnail").addQueryParameter("pithumbsize", "600").addQueryParameter("pilimit", "50")
                    .addQueryParameter("clcategories", "Kategorie:Mann|Kategorie:Frau|Kategorie:Nichtbinäre Person").addQueryParameter("cllimit", "500")
                    .addQueryParameter("lllang", "en").addQueryParameter("lllimit", "500")
                if (famousOnly) url.addQueryParameter("pvipdays", "7")
                more.forEach { (k, v) -> url.addQueryParameter(k, v) }
                val r = json(url.build().toString())
                val q = r.optJSONObject("query")
                for (list in listOf("normalized", "redirects")) q?.optJSONArray(list)?.let { a ->
                    for (i in 0 until a.length()) a.getJSONObject(i).let { renamed[it.getString("from")] = it.getString("to") }
                }
                q?.optJSONObject("pages")?.let { all ->
                    for (id in all.keys()) {
                        val o = all.getJSONObject(id)
                        val p = pages.getOrPut(o.getString("title")) { Page(o.getString("title")) }
                        if ((o.optJSONArray("categories")?.length() ?: 0) > 0) p.person = true
                        o.optJSONObject("thumbnail")?.optString("source")?.let { p.image = it }
                        o.optJSONArray("langlinks")?.optJSONObject(0)?.optString("*")?.let { p.english = it }
                        o.optJSONObject("pageviews")?.let { v -> p.views = maxOf(p.views, v.keys().asSequence().maxOfOrNull { d -> v.optLong(d, 0) } ?: 0) }
                    }
                }
                val c = r.optJSONObject("continue") ?: break
                more = c.keys().asSequence().associateWith { c.getString(it) }
            }
            for (n in batch) {
                var t = n
                repeat(3) { t = renamed[t] ?: t }
                pages[t]?.takeIf { it.person }?.let { found[n] = it }
            }
        }
        return names.mapNotNull { n ->
            ArtNames.spellings(n).firstNotNullOfOrNull { s ->
                // "Sternen" also redirects to a (little-known) painter: a single word must name somebody people look up.
                found[s]?.takeIf { !famousOnly || (it.views >= FAMOUS_VIEWS && ArtMatch.fold(it.title).containsAll(ArtMatch.fold(s))) }
            }
        }.distinct()
    }

    private fun api(lang: String) = "https://$lang.wikipedia.org/w/api.php".toHttpUrl().newBuilder()
        .addQueryParameter("action", "query").addQueryParameter("format", "json").addQueryParameter("redirects", "1")

    private fun images(lang: String) = api(lang)
        .addQueryParameter("prop", "pageimages").addQueryParameter("piprop", "thumbnail").addQueryParameter("pithumbsize", "600")

    private fun englishImage(title: String): String? =
        pages(images("en").addQueryParameter("pilicense", "any").addQueryParameter("titles", title).build().toString())
            .firstNotNullOfOrNull { it.optJSONObject("thumbnail")?.optString("source") }

    private fun pages(url: String): Sequence<JSONObject> {
        val p = json(url).optJSONObject("query")?.optJSONObject("pages") ?: return emptySequence()
        return p.keys().asSequence().map { p.getJSONObject(it) }
    }

    private fun wiki(lang: String, q: String): String? =
        pages(images(lang).addQueryParameter("generator", "search").addQueryParameter("gsrsearch", q.take(MAX_QUERY))
            .addQueryParameter("gsrlimit", "10").build().toString())
            .sortedBy { it.optInt("index", 99) }
            .firstOrNull { it.has("thumbnail") && ArtMatch.matches(q, it.optString("title")) }
            ?.getJSONObject("thumbnail")?.optString("source")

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

    /** Lead image of the "Österreich 1" article: the Ö1 logo. */
    fun logo(): String? = pages(images("de").addQueryParameter("titles", "Österreich 1").build().toString())
        .firstNotNullOfOrNull { it.optJSONObject("thumbnail")?.optString("source") }

    private companion object {
        const val FAMOUS_VIEWS = 100L // best day of the last week on German Wikipedia
        const val MAX_QUERY = 280 // Wikipedia rejects searches over 300 characters
    }
}
