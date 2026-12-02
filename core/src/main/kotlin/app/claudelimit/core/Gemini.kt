package app.claudelimit.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant

/** The two windows of a Gemini subscription: the 5-hour one and the weekly one. */
data class GeminiUsage(val fiveHour: Limit?, val weekly: Limit?)

/** [kind] is "SESSION" (not signed in any more) or "FORMAT" (Google changed the answer). */
class GeminiException(val kind: String, message: String) : Exception(message)

/** Reads the answer of the usage page's own query (the same numbers gemini.google.com/usage shows). */
object GeminiParser {
    fun parse(body: String): GeminiUsage {
        val text = body.trim()
        if (text.isEmpty() || text.startsWith("<")) throw GeminiException("SESSION", "sign-in page")
        val root = try {
            JSONTokener(text.removePrefix(")]}'").trim()).nextValue()
        } catch (e: Exception) {
            throw GeminiException("FORMAT", "not json")
        }
        val candidates = mutableListOf<JSONObject>()
        when (root) {
            is JSONArray -> for (i in 0 until root.length()) root.optJSONObject(i)?.optJSONObject("data")?.let { candidates += it }
            is JSONObject -> candidates += (root.optJSONObject("data") ?: root)
        }
        val data = candidates.firstOrNull { it.has("viewer") } ?: throw GeminiException("FORMAT", "no viewer")
        if (data.isNull("viewer")) throw GeminiException("SESSION", "viewer is null")
        val info = data.optJSONObject("viewer")?.optJSONObject("rpcs")?.optJSONObject("getUsageInfo")
            ?: throw GeminiException("FORMAT", "no usage info")
        val pools = info.optJSONArray("pools") ?: throw GeminiException("FORMAT", "no pools")
        val five = pool(pools, "GXU_FIVE_HOURLY")
        val week = pool(pools, "GXU_WEEKLY")
        if (five == null && week == null) throw GeminiException("FORMAT", "no windows")
        return GeminiUsage(five, week)
    }

    private fun pool(pools: JSONArray, type: String): Limit? {
        for (i in 0 until pools.length()) {
            val p = pools.optJSONObject(i) ?: continue
            if (!type.equals(p.optString("poolType"), ignoreCase = true)) continue
            val used = p.optDouble("percentageUsed", Double.NaN)
            if (used.isNaN() || used < 0.0) continue
            val reset = p.optJSONObject("gxu")?.optString("windowRefreshesAt")
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            // Google sends the used share as a fraction (0.42 means 42%).
            return Limit((used * 100.0).coerceIn(0.0, 100.0), reset)
        }
        return null
    }
}

/** Turns whatever was copied (a Cookie header, a "Copy as cURL" or a Cookie-Editor export) into one Cookie header. */
object GeminiCookies {
    private val sessionNames = setOf("__Secure-1PSID", "__Secure-3PSID", "SAPISID", "SID")

    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val pairs = LinkedHashMap<String, String>()
        val t = raw.trim()
        if (t.startsWith("[") || t.startsWith("{")) {
            runCatching {
                val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name")
                    val domain = o.optString("domain")
                    // An export can hold every site; only Google's cookies are kept.
                    if (name.isBlank() || (domain.isNotBlank() && !domain.contains("google", ignoreCase = true))) continue
                    pairs[name] = o.optString("value")
                }
            }
        }
        if (pairs.isEmpty()) {
            var text = t
            val at = text.indexOf("cookie:", ignoreCase = true)
            if (at >= 0) text = text.substring(at + "cookie:".length)
            for (part in text.split(';', '\n', '\r')) {
                val c = part.trim().trim('"', '\'')
                val eq = c.indexOf('=')
                if (eq <= 0) continue
                val name = c.substring(0, eq).trim()
                if (name.any { it.isWhitespace() }) continue
                pairs[name] = c.substring(eq + 1).trim().substringBefore(' ').trimEnd('"', '\'', '`', ',')
            }
        }
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** True when the cookies include a Google session cookie (these are the ones page scripts cannot see). */
    fun hasSession(cookie: String): Boolean =
        cookie.split(';').any { it.trim().substringBefore('=') in sessionNames }
}
