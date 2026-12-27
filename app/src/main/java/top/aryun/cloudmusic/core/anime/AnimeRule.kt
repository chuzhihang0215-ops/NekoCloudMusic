package top.aryun.cloudmusic.core.anime

import org.json.JSONArray
import org.json.JSONObject

/** KazumiRules 的单条规则。字段名与 Kazumi 的 Plugin 对齐。 */
data class AnimeRule(
    val api: String,
    val type: String,
    val name: String,
    val version: String,
    val baseUrl: String,
    val searchUrl: String,
    val searchList: String,
    val searchName: String,
    val searchResult: String,
    val chapterRoads: String,
    val chapterResult: String,
    val usePost: Boolean,
    val useLegacyParser: Boolean,
    val searchMode: String,
    val chapterMode: String,
    val referer: String,
    val userAgent: String,
    val antiCrawlerEnabled: Boolean,
    val searchApi: ApiSearchConfig?,
    val chapterApi: ApiChapterConfig?,
) {
    val requiresCaptcha: Boolean get() = antiCrawlerEnabled

    fun toJson(): JSONObject = JSONObject().apply {
        put("api", api)
        put("type", type)
        put("name", name)
        put("version", version)
        put("baseURL", baseUrl)
        put("searchURL", searchUrl)
        put("searchList", searchList)
        put("searchName", searchName)
        put("searchResult", searchResult)
        put("chapterRoads", chapterRoads)
        put("chapterResult", chapterResult)
        put("usePost", usePost)
        put("useLegacyParser", useLegacyParser)
        put("searchMode", searchMode)
        put("chapterMode", chapterMode)
        put("referer", referer)
        put("userAgent", userAgent)
        put("antiCrawlerConfig", JSONObject().put("enabled", antiCrawlerEnabled))
        searchApi?.let { put("searchApiConfig", it.toJson()) }
        chapterApi?.let { put("chapterApiConfig", it.toJson()) }
    }

    companion object {
        fun fromJson(json: JSONObject): AnimeRule = AnimeRule(
            api = json.optString("api", "1"),
            type = json.optString("type", "anime"),
            name = json.optString("name"),
            version = json.optString("version"),
            baseUrl = json.optString("baseURL"),
            searchUrl = json.optString("searchURL"),
            searchList = json.optString("searchList"),
            searchName = json.optString("searchName"),
            searchResult = json.optString("searchResult"),
            chapterRoads = json.optString("chapterRoads"),
            chapterResult = json.optString("chapterResult"),
            usePost = json.optBoolean("usePost", false),
            useLegacyParser = json.optBoolean("useLegacyParser", false),
            searchMode = if (json.optString("searchMode") == "api") "api" else "xpath",
            chapterMode = if (json.optString("chapterMode") == "api") "api" else "xpath",
            referer = json.optString("referer"),
            userAgent = json.optString("userAgent"),
            antiCrawlerEnabled = json.optJSONObject("antiCrawlerConfig")?.optBoolean("enabled", false) ?: false,
            searchApi = json.optJSONObject("searchApiConfig")?.let { ApiSearchConfig.fromJson(it) },
            chapterApi = json.optJSONObject("chapterApiConfig")?.let { ApiChapterConfig.fromJson(it) },
        )
    }
}

data class ApiRequestConfig(
    val method: String,
    val url: String,
    val headers: JSONObject,
    val query: JSONObject,
    val bodyType: String,
    val body: Any?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("method", method)
        put("url", url)
        put("headers", headers)
        put("query", query)
        put("bodyType", bodyType)
        if (body != null) put("body", body)
    }

    companion object {
        fun fromJson(json: JSONObject): ApiRequestConfig = ApiRequestConfig(
            method = json.optString("method", "GET").uppercase(),
            url = json.optString("url"),
            headers = json.optJSONObject("headers") ?: JSONObject(),
            query = json.optJSONObject("query") ?: JSONObject(),
            bodyType = json.optString("bodyType", "none"),
            body = json.opt("body"),
        )
    }
}

data class ApiSearchConfig(
    val request: ApiRequestConfig,
    val listPath: String,
    val namePath: String,
    val sourcePath: String,
    val sourceTemplate: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("request", request.toJson())
        put("listPath", listPath)
        put("namePath", namePath)
        put("sourcePath", sourcePath)
        if (sourceTemplate.isNotBlank()) put("sourceTemplate", sourceTemplate)
    }

    companion object {
        fun fromJson(json: JSONObject): ApiSearchConfig = ApiSearchConfig(
            request = ApiRequestConfig.fromJson(json.optJSONObject("request") ?: JSONObject()),
            listPath = json.optString("listPath", "\$.data[*]"),
            namePath = json.optString("namePath", "\$.name"),
            sourcePath = json.optString("sourcePath", "\$.url"),
            sourceTemplate = json.optString("sourceTemplate").trim(),
        )
    }
}

data class ApiEpisodePageConfig(
    val url: String,
    val query: JSONObject,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("url", url)
        put("query", query)
    }

    companion object {
        fun fromJson(json: JSONObject): ApiEpisodePageConfig = ApiEpisodePageConfig(
            url = json.optString("url"),
            query = json.optJSONObject("query") ?: JSONObject(),
        )
    }
}

data class ApiChapterConfig(
    val request: ApiRequestConfig,
    val format: String,
    val roadsPath: String,
    val roadNamePath: String,
    val episodesPath: String,
    val episodeNamePath: String,
    val episodeUrlPath: String,
    val roadNamesPath: String,
    val roadEpisodesPath: String,
    val roadSeparator: String,
    val episodeSeparator: String,
    val fieldSeparator: String,
    val episodePage: ApiEpisodePageConfig?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("request", request.toJson())
        put("format", format)
        put("roadsPath", roadsPath)
        put("roadNamePath", roadNamePath)
        put("episodesPath", episodesPath)
        put("episodeNamePath", episodeNamePath)
        put("episodeUrlPath", episodeUrlPath)
        put("roadNamesPath", roadNamesPath)
        put("roadEpisodesPath", roadEpisodesPath)
        put("roadSeparator", roadSeparator)
        put("episodeSeparator", episodeSeparator)
        put("fieldSeparator", fieldSeparator)
        episodePage?.let { put("episodePage", it.toJson()) }
    }

    companion object {
        fun fromJson(json: JSONObject): ApiChapterConfig = ApiChapterConfig(
            request = ApiRequestConfig.fromJson(json.optJSONObject("request") ?: JSONObject()),
            format = if (json.optString("format") == "delimited") "delimited" else "nested",
            roadsPath = json.optString("roadsPath", "\$.data.roads[*]"),
            roadNamePath = json.optString("roadNamePath", "\$.name"),
            episodesPath = json.optString("episodesPath", "\$.episodes[*]"),
            episodeNamePath = json.optString("episodeNamePath", "\$.name"),
            episodeUrlPath = json.optString("episodeUrlPath", "\$.url"),
            roadNamesPath = json.optString("roadNamesPath"),
            roadEpisodesPath = json.optString("roadEpisodesPath"),
            roadSeparator = json.optString("roadSeparator", "\$\$\$"),
            episodeSeparator = json.optString("episodeSeparator", "#"),
            fieldSeparator = json.optString("fieldSeparator", "\$"),
            episodePage = json.optJSONObject("episodePage")?.let { ApiEpisodePageConfig.fromJson(it) },
        )
    }
}

data class RuleSearchItem(val name: String, val src: String, val year: String = "", val remarks: String = "")

data class AnimeEpisode(val name: String, val url: String)

data class AnimeRoad(val name: String, val episodes: List<AnimeEpisode>)
