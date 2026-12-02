package app.claudelimit

import android.content.Context
import app.claudelimit.core.GeminiParser
import app.claudelimit.core.GeminiUsage
import kotlinx.coroutines.flow.MutableStateFlow

/** The last Gemini numbers and how the last attempt went. The session cookies are kept apart in [GemStore]. */
data class GemState(
    val body: String? = null,
    val fetchedAtMs: Long = 0L,
    /** null, "SESSION", "NETWORK" or "OTHER:details" */
    val error: String? = null,
    val signedIn: Boolean = false,
    val lastAttemptMs: Long = 0L,
) {
    fun usage(): GeminiUsage? = body?.let { runCatching { GeminiParser.parse(it) }.getOrNull() }
}

/** Gemini side of the app: the Google session cookies (app-private, never backed up) and the last numbers. */
object GemStore {
    private const val FILE = "gemini_session"
    private var inited = false

    val state = MutableStateFlow(GemState())

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized
    fun init(c: Context) {
        if (inited) return
        inited = true
        val p = sp(c)
        state.value = GemState(
            body = p.getString("body", null),
            fetchedAtMs = p.getLong("fetchedAt", 0L),
            error = p.getString("error", null),
            signedIn = p.getBoolean("signedIn", false),
            lastAttemptMs = p.getLong("lastAttempt", 0L),
        )
    }

    fun cookie(c: Context): String = sp(c).getString("cookie", "") ?: ""

    /** Saves a verified session together with its first numbers. */
    fun connect(c: Context, cookie: String, body: String) {
        val now = System.currentTimeMillis()
        sp(c).edit().putString("cookie", cookie).putString("body", body).putLong("fetchedAt", now)
            .putLong("lastAttempt", now).putBoolean("signedIn", true).remove("error").apply()
        state.value = GemState(body = body, fetchedAtMs = now, error = null, signedIn = true, lastAttemptMs = now)
    }

    fun saveUsage(c: Context, body: String) {
        val now = System.currentTimeMillis()
        sp(c).edit().putString("body", body).putLong("fetchedAt", now).putLong("lastAttempt", now).remove("error").apply()
        state.value = state.value.copy(body = body, fetchedAtMs = now, lastAttemptMs = now, error = null)
    }

    fun saveError(c: Context, error: String) {
        val now = System.currentTimeMillis()
        sp(c).edit().putString("error", error).putLong("lastAttempt", now).apply()
        state.value = state.value.copy(error = error, lastAttemptMs = now)
    }

    /** The session ended: the widget asks for a new sign-in. */
    fun sessionEnded(c: Context) {
        sp(c).edit().putBoolean("signedIn", false).remove("cookie").putString("error", "SESSION").apply()
        state.value = state.value.copy(signedIn = false, error = "SESSION")
    }

    fun signOut(c: Context) {
        sp(c).edit().clear().apply()
        state.value = GemState()
    }
}
