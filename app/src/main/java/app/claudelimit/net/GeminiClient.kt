package app.claudelimit.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Reads the numbers of gemini.google.com/usage with the person's Google session cookies.
 * It asks the same query the usage page asks (idea and query shape from the MIT "Gemini Quota" app).
 */
object GeminiClient {
    private const val PATH = "https://gemini.google.com/_/BardChatUi/graphql/schemas/GEMINI_WEB_GRAPHQL/executeQuery"
    private const val SIGNATURE = "2/dWbCvkVB0X16r9NPnxifeOAAqdCqMf0xeWvau9yPy7g="
    private const val VARIABLES =
        """{"g1Request":{"entrypoints":["GEMINI_USAGE_SETTINGS_UPGRADE_BANNER"]},"workspaceRequest":{"recommendationsForSurfaceRequests":[]}}"""
    private const val UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

    /** Returns the raw answer. Throws [FetchException]: SESSION when Google wants a sign-in, NETWORK when it could not be reached. */
    suspend fun fetch(cookie: String): String = withContext(Dispatchers.IO) {
        if (cookie.isBlank()) throw FetchException(FetchKind.SESSION, "no cookie")
        val q = "?query_signature=" + URLEncoder.encode(SIGNATURE, "UTF-8") + "&variables=" + URLEncoder.encode(VARIABLES, "UTF-8")
        val c = URL(PATH + q).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "GET"
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("Cookie", cookie)
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            c.setRequestProperty("Referer", "https://gemini.google.com/usage")
            c.setRequestProperty("User-Agent", UA)
            val code = c.responseCode
            when {
                code in 300..399 || code == 401 || code == 403 -> throw FetchException(FetchKind.SESSION, "http $code")
                code == 429 -> throw FetchException(FetchKind.NETWORK, "rate limited")
                code !in 200..299 -> throw FetchException(FetchKind.OTHER, "http $code")
            }
            c.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw FetchException(FetchKind.NETWORK, e.javaClass.simpleName)
        } finally {
            c.disconnect()
        }
    }
}
