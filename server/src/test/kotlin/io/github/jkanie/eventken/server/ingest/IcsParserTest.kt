package io.github.jkanie.eventken.server.ingest

import io.github.jkanie.eventken.server.support.FixedClock
import io.github.jkanie.eventken.server.support.Fixtures
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class IcsParserTest {
    // The sample feeds hold July 2027 events. Recurring events expand from this day for 12 months.
    private val parser = IcsParser(clock = FixedClock(Instant.parse("2027-07-01T00:00:00Z")))
    private val arts by lazy { parser.parse(Fixtures.text("feeds/lantern-hill-arts.ics")).associateBy { it.externalId } }

    @Test
    fun readsEveryEventOfTheSampleFeed() {
        // 4 events plus Pottery Basics, a weekly class with COUNT=4.
        assertEquals(8, arts.size)
        assertEquals(3, parser.parse(Fixtures.text("feeds/saltwater-running-club.ics")).size)
    }

    @Test
    fun tzidTimesUnfoldedTextAndEscapes() {
        val concert = arts.getValue("harbour-lights-2027@lantern-hill.example")
        assertEquals("Harbour Lights Summer Concert", concert.title)
        // 19:30 PDT is 02:30 UTC the next day.
        assertEquals(Instant.parse("2027-07-11T02:30:00Z"), concert.startsAt)
        assertEquals(Instant.parse("2027-07-11T04:30:00Z"), concert.endsAt)
        assertEquals("America/Vancouver", concert.timeZone)
        assertEquals(
            "An evening of brass and strings on the harbour steps. Bring a blanket, the steps are cold after sunset.\nAll ages. Free entry.",
            concert.description,
        )
        assertEquals("Harbourside Hall, 100 Wharf Lane", concert.venue)
        assertEquals(48.4235, concert.latitude)
        assertEquals(-123.37, concert.longitude)
        assertEquals(listOf("music", "outdoor"), concert.categories)
        assertEquals("https://lantern-hill.example/events/harbour-lights", concert.url)
    }

    @Test
    fun keepsTheOrganiserNameButNoAddressesOrAttendees() {
        val concert = arts.getValue("harbour-lights-2027@lantern-hill.example")
        assertEquals("Lantern Hill Arts Collective", concert.organiser)
        val stored = concert.toJson()
        assertFalse("@" in stored.replace("@lantern-hill.example", ""), stored)
        assertFalse("attendee" in stored.lowercase())
        assertFalse("mailto" in stored)
    }

    @Test
    fun allDayDatesEndAtTheExclusiveDtend() {
        val open = arts.getValue("open-studio-2027@lantern-hill.example")
        assertTrue(open.allDay)
        assertEquals(Instant.parse("2027-07-17T07:00:00Z"), open.startsAt)
        assertEquals(Instant.parse("2027-07-18T07:00:00Z"), open.endsAt)
    }

    @Test
    fun aDayIsACalendarDayInTheEventsZoneAroundAChangeOfDaylightTime() {
        val events =
            parser
                .parse(
                    """
                    BEGIN:VCALENDAR
                    X-WR-TIMEZONE:America/Los_Angeles
                    BEGIN:VEVENT
                    UID:fall-back
                    SUMMARY:Fall back fair
                    DTSTART;VALUE=DATE:20271107
                    END:VEVENT
                    BEGIN:VEVENT
                    UID:spring
                    SUMMARY:Spring fair
                    DTSTART;VALUE=DATE:20270314
                    END:VEVENT
                    BEGIN:VEVENT
                    UID:workshop
                    SUMMARY:Overnight workshop
                    DTSTART;TZID=America/Los_Angeles:20271106T100000
                    DURATION:P1DT2H
                    END:VEVENT
                    END:VCALENDAR
                    """.trimIndent().replace("\n", "\r\n"),
                ).associateBy { it.externalId }
        // A date with no DTEND ends at the start of the next day: 25 hours after a day that starts in daylight time and
        // ends in standard time, 23 hours after 14 March. 24 hours gave 23:00 on 7 November and 01:00 on 15 March.
        assertEquals(Instant.parse("2027-11-08T08:00:00Z"), events.getValue("fall-back").endsAt)
        assertEquals(Instant.parse("2027-03-15T07:00:00Z"), events.getValue("spring").endsAt)
        // P1D is the same time on the next calendar day (RFC 5545 section 3.3.6), and T2H is 2 exact hours: 10:00 PDT
        // on the 6th plus 1 day is 10:00 PST on the 7th, plus 2 hours is 12:00 PST, 20:00 UTC.
        assertEquals(Instant.parse("2027-11-06T17:00:00Z"), events.getValue("workshop").startsAt)
        assertEquals(Instant.parse("2027-11-07T20:00:00Z"), events.getValue("workshop").endsAt)
    }

    @Test
    fun cancelledStatus() {
        assertTrue(arts.getValue("poetry-lantern-2027@lantern-hill.example").cancelled)
        assertFalse(arts.getValue("open-studio-2027@lantern-hill.example").cancelled)
    }

    @Test
    fun floatingTimesUseTheCalendarZoneAndDurationGivesTheEnd() {
        val jazz = arts.getValue("jazz-park-2027@lantern-hill.example")
        assertEquals(Instant.parse("2027-07-25T01:00:00Z"), jazz.startsAt)
        assertEquals(Instant.parse("2027-07-25T03:00:00Z"), jazz.endsAt)
        assertNull(jazz.description, "the VALARM description must not leak into the event")
    }

    @Test
    fun aWeeklyClassGivesAnEventPerWeek() {
        val pottery = arts.values.filter { it.externalId.startsWith("pottery-basics-2027@lantern-hill.example#") }
        // Tuesdays 18:00 to 20:00 in Vancouver (PDT) are 01:00 to 03:00 UTC on Wednesdays.
        assertEquals(
            listOf("20270707T010000Z", "20270714T010000Z", "20270721T010000Z", "20270728T010000Z"),
            pottery.map { it.externalId.substringAfter('#') },
        )
        assertEquals(
            listOf("2027-07-07T03:00:00Z", "2027-07-14T03:00:00Z", "2027-07-21T03:00:00Z", "2027-07-28T03:00:00Z"),
            pottery.map { it.endsAt.toString() },
        )
        assertTrue(pottery.all { it.title == "Pottery Basics, Week 1" && it.categories == listOf("arts", "learning") })
    }

    @Test
    fun utcTimesAndEscapedSemicolons() {
        val running = parser.parse(Fixtures.text("feeds/saltwater-running-club.ics")).associateBy { it.title }
        assertEquals(Instant.parse("2027-07-18T15:00:00Z"), running.getValue("Saltwater 10K").startsAt)
        assertEquals("8 km on forest trails; headlamps after 20:30.", running.getValue("Sunset Trail Run").description)
        assertEquals("Saltwater Running Club", running.getValue("Saltwater 10K").organiser)
    }

    @Test
    fun parsesQuotedParametersWithColons() {
        val property = IcsParser.parseLine("ORGANIZER;CN=\"Club: Tides; East\";ROLE=CHAIR:mailto:x@example.org")!!
        assertEquals("ORGANIZER", property.name)
        assertEquals(mapOf("CN" to "Club: Tides; East", "ROLE" to "CHAIR"), property.params)
        assertEquals("mailto:x@example.org", property.value)
    }

    @Test
    fun unfoldsTabsAndLoneLineFeeds() {
        assertEquals(listOf("SUMMARY:Long title", "UID:1"), IcsParser.unfold("SUMMARY:Long\n\t title\nUID:1\n"))
    }

    @Test
    fun recurrenceIdKeepsChangedInstancesApart() {
        val text =
            """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:weekly@example.org
            DTSTART:20270701T180000Z
            SUMMARY:Weekly Swim
            END:VEVENT
            BEGIN:VEVENT
            UID:weekly@example.org
            RECURRENCE-ID:20270708T180000Z
            DTSTART:20270708T190000Z
            SUMMARY:Weekly Swim (moved)
            END:VEVENT
            END:VCALENDAR
            """.trimIndent()
        assertEquals(
            listOf("weekly@example.org", "weekly@example.org#20270708T180000Z"),
            parser.parse(text).map { it.externalId },
        )
    }

    @Test
    fun eventsWithoutUidGetAStableId() {
        val text = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nDTSTART:20270701T180000Z\nSUMMARY:No Id\nEND:VEVENT\nEND:VCALENDAR\n"
        val first = parser.parse(text).single().externalId
        assertTrue(first.startsWith("generated:"))
        assertEquals(first, parser.parse(text).single().externalId)
    }

    @Test
    fun skipsEventsWithoutStartOrTitleAndRefusesOtherFiles() {
        val text = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:No start\nEND:VEVENT\nBEGIN:VEVENT\nDTSTART:20270701\nEND:VEVENT\nEND:VCALENDAR"
        assertEquals(0, parser.parse(text).size)
        assertFailsWith<FeedParseException> { parser.parse("<html>not a calendar</html>") }
    }

    @Test
    fun refusesAFeedPastTheEventLimitWithoutExpandingAllOfIt() {
        // 5 MB of daily events: some 52,000 VEVENTs, each with up to 400 occurrences. Expanded in full, this ran out of
        // memory. The parser stops at the limit.
        val feed = StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n")
        var count = 0
        while (feed.length < 5 * 1024 * 1024 - 200) {
            count++
            feed.append(
                "BEGIN:VEVENT\r\nUID:e$count@x\r\nDTSTART:20270701T100000Z\r\nRRULE:FREQ=DAILY\r\nSUMMARY:E$count\r\nEND:VEVENT\r\n",
            )
        }
        feed.append("END:VCALENDAR\r\n")
        val error = assertFailsWith<FeedParseException> { parser.parse(feed.toString()) }
        assertEquals("Feed has more than ${IngestService.MAX_EVENTS_PER_FEED} events.", error.message)
    }

    @Test
    fun takesAFeedAtTheEventLimit() {
        val small = IcsParser(clock = FixedClock(Instant.parse("2027-07-01T00:00:00Z")), maxEvents = 10)
        val events = (1..10).joinToString("") { "BEGIN:VEVENT\r\nUID:e$it@x\r\nDTSTART:20270701T100000Z\r\nSUMMARY:E$it\r\nEND:VEVENT\r\n" }
        assertEquals(10, small.parse("BEGIN:VCALENDAR\r\n${events}END:VCALENDAR\r\n").size)
        val more = events + "BEGIN:VEVENT\r\nUID:e11@x\r\nDTSTART:20270701T100000Z\r\nSUMMARY:E11\r\nEND:VEVENT\r\n"
        assertFailsWith<FeedParseException> { small.parse("BEGIN:VCALENDAR\r\n${more}END:VCALENDAR\r\n") }
    }
}
