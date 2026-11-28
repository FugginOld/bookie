package io.github.bayang.jelu.service

import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dto.MonthStatsCentsDto
import io.github.bayang.jelu.dto.MonthStatsDto
import io.github.bayang.jelu.dto.ReadingEventStatsDto
import io.github.bayang.jelu.dto.YearStatsCentsDto
import io.github.bayang.jelu.dto.YearStatsDto
import java.time.OffsetDateTime
import java.util.UUID

// the /stats computation, kept free of Spring and the database so it can be unit tested
object ReadingStats {
    fun byYear(events: List<ReadingEventStatsDto>): List<YearStatsDto> =
        tally(events, OffsetDateTime::getYear) { year, dropped, finished, pages, cents ->
            YearStatsCentsDto(dropped, finished, year, pages, cents).toYearStatsDto()
        }

    fun byMonth(
        year: Int,
        events: List<ReadingEventStatsDto>,
    ): List<MonthStatsDto> =
        tally(events.filter { it.endDate?.year == year }, OffsetDateTime::getMonthValue) { month, dropped, finished, pages, cents ->
            MonthStatsCentsDto(dropped, finished, year, month, pages, cents).toMonthStatsDto()
        }

    // undated events are skipped; keys are walked in ascending order, so a book's price lands on its earliest finish of the year
    private fun <T> tally(
        events: List<ReadingEventStatsDto>,
        key: (OffsetDateTime) -> Int,
        row: (key: Int, dropped: Int, finished: Int, pageCount: Int, priceInCents: Long) -> T,
    ): List<T> {
        val priced = mutableSetOf<Pair<Int, UUID>>()
        return events
            .filter { it.endDate != null }
            .groupBy { key(it.endDate!!) }
            .toSortedMap()
            .map { (k, group) ->
                val finished = group.filter { it.eventType == ReadingEventType.FINISHED }
                row(
                    k,
                    group.count { it.eventType == ReadingEventType.DROPPED },
                    finished.size,
                    finished.sumOf { it.userBook.book.pageCount ?: 0 },
                    finished.sumOf {
                        val id = it.userBook.id
                        if (id != null && priced.add(it.endDate!!.year to id)) it.priceInCents ?: 0L else 0L
                    },
                )
            }
    }
}
