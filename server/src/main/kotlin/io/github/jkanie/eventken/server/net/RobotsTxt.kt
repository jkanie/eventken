package io.github.jkanie.eventken.server.net

/**
 * A robots.txt file, read as RFC 9309 describes. The group for the most specific
 * user-agent wins (here "eventken", else "*"). Inside it, the longest matching
 * rule decides, and Allow wins a tie. Paths may use * and $ wildcards.
 *
 * Rules and paths are compared in 1 form, as RFC 9309 section 2.2.2 asks: a
 * character outside ASCII becomes its UTF-8 octets, percent-encoded, and a
 * percent-encoded unreserved character (A-Z a-z 0-9 - . _ ~) is decoded. So
 * the rule /foo/bar/ツ matches /foo/bar/%E3%83%84, as the URL holds it, and the
 * rule /foo/bar/%62%61%7A matches /foo/bar/baz.
 */
class RobotsTxt private constructor(
    private val rules: List<Rule>,
) {
    private data class Rule(
        val allow: Boolean,
        val rawPattern: String,
    ) {
        val pattern: String = canonical(rawPattern)

        val regex: Regex =
            Regex(
                buildString {
                    append('^')
                    pattern.forEachIndexed { index, c ->
                        when {
                            c == '*' -> append(".*")
                            c == '$' && index == pattern.lastIndex -> append('$')
                            else -> append(Regex.escape(c.toString()))
                        }
                    }
                },
            )
    }

    /** [path] is the URL path plus query, such as /events?page=2. */
    fun allows(path: String): Boolean {
        if (path == "/robots.txt") return true
        val target = canonical(path)
        val best =
            rules
                .filter { it.regex.containsMatchIn(target) }
                .maxWithOrNull(compareBy<Rule> { it.pattern.length }.thenBy { it.allow })
        return best?.allow ?: true
    }

    companion object {
        /** Used when robots.txt does not exist (4xx): everything may be fetched. */
        val ALLOW_ALL = RobotsTxt(emptyList())

        /** Used when robots.txt cannot be read (5xx, network error): nothing may be fetched. */
        val DISALLOW_ALL = RobotsTxt(listOf(Rule(allow = false, rawPattern = "/")))

        private const val UNRESERVED = "-._~"

        /** [text] with non-ASCII characters percent-encoded and percent-encoded unreserved characters decoded. */
        internal fun canonical(text: String): String {
            if (text.none { it == '%' || it.code > 0x7F }) return text
            val out = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val hex = if (c == '%' && i + 2 < text.length) text.substring(i + 1, i + 3) else ""
                if (hex.length == 2 && hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
                    val octet = hex.toInt(16)
                    val ch = octet.toChar()
                    val unreserved = octet < 0x80 && (ch.isLetterOrDigit() || ch in UNRESERVED)
                    if (unreserved) {
                        out.append(ch)
                    } else {
                        out.append('%').append(hex.uppercase())
                    }
                    i += 3
                } else if (c.code > 0x7F) {
                    val end = if (Character.isHighSurrogate(c) && i + 1 < text.length) i + 2 else i + 1
                    val octets = text.substring(i, end).toByteArray(Charsets.UTF_8)
                    octets.forEach { out.append('%').append("%02X".format(it.toInt() and 0xFF)) }
                    i = end
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        /** RFC 9309 asks crawlers to read at least 500 KiB, and lets them ignore the rest. */
        const val MAX_BYTES = 500 * 1024

        fun parse(
            text: String,
            productToken: String,
        ): RobotsTxt {
            data class Group(
                val agents: MutableList<String> = mutableListOf(),
                val rules: MutableList<Rule> = mutableListOf(),
            )

            val groups = mutableListOf<Group>()
            var current: Group? = null
            var lastWasAgent = false
            // A byte order mark at the start would join the 1st key, so "User-agent" went unread.
            text.take(MAX_BYTES).removePrefix("\uFEFF").lineSequence().forEach { raw ->
                val line = raw.substringBefore('#').trim()
                val colon = line.indexOf(':')
                if (colon <= 0) return@forEach
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                when (key) {
                    "user-agent" -> {
                        // Consecutive user-agent lines share 1 group.
                        val group = current?.takeIf { lastWasAgent } ?: Group().also(groups::add)
                        group.agents += value.lowercase()
                        current = group
                        lastWasAgent = true
                    }

                    "allow", "disallow" -> {
                        lastWasAgent = false
                        // An empty Disallow means "nothing is disallowed", so it adds no rule.
                        if (value.isNotEmpty()) current?.rules?.add(Rule(allow = key == "allow", rawPattern = value))
                    }

                    else -> {
                        lastWasAgent = false
                    }
                }
            }
            val token = productToken.lowercase()
            val matching = groups.filter { group -> group.agents.any { it == token } }
            val chosen = matching.ifEmpty { groups.filter { "*" in it.agents } }
            return RobotsTxt(chosen.flatMap { it.rules })
        }
    }
}
