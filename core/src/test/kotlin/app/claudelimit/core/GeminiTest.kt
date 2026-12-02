package app.claudelimit.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GeminiTest {
    private val ok = """[{"data":{"viewer":{"rpcs":{"getUsageInfo":{"subscriptionTier":"TIER1","pools":[
      {"poolType":"GXU_FIVE_HOURLY","percentageUsed":0.42,"gxu":{"windowRefreshesAt":"2026-10-22T23:00:00Z"}},
      {"poolType":"GXU_WEEKLY","percentageUsed":0.1,"gxu":{"windowRefreshesAt":"2026-10-27T10:00:00Z"}}]}}}}}]"""

    @Test fun readsBothWindows() {
        val u = GeminiParser.parse(ok)
        assertEquals(42.0, u.fiveHour!!.usedPercent, 0.001)
        assertEquals(10.0, u.weekly!!.usedPercent, 0.001)
        assertEquals(1_792_710_000_000L, u.fiveHour!!.resetsAtMs)
    }

    @Test fun signInPageMeansSessionEnded() {
        try { GeminiParser.parse("<html>sign in</html>"); fail() } catch (e: GeminiException) { assertEquals("SESSION", e.kind) }
        try { GeminiParser.parse("""[{"data":{"viewer":null}}]"""); fail() } catch (e: GeminiException) { assertEquals("SESSION", e.kind) }
    }

    @Test fun unknownShapeIsReportedAsFormat() {
        try { GeminiParser.parse("""[{"data":{"viewer":{"rpcs":{}}}}]"""); fail() } catch (e: GeminiException) { assertEquals("FORMAT", e.kind) }
    }

    @Test fun cookieHeaderAndCurlAndJson() {
        val header = GeminiCookies.normalize("Cookie: SID=aaa; __Secure-1PSID=bbb; NID=ccc")
        assertEquals("SID=aaa; __Secure-1PSID=bbb; NID=ccc", header)
        assertTrue(GeminiCookies.hasSession(header))
        val curl = GeminiCookies.normalize("curl 'https://gemini.google.com/usage' -H 'cookie: SID=aaa; HSID=ddd' -H 'accept: */*'")
        assertTrue(curl.startsWith("SID=aaa"))
        val json = GeminiCookies.normalize("""[{"name":"SID","value":"x","domain":".google.com"},{"name":"other","value":"y","domain":"example.com"}]""")
        assertEquals("SID=x", json)
    }

    @Test fun expectedUseCountsFromWindowStart() {
        val now = 1_000_000_000_000L
        val half = Limit(10.0, now + PaceCalc.SESSION_MS / 2)
        assertEquals(50.0, PaceCalc.expected(half, now, PaceCalc.SESSION_MS)!!, 0.001)
        assertEquals(25.0, PaceCalc.expected(Limit(0.0, now + PaceCalc.WEEK_MS * 3 / 4), now, PaceCalc.WEEK_MS)!!, 0.001)
        assertEquals(null, PaceCalc.expected(Limit(0.0, now - 1), now, PaceCalc.WEEK_MS))
        assertEquals(null, PaceCalc.expected(Limit(0.0, null), now, PaceCalc.WEEK_MS))
    }

    @Test fun pageScriptCookiesAreNotEnough() {
        assertFalse(GeminiCookies.hasSession(GeminiCookies.normalize("NID=1; _ga=2")))
    }
}
