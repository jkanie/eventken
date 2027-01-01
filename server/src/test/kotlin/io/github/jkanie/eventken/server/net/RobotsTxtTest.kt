package io.github.jkanie.eventken.server.net

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RobotsTxtTest {
    private val text =
        """
        # Sample robots.txt
        User-agent: *
        Disallow: /private/
        Disallow: /*.pdf$

        User-agent: OtherBot
        User-agent: eventken
        Disallow: /calendar/
        Allow: /calendar/public.ics
        Disallow: /search?

        User-agent: GreedyBot
        Disallow: /
        """.trimIndent()

    private val robots = RobotsTxt.parse(text, "eventken")

    @Test
    fun theNamedGroupReplacesTheStarGroup() {
        assertTrue(robots.allows("/private/members.html"), "the * group does not apply when a group names eventken")
        assertFalse(robots.allows("/calendar/members.ics"))
    }

    @Test
    fun theLongestRuleWins() {
        assertTrue(robots.allows("/calendar/public.ics"))
    }

    @Test
    fun queryStringsCount() {
        assertTrue(robots.allows("/search"))
        assertFalse(robots.allows("/search?q=jazz"))
    }

    @Test
    fun matchingIsCaseInsensitiveForTheAgentOnly() {
        val upper = RobotsTxt.parse("User-agent: EVENTKEN\nDisallow: /Feeds/", "eventken")
        assertFalse(upper.allows("/Feeds/a.ics"))
        assertTrue(upper.allows("/feeds/a.ics"), "paths are case-sensitive")
    }

    @Test
    fun starGroupWildcardsAndEndAnchors() {
        val star = RobotsTxt.parse(text, "someotherbot")
        assertFalse(star.allows("/private/members.html"))
        assertFalse(star.allows("/files/plan.pdf"))
        assertTrue(star.allows("/files/plan.pdf.html"))
    }

    @Test
    fun allowTheTieAndEmptyDisallow() {
        assertTrue(RobotsTxt.parse("User-agent: *\nDisallow: /a\nAllow: /a", "eventken").allows("/a"))
        assertTrue(RobotsTxt.parse("User-agent: *\nDisallow:", "eventken").allows("/anything"))
    }

    @Test
    fun rulesAndPathsAreComparedPercentEncodedAsRfc9309Says() {
        // The examples of RFC 9309, section 2.2.2, Figure 4.
        val robots = RobotsTxt.parse("User-agent: *\nDisallow: /foo/bar/ツ\nDisallow: /a/%62%61%7A\nDisallow: /c/%7e", "eventken")
        assertFalse(robots.allows("/foo/bar/%E3%83%84"), "the URL holds the UTF-8 octets, percent-encoded")
        assertFalse(robots.allows("/foo/bar/%e3%83%84"), "hex digits in either case")
        assertFalse(robots.allows("/a/baz"), "%62%61%7A is baz")
        assertFalse(robots.allows("/a/%62az"))
        assertFalse(robots.allows("/c/~x"), "~ is unreserved")
        assertTrue(robots.allows("/foo/bar/x"))
        // A reserved character stays encoded: %2F is not a /.
        val slash = RobotsTxt.parse("User-agent: *\nDisallow: /a/b", "eventken")
        assertTrue(slash.allows("/a%2Fb"))
        assertFalse(slash.allows("/a/b"))
    }

    @Test
    fun aByteOrderMarkAtTheStartIsSkipped() {
        val robots = RobotsTxt.parse("\uFEFFUser-agent: *\nDisallow: /private/", "eventken")
        assertFalse(robots.allows("/private/feed.ics"))
    }

    @Test
    fun robotsTxtItselfIsAlwaysAllowed() {
        assertTrue(RobotsTxt.DISALLOW_ALL.allows("/robots.txt"))
        assertFalse(RobotsTxt.DISALLOW_ALL.allows("/feed.ics"))
        assertTrue(RobotsTxt.ALLOW_ALL.allows("/feed.ics"))
    }
}
