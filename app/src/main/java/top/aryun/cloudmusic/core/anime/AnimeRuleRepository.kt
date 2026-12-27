package top.aryun.cloudmusic.core.anime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import top.aryun.cloudmusic.core.AppGraph
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 从 KazumiRules 仓库读取 index.json 和每条规则。
 * 默认源是 Kazumi 使用的 gitcode 镜像，失败再回退 GitHub raw；结果会缓存到本机。
 */
object AnimeRuleRepository {
    private const val DEFAULT_BASE =
        "https://raw.gitcode.com/gh_mirrors/ka/KazumiRules/raw/main/"
    private const val FALLBACK_BASE =
        "https://raw.githubusercontent.com/Predidit/KazumiRules/main/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var memory: List<AnimeRule>? = null
    @Volatile private var memoryBase: String = ""

    suspend fun load(force: Boolean = false): List<AnimeRule> = withContext(Dispatchers.IO) {
        val configured = AppGraph.bangumiStore.rulesUrl.trim().ifBlank { DEFAULT_BASE }
        val base = configured.trimEnd('/') + "/"
        if (!force && memoryBase == base) memory?.let { return@withContext it }
        if (!force) {
            val cached = AppGraph.bangumiStore.rulesCache(base)
            if (cached.isNotBlank()) {
                parseRules(cached)?.takeIf { it.isNotEmpty() }?.let {
                    memory = it
                    memoryBase = base
                    return@withContext it
                }
            }
        }
        val errors = ArrayList<String>()
        for (tryBase in listOf(base, FALLBACK_BASE).distinct()) {
            val result = runCatching { loadFrom(tryBase) }
            val rules = result.getOrNull()
            if (!rules.isNullOrEmpty()) {
                memory = rules
                memoryBase = base
                val json = JSONArray().apply { rules.forEach { put(it.toJson()) } }.toString()
                AppGraph.bangumiStore.saveRulesCache(base, json)
                return@withContext rules
            }
            result.exceptionOrNull()?.message?.let { errors.add(it) }
        }
        throw IOException(errors.firstOrNull() ?: "规则加载失败")
    }

    private suspend fun loadFrom(base: String): List<AnimeRule> = coroutineScope {
        val index = fetch("${base}index.json")
        val array = JSONArray(index)
        val names = ArrayList<String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optBoolean("deprecated", false)) continue
            val name = item.optString("name").trim()
            if (name.isNotEmpty()) names.add(name)
        }
        val rules = names.distinct().map { name ->
            async {
                runCatching {
                    val raw = fetch("$base$name.json")
                    val json = JSONObject(raw)
                    if (json.optBoolean("deprecated", false)) null
                    else AnimeRule.fromJson(json).takeIf { it.name.isNotBlank() }
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
        if (rules.isEmpty()) throw IOException("规则仓库没有可用规则")
        rules
    }

    private fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "YuefanBox/${top.aryun.cloudmusic.BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("规则 HTTP ${response.code}")
            if (body.isBlank()) throw IOException("规则响应为空")
            return body
        }
    }

    private fun parseRules(raw: String): List<AnimeRule>? = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optBoolean("deprecated", false)) continue
                runCatching { AnimeRule.fromJson(item) }.getOrNull()?.let { add(it) }
            }
        }
    }.getOrNull()
}
