package io.github.bayang.jelu.service

import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dao.ReadingEventType.DROPPED
import io.github.bayang.jelu.dao.ReadingEventType.FINISHED
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.MonthStatsDto
import io.github.bayang.jelu.dto.ReadingEventStatsDto
import io.github.bayang.jelu.dto.UserBookWithoutEventsDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.dto.YearStatsDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

// the /stats computation without Spring or a database
class ReadingStatsTest {
    private val a = UUID.randomUUID()
    private val b = UUID.randomUUID()
    private val c = UUID.randomUUID()
    private val user =
        UserDto(id = UUID.randomUUID(), creationDate = null, login = "u", password = null, modificationDate = null, admin = false)

    @Test
    fun yearCountsFinishedDroppedPagesAndPriceOncePerBookPerYear() {
        val events =
            listOf(
                event(FINISHED, "2024-06-15", a, 1000, 100),
                event(FINISHED, "2025-02-10", a, 1000, 100),
                event(FINISHED, "2025-08-20", a, 1000, 100),
                event(DROPPED, "2025-04-01", b, 500, 200),
            )
        assertEquals(
            listOf(
                YearStatsDto(dropped = 0, finished = 1, year = 2024, pageCount = 100, price = 10.0),
                YearStatsDto(dropped = 1, finished = 2, year = 2025, pageCount = 200, price = 10.0),
            ),
            ReadingStats.byYear(events),
        )
    }

    @Test
    fun monthKeepsOnlyTheRequestedYearSortedByMonth() {
        val events =
            listOf(
                event(DROPPED, "2025-04-01", b, 500, 200),
                event(FINISHED, "2025-02-10", a, 1000, 100),
                event(FINISHED, "2024-06-15", a, 1000, 100),
                event(FINISHED, "2025-02-20", c, 300, 50),
            )
        assertEquals(
            listOf(
                MonthStatsDto(dropped = 0, finished = 2, year = 2025, month = 2, pageCount = 150, price = 13.0),
                MonthStatsDto(dropped = 1, finished = 0, year = 2025, month = 4, pageCount = 0, price = 0.0),
            ),
            ReadingStats.byMonth(2025, events),
        )
    }

    // upstream #296: an open reading edited to finished without a date has no end date (D4: skipped)
    @Test
    fun undatedEventsAreSkipped() {
        val events = listOf(event(FINISHED, "2025-02-10", a, 1000, 100), event(FINISHED, null, b, 500, 200))
        assertEquals(
            listOf(YearStatsDto(dropped = 0, finished = 1, year = 2025, pageCount = 100, price = 10.0)),
            ReadingStats.byYear(events),
        )
        assertEquals(listOf(2 to 10.0), ReadingStats.byMonth(2025, events).map { it.month to it.price })
    }

    // a re-read later in the same year adds no price; the months add up to the yearly figure
    @Test
    fun monthCountsPriceOncePerBookPerYear() {
        val events = listOf(event(FINISHED, "2025-01-15", a, 1000, 100), event(FINISHED, "2025-03-10", a, 1000, 100))
        assertEquals(listOf(1 to 10.0, 3 to 0.0), ReadingStats.byMonth(2025, events).map { it.month to it.price })
        assertEquals(10.0, ReadingStats.byYear(events).single().price)
    }

    @Test
    fun monthPriceIsNotForgottenWhenAnotherBookOpensAMonth() {
        val events =
            listOf(
                event(FINISHED, "2025-01-15", a, 1000, 100),
                event(FINISHED, "2025-03-01", b, 500, 200),
                event(FINISHED, "2025-03-20", a, 1000, 100),
            )
        assertEquals(listOf(1 to 10.0, 3 to 5.0), ReadingStats.byMonth(2025, events).map { it.month to it.price })
    }

    // D1: the price lands in the earliest month the book was finished that year, whatever order the events come in
    @Test
    fun monthPriceGoesToTheEarliestFinish() {
        val events = listOf(event(FINISHED, "2025-03-10", a, 1000, 100), event(FINISHED, "2025-01-15", a, 1000, 100))
        assertEquals(listOf(1 to 10.0, 3 to 0.0), ReadingStats.byMonth(2025, events).map { it.month to it.price })
    }

    @Test
    fun missingPriceAndPageCountCountAsZero() {
        val events = listOf(event(FINISHED, "2025-02-10", a, null, null))
        assertEquals(
            listOf(YearStatsDto(dropped = 0, finished = 1, year = 2025, pageCount = 0, price = 0.0)),
            ReadingStats.byYear(events),
        )
    }

    private fun event(
        type: ReadingEventType,
        endDate: String?,
        userBookId: UUID,
        priceInCents: Long?,
        pageCount: Int?,
    ): ReadingEventStatsDto =
        ReadingEventStatsDto(
            id = UUID.randomUUID(),
            creationDate = null,
            modificationDate = null,
            eventType = type,
            priceInCents = priceInCents,
            startDate = null,
            userBook =
                UserBookWithoutEventsDto(
                    id = userBookId,
                    creationDate = null,
                    modificationDate = null,
                    user = user,
                    book = book(pageCount),
                    personalNotes = null,
                    owned = null,
                    toRead = null,
                    percentRead = null,
                    currentPageNumber = null,
                    borrowed = null,
                    price = null,
                ),
            endDate = endDate?.let { OffsetDateTime.parse("${it}T12:00:00Z") },
        )

    private fun book(pageCount: Int?) =
        BookDto(
            id = null,
            creationDate = null,
            title = "t",
            isbn10 = null,
            isbn13 = null,
            summary = null,
            publisher = null,
            pageCount = pageCount,
            publishedDate = null,
            image = null,
            modificationDate = null,
            authors = null,
            translators = null,
            narrators = null,
            tags = null,
            series = null,
            googleId = null,
            amazonId = null,
            goodreadsId = null,
            librarythingId = null,
            isfdbId = null,
            openlibraryId = null,
            noosfereId = null,
            inventaireId = null,
            language = null,
            userBookId = null,
            userbook = null,
            originalTitle = null,
        )
}
