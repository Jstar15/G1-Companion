package com.jstar.g1companion.transcribe

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The key-free HTML fallback: parse real result markup into a usable snippet block. */
class WebFactSearchHtmlTest {

    private val page = """
        <div class="result results_links">
          <h2><a class="result__a" href="#">Premier League table and results</a></h2>
          <a class="result__snippet" href="#">Arsenal stay top of the Premier League after a 2-1 win over Chelsea.</a>
        </div>
        <div class="result results_links">
          <h2><a class="result__a" href="#">Live football scores</a></h2>
          <a class="result__snippet" href="#">Saturday 3pm kick-offs: <b>Liverpool</b> 2 - 0 Everton.</a>
        </div>
    """.trimIndent()

    @Test
    fun `parses titles and snippets into one block`() {
        val out = WebFactSearchProtocol.parseDuckDuckGoHtml(page)
        assertTrue("expected a snippet block, got $out", out != null && out.contains("Premier League table and results"))
        assertTrue(out!!.contains("Arsenal stay top"))
        assertTrue(out.contains("Liverpool"))
        // Tags are stripped so the model sees plain text.
        assertTrue(!out.contains("<b>"))
    }

    @Test
    fun `empty or unparseable pages return null so the caller can fall through`() {
        assertNull(WebFactSearchProtocol.parseDuckDuckGoHtml(""))
        assertNull(WebFactSearchProtocol.parseDuckDuckGoHtml("<html><body>no results</body></html>"))
    }

    @Test
    fun `brave result pages flatten to scores without page chrome`() {
        val page = """
            <html><head><script>var x = "ignore me";</script><style>.a{}</style></head><body>
            <div>premier league live scores - Brave Search</div>
            <nav>Ask All Images News Videos Maps Goggles</nav>
            <div>Premier League 2026 season Arsenal 4 Bournemouth 1 today Full time</div>
            </body></html>
        """.trimIndent()
        val out = WebFactSearchProtocol.extractReadableText(page)
        assertTrue("expected scores, got $out", out != null && out.contains("Arsenal 4 Bournemouth 1"))
        assertTrue(!out!!.contains("ignore me"))
        assertTrue(!out.contains("Goggles"))
    }
}
