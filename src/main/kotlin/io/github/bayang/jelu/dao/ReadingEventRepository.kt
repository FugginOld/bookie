package io.github.bayang.jelu.dao

import io.github.bayang.jelu.dto.CreateReadingEventDto
import io.github.bayang.jelu.dto.UpdateReadingEventDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.errors.JeluException
import io.github.bayang.jelu.utils.nowDateTime
import io.github.bayang.jelu.utils.nowInstant
import io.github.bayang.jelu.utils.offset
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.javatime.year
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Repository
class ReadingEventRepository {
    fun findAll(
        eventTypes: List<ReadingEventType>?,
        userId: UUID?,
        bookId: UUID?,
        startedAfter: LocalDate?,
        startedBefore: LocalDate?,
        endedAfter: LocalDate?,
        endedBefore: LocalDate?,
        pageable: Pageable,
    ): Page<ReadingEvent> {
        val query =
            ReadingEventTable
                .join(UserBookTable, JoinType.LEFT)
                .selectAll()
        if (eventTypes != null && eventTypes.isNotEmpty()) {
            query.andWhere { ReadingEventTable.eventType inList eventTypes }
        }
        if (userId != null) {
            query.andWhere { UserBookTable.user eq userId }
        }
        if (bookId != null) {
            query.andWhere { UserBookTable.book eq bookId }
        }
        if (endedBefore != null) {
            val instant = OffsetDateTime.of(endedBefore, LocalTime.MAX, offset())
            query.andWhere { ReadingEventTable.endDate lessEq instant }
        }
        if (endedAfter != null) {
            val instant = OffsetDateTime.of(endedAfter, LocalTime.MIN, offset())
            query.andWhere { ReadingEventTable.endDate greaterEq instant }
        }
        if (startedBefore != null) {
            val instant = OffsetDateTime.of(startedBefore, LocalTime.MAX, offset())
            query.andWhere { ReadingEventTable.startDate lessEq instant }
        }
        if (startedAfter != null) {
            val instant = OffsetDateTime.of(startedAfter, LocalTime.MIN, offset())
            query.andWhere { ReadingEventTable.startDate greaterEq instant }
        }
        val total = query.count()
        query.limit(pageable.pageSize)
        query.offset(pageable.offset)
        val orders: Array<Pair<Expression<*>, SortOrder>> =
            parseSorts(pageable.sort, Pair(ReadingEventTable.modificationDate, SortOrder.DESC_NULLS_LAST), ReadingEventTable)
        query.orderBy(*orders)
        return PageImpl(
            ReadingEvent.wrapRows(query).toList(),
            pageable,
            total,
        )
    }

    fun findYears(
        eventTypes: List<ReadingEventType>?,
        userId: UUID?,
        bookId: UUID?,
    ): List<Int> {
        val query =
            ReadingEventTable
                .join(UserBookTable, JoinType.LEFT)
                .select(ReadingEventTable.endDate.year())
        if (eventTypes != null && eventTypes.isNotEmpty()) {
            query.andWhere { ReadingEventTable.eventType inList eventTypes }
        }
        if (userId != null) {
            query.andWhere { UserBookTable.user eq userId }
        }
        if (bookId != null) {
            query.andWhere { UserBookTable.book eq bookId }
        }
        query.andWhere { ReadingEventTable.endDate.isNotNull() }
        query.withDistinct(true)
        return query.map { resultRow -> resultRow[ReadingEventTable.endDate.year()] }.toList()
    }

    fun save(
        createReadingEventDto: CreateReadingEventDto,
        targetUser: UserDto,
    ): ReadingEvent {
        if (createReadingEventDto.bookId == null) {
            throw JeluException("Missing bookId to create reading event")
        }
        val foundBook: Book = Book[createReadingEventDto.bookId]
        return save(createReadingEventDto, foundBook, targetUser)
    }

    fun save(
        createReadingEventDto: CreateReadingEventDto,
        book: Book,
        targetUser: UserDto,
    ): ReadingEvent {
        var found: UserBook? =
            UserBook.find { UserBookTable.user eq targetUser.id and (UserBookTable.book.eq(book.id)) }.firstOrNull()
        val instant: Instant = nowInstant()
        if (found == null) {
            found =
                UserBook.new {
                    this.creationDate = instant
                    this.user = User[targetUser.id!!]
                    this.book = book
                }
        }
        found.modificationDate = instant
        return save(found, createReadingEventDto)
    }

    fun save(
        userBook: UserBook,
        createReadingEventDto: CreateReadingEventDto,
    ): ReadingEvent {
        if (createReadingEventDto.startDate != null &&
            createReadingEventDto.eventDate != null &&
            createReadingEventDto.eventDate.isBefore(createReadingEventDto.startDate)
        ) {
            throw JeluException("start date cannot be after event date")
        }
        // the newest open reading this event can close, any older one stays open
        val openReading: ReadingEvent? =
            latest(
                userBook.readingEvents.filter {
                    it.eventType == ReadingEventType.CURRENTLY_READING &&
                        (createReadingEventDto.eventDate == null || createReadingEventDto.eventDate.isAfter(it.startDate))
                },
            )
        val instant = nowDateTime()
        // "currently reading" does not revive an open reading that a later event has overtaken, future dates do not count
        val startsOver =
            createReadingEventDto.eventType == ReadingEventType.CURRENTLY_READING &&
                openReading != null &&
                userBook.readingEvents.any {
                    it.eventType != ReadingEventType.CURRENTLY_READING &&
                        it.lastEventDate.isAfter(openReading.startDate) &&
                        !it.lastEventDate.isAfter(instant)
                }
        val alreadyReadingEvent: ReadingEvent? = openReading.takeUnless { startsOver }

        if (alreadyReadingEvent != null) {
            if (createReadingEventDto.eventDate == null || createReadingEventDto.eventDate.isAfter(alreadyReadingEvent.startDate)) {
                logger.debug {
                    "found ${userBook.readingEvents.count()} older events in CURRENTLY_READING state for book ${userBook.book.id}"
                }
                alreadyReadingEvent.eventType = createReadingEventDto.eventType
                alreadyReadingEvent.modificationDate = instant
                if (createReadingEventDto.eventType != ReadingEventType.CURRENTLY_READING) {
                    alreadyReadingEvent.endDate = createReadingEventDto.eventDate ?: instant
                }
                // if we  mark book as read, remove to-read flag from the userbook
                if (alreadyReadingEvent.userBook.toRead == true) {
                    alreadyReadingEvent.userBook.toRead = null
                }
                if (refreshLastReadingEvent(userBook)?.id == alreadyReadingEvent.id) {
                    synchronizeReadingProgress(createReadingEventDto, userBook)
                }
                return alreadyReadingEvent
            }
            // FIXME else : alreadyReadingEvent is not null and createReadingEventDto.eventDate is before an already existing CURRENTLY_READING EVENT
            // this could create CURRENTLY_READING events in the past
            // should we allow this ? Let's wait and see for the moment, user can edit events in bookdetail page
        }
        val startDate = computeStartDate(createReadingEventDto, instant)
        val endDate = computeEndDate(createReadingEventDto, instant)
        val created =
            ReadingEvent.new {
                this.creationDate = instant
                this.startDate = startDate
                this.endDate = endDate
                this.modificationDate = instant
                this.eventType = createReadingEventDto.eventType
                this.userBook = userBook
            }
        val last =
            refreshLastReadingEvent(
                userBook,
                userBook.readingEvents
                    .toList()
                    .plus(created)
                    .distinctBy { it.id },
            )
        // progress follows only the event that is now the latest, so back-filling an old read leaves it alone
        if (last?.id == created.id) {
            synchronizeReadingProgress(createReadingEventDto, userBook)
        }
        return created
    }

    private fun synchronizeReadingProgress(
        createReadingEventDto: CreateReadingEventDto,
        userBook: UserBook,
    ) {
        if (createReadingEventDto.eventType == ReadingEventType.CURRENTLY_READING) {
            // we start a book, for the first time or it is a re-read
            // set the progress to zero
            userBook.percentRead = 0
            userBook.currentPageNumber = 0
        } else if (createReadingEventDto.eventType == ReadingEventType.FINISHED) {
            // and if we mark a book as read set progress to 100 and current page to last page
            userBook.percentRead = 100
            if (userBook.book.pageCount != null) {
                userBook.currentPageNumber = userBook.book.pageCount
            }
        }
    }

    // one rule for save, update and delete: the last event is the one that ended latest, or started latest if still open
    private fun latest(events: Iterable<ReadingEvent>): ReadingEvent? =
        events.maxWithOrNull(compareBy<ReadingEvent> { it.lastEventDate }.thenBy { it.creationDate })

    private fun refreshLastReadingEvent(
        userBook: UserBook,
        events: Iterable<ReadingEvent> = userBook.readingEvents,
    ): ReadingEvent? {
        val last = latest(events)
        userBook.lastReadingEvent = last?.eventType
        userBook.lastReadingEventDate = last?.lastEventDate
        return last
    }

    private fun computeEndDate(
        createReadingEventDto: CreateReadingEventDto,
        instant: OffsetDateTime,
    ): OffsetDateTime? =
        if (createReadingEventDto.eventType != ReadingEventType.CURRENTLY_READING) {
            createReadingEventDto.eventDate ?: instant
        } else {
            null
        }

    private fun computeStartDate(
        createReadingEventDto: CreateReadingEventDto,
        fallback: OffsetDateTime,
    ): OffsetDateTime {
        if (createReadingEventDto.startDate != null) {
            return createReadingEventDto.startDate
        }
        // if eventDate is set we cannot use now as startDate because now could be after eventDate
        // so compute a date just before eventDate if eventDate is set but startdate is not
        if (createReadingEventDto.eventDate != null) {
            val startOfDay = createReadingEventDto.eventDate.truncatedTo(ChronoUnit.DAYS)
            val minusOneHour = createReadingEventDto.eventDate.minus(1, ChronoUnit.HOURS)
            // if removing one hour takes us to the day before, return same day truncated to start of day
            return if (minusOneHour.isBefore(startOfDay)) {
                startOfDay
            } else {
                minusOneHour
            }
        }
        // nothing set, return fallback which is probably now
        return fallback
    }

    fun updateReadingEvent(
        readingEventId: UUID,
        updateReadingEventDto: UpdateReadingEventDto,
    ): ReadingEvent {
        val entity = ReadingEvent[readingEventId]
        if (updateReadingEventDto.startDate != null &&
            updateReadingEventDto.eventDate != null &&
            updateReadingEventDto.eventDate.isBefore(updateReadingEventDto.startDate)
        ) {
            throw JeluException("start date cannot be after event date")
        } else if (updateReadingEventDto.eventDate != null &&
            updateReadingEventDto.startDate == null &&
            updateReadingEventDto.eventDate.isBefore(entity.startDate)
        ) {
            throw JeluException("event date cannot be before start date")
        } else if (updateReadingEventDto.startDate != null &&
            entity.endDate != null &&
            updateReadingEventDto.eventDate == null &&
            updateReadingEventDto.startDate.isAfter(entity.endDate)
        ) {
            throw JeluException("start date cannot be after end date")
        }
        return entity.apply {
            val instant = nowDateTime()
            this.modificationDate = instant
            if (updateReadingEventDto.eventDate != null) {
                this.endDate = updateReadingEventDto.eventDate
            }
            if (updateReadingEventDto.startDate != null) {
                this.startDate = updateReadingEventDto.startDate
            }
            this.eventType = updateReadingEventDto.eventType
            if (updateReadingEventDto.eventType == ReadingEventType.FINISHED && this.userBook.toRead == true) {
                this.userBook.toRead = null
            }
            // edit an event that was finished or dropped and reset it back to currently reading
            if (updateReadingEventDto.eventType == ReadingEventType.CURRENTLY_READING) {
                this.endDate = null
            }
            refreshLastReadingEvent(this.userBook)
        }
    }

    fun deleteReadingEventById(eventId: UUID) {
        val entity: ReadingEvent = ReadingEvent[eventId]
        val userbook = entity.userBook
        if (entity.eventType == ReadingEventType.CURRENTLY_READING && latest(userbook.readingEvents)?.id == entity.id) {
            userbook.percentRead = 0
            userbook.currentPageNumber = null
        }
        entity.delete()
        refreshLastReadingEvent(userbook)
    }
}
