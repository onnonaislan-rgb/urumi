package com.urumi.core.research

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.urumi.core.networking.Http
import com.urumi.core.networking.urlEncode
import java.io.IOException

data class Result(val title: String, val url: String, val text: String, val provider: String)

interface SearchProvider {
    val name: String
    fun search(query: String, language: String, limit: Int): List<Result>
}

private fun Http.json(url: String, provider: String, headers: Map<String, String> = emptyMap()): JsonObject {
    val response = get(url, headers)
    if (!response.ok) throw IOException("$provider returned HTTP ${response.code}")
    return JsonParser.parseString(response.body).asJsonObject
}

private fun JsonElement?.obj(): JsonObject? = this?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonObject?.str(key: String): String = this?.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
private fun JsonObject?.items(key: String): List<JsonObject> =
    this?.get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.obj() }.orEmpty()

private val TAGS = Regex("<[^>]*>")
fun plainText(html: String): String = TAGS.replace(html, "")
    .replace("&quot;", "\"").replace("&#039;", "'").replace("&#x27;", "'")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&")
    .replace(Regex("\\s+"), " ").trim()

/** Wikimedia REST API: article search, then the summary of each hit. */
class Wikipedia(private val http: Http) : SearchProvider {
    override val name = "Wikipedia"

    override fun search(query: String, language: String, limit: Int): List<Result> {
        val host = "https://$language.wikipedia.org"
        val pages = http.json("$host/w/rest.php/v1/search/page?q=${urlEncode(query)}&limit=$limit", name).items("pages")
        return pages.map { page ->
            val key = page.str("key")
            val path = urlEncode(key).replace("+", "%20")
            val summary = runCatching { http.json("$host/api/rest_v1/page/summary/$path", name).str("extract") }.getOrDefault("")
            val fallback = listOf(page.str("description"), plainText(page.str("excerpt"))).filter { it.isNotEmpty() }.joinToString(". ")
            Result(page.str("title"), "$host/wiki/$path", summary.ifEmpty { fallback }, name)
        }.filter { it.text.isNotEmpty() }
    }
}

/** Wikidata entity search, plus a few well-known facts about the best match. */
class Wikidata(private val http: Http) : SearchProvider {
    override val name = "Wikidata"
    private val api = "https://www.wikidata.org/w/api.php?format=json"
    private val facts = linkedMapOf(
        "P31" to "instance of", "P569" to "born", "P570" to "died", "P571" to "founded", "P27" to "country of citizenship",
        "P17" to "country", "P36" to "capital", "P1082" to "population", "P106" to "occupation", "P856" to "official website",
    )

    override fun search(query: String, language: String, limit: Int): List<Result> {
        val found = http.json(
            "$api&action=wbsearchentities&search=${urlEncode(query)}&language=$language&uselang=$language&limit=$limit", name,
        ).items("search")
        return found.mapIndexed { index, item ->
            val id = item.str("id")
            var text = item.str("description")
            if (index == 0) runCatching { details(id, language) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { text = "$text. $it" }
            Result(item.str("label").ifEmpty { id }, "https://www.wikidata.org/wiki/$id", text, name)
        }.filter { it.text.isNotEmpty() }
    }

    private fun details(id: String, language: String): String {
        val claims = http.json("$api&action=wbgetentities&ids=${urlEncode(id)}&props=claims", name)
            .get("entities").obj()?.get(id).obj()?.get("claims").obj() ?: return ""
        val values = facts.keys.mapNotNull { property ->
            val all = claims.items(property)
            val best = all.firstOrNull { it.str("rank") == "preferred" } ?: all.firstOrNull { it.str("rank") != "deprecated" }
            val value = best?.get("mainsnak").obj()?.get("datavalue").obj() ?: return@mapNotNull null
            val raw = value.get("value")
            val text = when (value.str("type")) {
                "string" -> raw.asString
                "time" -> raw.obj().str("time").removePrefix("+").substringBefore('T')
                "quantity" -> raw.obj().str("amount").removePrefix("+")
                "wikibase-entityid" -> raw.obj().str("id")
                else -> ""
            }
            if (text.isEmpty()) null else property to text
        }
        val ids = values.map { it.second }.filter { it.matches(Regex("Q\\d+")) }
        val labels = if (ids.isEmpty()) null else http.json(
            "$api&action=wbgetentities&ids=${urlEncode(ids.joinToString("|"))}&props=labels&languages=$language%7Cen", name,
        ).get("entities").obj()
        return values.joinToString("; ") { (property, value) ->
            val entry = labels?.get(value).obj()?.get("labels").obj()
            val label = (entry?.get(language).obj() ?: entry?.get("en").obj()).str("value")
            "${facts[property]}: ${label.ifEmpty { value }}"
        }
    }
}

/** MDN has a public search endpoint; used for web-technology questions. */
class Mdn(private val http: Http) : SearchProvider {
    override val name = "MDN"
    override fun search(query: String, language: String, limit: Int): List<Result> =
        http.json("https://developer.mozilla.org/api/v1/search?q=${urlEncode(query)}&locale=en-US&size=$limit", name)
            .items("documents").take(limit)
            .map { Result(it.str("title"), "https://developer.mozilla.org${it.str("mdn_url")}", it.str("summary"), name) }
}

/** Public repository search, unauthenticated and rate limited by GitHub. */
class GitHubRepos(private val http: Http) : SearchProvider {
    override val name = "GitHub"
    override fun search(query: String, language: String, limit: Int): List<Result> =
        http.json(
            "https://api.github.com/search/repositories?q=${urlEncode(query)}&per_page=$limit", name,
            mapOf("Accept" to "application/vnd.github+json"),
        ).items("items").take(limit).map {
            Result(it.str("full_name"), it.str("html_url"), it.str("description"), name)
        }.filter { it.text.isNotEmpty() }
}

/** Brave Search with the user's own key. The key is never part of the APK. */
class Brave(private val http: Http, private val key: () -> String, private val officialOnly: Boolean = false) : SearchProvider {
    override val name = if (officialOnly) "Official docs" else "Brave"
    override fun search(query: String, language: String, limit: Int): List<Result> {
        val q = if (officialOnly) {
            "$query (site:developer.android.com OR site:kotlinlang.org OR site:docs.python.org OR site:huggingface.co/docs)"
        } else query
        return http.json(
            "https://api.search.brave.com/res/v1/web/search?q=${urlEncode(q)}&count=$limit&search_lang=$language", "Brave",
            mapOf("Accept" to "application/json", "X-Subscription-Token" to key()),
        ).get("web").obj().items("results").take(limit)
            .map { Result(plainText(it.str("title")), it.str("url"), plainText(it.str("description")), name) }
    }
}
