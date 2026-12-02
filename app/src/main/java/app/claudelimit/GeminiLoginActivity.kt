package app.claudelimit

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.claudelimit.core.GeminiCookies
import app.claudelimit.core.GeminiException
import app.claudelimit.core.GeminiParser
import app.claudelimit.net.FetchException
import app.claudelimit.net.FetchKind
import app.claudelimit.net.GeminiClient
import app.claudelimit.widget.Widgets
import app.claudelimit.work.RefreshWorker
import app.claudelimit.work.Ticker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Connects the Gemini widget to the person's Google account.
 *
 * Google refuses to sign in inside the page of another app, so the sign-in happens in a normal browser (Firefox,
 * which can run the Cookie-Editor add-on on a phone). The copied cookies are checked here and kept on this phone only.
 * The approach follows the open-source "Gemini Quota" app (MIT).
 */
class GeminiLoginActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        GemStore.init(this)
        Tx.ar = Store.settings.value.lang == "AR"
        val pad = (14 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        col.addView(TextView(this).apply {
            text = Tx.t(
                "جوجل بتمنع تسجيل الدخول جوه التطبيقات، فبنربط الحساب مرة واحدة من المتصفح Firefox.\n\n" +
                    "١) اضغط تحميل Firefox لو مش عندك، وافتحه.\n" +
                    "٢) اضغط افتح Gemini، وسجّل دخولك بحساب جوجل بتاعك.\n" +
                    "٣) في Firefox افتح القائمة، ثم الإضافات، وثبّت إضافة Cookie-Editor.\n" +
                    "٤) وإنت على صفحة gemini.google.com اضغط على Cookie-Editor، ثم Export، ثم Copy.\n" +
                    "٥) ارجع هنا واضغط لصق وربط.",
                "Google refuses sign-in inside other apps, so you connect once from the Firefox browser.\n\n" +
                    "1) Tap Get Firefox if you do not have it, then open it.\n" +
                    "2) Tap Open Gemini and sign in with your Google account.\n" +
                    "3) In Firefox open the menu, then Add-ons, and install Cookie-Editor.\n" +
                    "4) On the gemini.google.com page tap Cookie-Editor, then Export, then Copy.\n" +
                    "5) Come back here and tap Paste and connect.",
            )
            textSize = 15f
            setLineSpacing(0f, 1.2f)
        })
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }
        col.addView(button(Tx.t("تحميل Firefox", "Get Firefox")) { openStore() })
        col.addView(button(Tx.t("افتح Gemini", "Open Gemini")) { openGemini() })
        col.addView(button(Tx.t("لصق وربط", "Paste and connect")) { pasteAndConnect() })
        status = TextView(this).apply { textSize = 15f; setPadding(0, pad, 0, 0) }
        col.addView(status)
        val scroll = ScrollView(this).apply { addView(col) }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun openStore() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=org.mozilla.firefox")))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=org.mozilla.firefox")))
        }
    }

    private fun openGemini() {
        val uri = Uri.parse("https://gemini.google.com/usage")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("org.mozilla.firefox"))
        } catch (e: ActivityNotFoundException) {
            status.text = Tx.t("Firefox مش متثبت. اضغط تحميل Firefox الأول.", "Firefox is not installed. Tap Get Firefox first.")
        }
    }

    private fun pasteAndConnect() {
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
        val raw = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        val cookie = GeminiCookies.normalize(raw)
        if (cookie.isEmpty()) {
            status.text = Tx.t("مفيش حاجة منسوخة. انسخ الكوكيز من Cookie-Editor الأول.", "Nothing copied. Copy the cookies from Cookie-Editor first.")
            return
        }
        if (!GeminiCookies.hasSession(cookie)) {
            status.text = Tx.t(
                "الكوكيز دي ناقصة: مفيهاش كوكيز الدخول. انسخها من Cookie-Editor بزرار Export وإنت على صفحة gemini.google.com.",
                "These cookies are incomplete: the sign-in cookies are missing. Copy them with Export in Cookie-Editor while on gemini.google.com.",
            )
            return
        }
        status.text = Tx.t("بتحقق من الحساب...", "Checking the account...")
        job?.cancel()
        job = scope.launch {
            val problem = try {
                val body = GeminiClient.fetch(cookie)
                GeminiParser.parse(body)
                GemStore.connect(applicationContext, cookie, body)
                null
            } catch (e: GeminiException) {
                if (e.kind == "SESSION") Tx.t("جوجل مش شايفة إنك مسجّل دخول. سجّل في Firefox وانسخ الكوكيز تاني.", "Google does not see you signed in. Sign in in Firefox and copy the cookies again.")
                else Tx.t("جوجل غيّرت شكل الصفحة، فمقدرتش أقرأ الأرقام.", "Google changed the page, so the numbers could not be read.")
            } catch (e: FetchException) {
                if (e.kind == FetchKind.SESSION) Tx.t("الكوكيز دي مش مقبولة. سجّل دخول في Firefox وانسخها تاني.", "These cookies were not accepted. Sign in in Firefox and copy them again.")
                else Tx.t("مفيش اتصال بالنت أو جوجل مردتش. جرّب تاني.", "No connection, or Google did not answer. Try again.")
            }
            if (problem != null) {
                status.text = problem
                return@launch
            }
            Widgets.updateAll(applicationContext)
            Ticker.apply(applicationContext, Store.settings.value.refreshMinutes)
            RefreshWorker.refreshNow(applicationContext)
            setResult(RESULT_OK)
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
