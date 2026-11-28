package io.github.bayang.jelu.service

import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.config.JeluProperties
import io.github.bayang.jelu.createUserBookDto
import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dto.CreateReadingEventDto
import io.github.bayang.jelu.dto.CreateUserDto
import io.github.bayang.jelu.dto.JeluUser
import io.github.bayang.jelu.dto.LibraryFilter
import io.github.bayang.jelu.dto.ReadingEventDto
import io.github.bayang.jelu.dto.UpdateReadingEventDto
import io.github.bayang.jelu.dto.UserBookLightDto
import io.github.bayang.jelu.dto.UserBookUpdateDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.utils.nowDateTime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.Pageable
import java.io.File
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

// lastReadingEvent/lastReadingEventDate and progress must follow one rule: the event that ended (or started, if open) latest
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReadingStateTest(
    @Autowired private val bookService: BookService,
    @Autowired private val userService: UserService,
    @Autowired private val jeluProperties: JeluProperties,
    @Autowired private val readingEventService: ReadingEventService,
) {
    companion object {
        @TempDir
        lateinit var tempDir: File
    }

    @BeforeAll
    fun setupUser() {
        userService.save(CreateUserDto(login = "readingstate", password = "1234", admin = true))
        jeluProperties.files.images = tempDir.absolutePath
    }

    @AfterAll
    fun tearDown() {
        userService.findAll(null).forEach { userService.deleteUser(it.id!!) }
    }

    @AfterEach
    fun cleanTest() {
        readingEventService.findAll(null, null, null, null, null, null, null, Pageable.ofSize(30)).content.forEach {
            readingEventService.deleteReadingEventById(it.id!!)
        }
        bookService
            .findUserBookByCriteria(user().id!!, null, null, null, null, null, Pageable.ofSize(30))
            .forEach { bookService.deleteUserBookById(it.id!!) }
        bookService.findAllAuthors(null, pageable = Pageable.ofSize(30)).forEach {
            bookService.deleteAuthorById(it.id!!)
        }
        bookService.findAll(null, null, null, null, null, null, null, null, Pageable.ofSize(30), user(), LibraryFilter.ANY).forEach {
            bookService.deleteBookById(it.id!!)
        }
    }

    // upstream #198: back-filled read (start, then finish, both in the past) stayed CURRENTLY_READING
    @Test
    fun backdatedStartThenBackdatedFinishIsFinished() {
        val now = nowDateTime()
        val ub = newUserBook()
        event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, now.minusDays(300))
        var state = bookService.findUserBookById(ub.id!!)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, state.lastReadingEvent)
        Assertions.assertTrue(state.lastReadingEventDate!!.isBefore(now.minusDays(299)))
        event(ReadingEventType.FINISHED, ub.book.id, now.minusDays(200), null)
        state = bookService.findUserBookById(ub.id)
        val events = readingEventService.findAll(null, null, ub.book.id, null, null, null, null, Pageable.ofSize(30))
        Assertions.assertEquals(1, events.totalElements)
        Assertions.assertEquals(ReadingEventType.FINISHED, state.lastReadingEvent)
        Assertions.assertTrue(state.lastReadingEventDate!!.isBefore(now.minusDays(199)))
    }

    @Test
    fun deletingLatestEventFallsBackToPreviousReadingDate() {
        val now = nowDateTime()
        val ub = newUserBook()
        event(ReadingEventType.FINISHED, ub.book.id!!, now.minusDays(400), null)
        val dropped = event(ReadingEventType.DROPPED, ub.book.id, now.minusDays(100), null)
        Assertions.assertEquals(ReadingEventType.DROPPED, bookService.findUserBookById(ub.id!!).lastReadingEvent)
        readingEventService.deleteReadingEventById(dropped.id!!)
        val state = bookService.findUserBookById(ub.id)
        Assertions.assertEquals(ReadingEventType.FINISHED, state.lastReadingEvent)
        Assertions.assertTrue(state.lastReadingEventDate!!.isBefore(now.minusDays(399)))
    }

    @Test
    fun editingFinishedBackToReadingUsesItsStartDate() {
        val now = nowDateTime()
        val ub = newUserBook()
        val read = event(ReadingEventType.FINISHED, ub.book.id!!, now.minusDays(100), now.minusDays(300))
        readingEventService.updateReadingEvent(read.id!!, UpdateReadingEventDto(ReadingEventType.CURRENTLY_READING, null, null))
        val state = bookService.findUserBookById(ub.id!!)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, state.lastReadingEvent)
        Assertions.assertTrue(state.lastReadingEventDate!!.isBefore(now.minusDays(299)))
    }

    @Test
    fun backfilledOldStartLeavesProgressOfFinishedBookAlone() {
        val now = nowDateTime()
        val ub = bookService.save(createUserBookDto(bookDto(), ReadingEventType.FINISHED, now), user(), null)
        Assertions.assertEquals(100, ub.percentRead)
        val old = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, now.minusDays(300))
        var state = bookService.findUserBookById(ub.id!!)
        Assertions.assertEquals(ReadingEventType.FINISHED, state.lastReadingEvent)
        Assertions.assertEquals(100, state.percentRead) // save path
        Assertions.assertEquals(50, state.currentPageNumber)
        readingEventService.deleteReadingEventById(old.id!!)
        state = bookService.findUserBookById(ub.id)
        Assertions.assertEquals(100, state.percentRead) // delete path
        Assertions.assertEquals(50, state.currentPageNumber)
    }

    @Test
    fun undatedReadingStartsANewOneWhenTheOpenOneIsOvertaken() {
        val (ub, old) = finishedBookWithOldOpenReading()
        val started = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, null)
        val state = bookService.findUserBookById(ub.id!!)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, state.lastReadingEvent)
        Assertions.assertEquals(0, state.percentRead)
        Assertions.assertEquals(0, state.currentPageNumber)
        Assertions.assertNotEquals(old.id, started.id)
        val events = eventsOf(ub.book.id)
        Assertions.assertEquals(3, events.size)
        Assertions.assertEquals(old.startDate, events.getValue(old.id!!).startDate)
    }

    @Test
    fun finishingClosesTheNewestOpenReading() {
        val (ub, old) = finishedBookWithOldOpenReading()
        val started = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, null)
        event(ReadingEventType.FINISHED, ub.book.id, null, null)
        val events = eventsOf(ub.book.id)
        Assertions.assertEquals(ReadingEventType.FINISHED, events.getValue(started.id!!).eventType)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, events.getValue(old.id!!).eventType)
        Assertions.assertEquals(old.startDate, events.getValue(old.id).startDate)
        val state = bookService.findUserBookById(ub.id!!)
        Assertions.assertEquals(ReadingEventType.FINISHED, state.lastReadingEvent)
        Assertions.assertEquals(100, state.percentRead)
    }

    @Test
    fun finishDatedBeforeTheNewestOpenReadingClosesTheOlderOne() {
        val (ub, old) = finishedBookWithOldOpenReading()
        val started = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, null)
        event(ReadingEventType.FINISHED, ub.book.id, nowDateTime().minusDays(100), null)
        val events = eventsOf(ub.book.id)
        Assertions.assertEquals(3, events.size)
        Assertions.assertEquals(ReadingEventType.FINISHED, events.getValue(old.id!!).eventType)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, events.getValue(started.id!!).eventType)
    }

    @Test
    fun closingAnOvertakenReadingLeavesProgressAndStatusAlone() {
        val now = nowDateTime()
        val ub = newUserBook()
        event(ReadingEventType.DROPPED, ub.book.id!!, now.minusDays(50), null)
        val open = event(ReadingEventType.CURRENTLY_READING, ub.book.id, null, now.minusDays(300))
        val before = bookService.findUserBookById(ub.id!!)
        val closed = event(ReadingEventType.FINISHED, ub.book.id, now.minusDays(200), null)
        Assertions.assertEquals(open.id, closed.id)
        val state = bookService.findUserBookById(ub.id)
        Assertions.assertEquals(ReadingEventType.DROPPED, state.lastReadingEvent)
        Assertions.assertEquals(before.percentRead, state.percentRead)
        Assertions.assertEquals(before.currentPageNumber, state.currentPageNumber)
    }

    // two saves in one transaction: the #356 auto-start, then the finish
    @Test
    fun progressReachingTheEndFinishesANewReadingNotTheOvertakenOne() {
        val (ub, old) = finishedBookWithOldOpenReading()
        bookService.update(
            ub.id!!,
            UserBookUpdateDto(
                lastReadingEvent = null,
                personalNotes = null,
                owned = null,
                book = null,
                toRead = null,
                percentRead = 100,
                currentPageNumber = null,
                borrowed = null,
                price = null,
            ),
        )
        val events = eventsOf(ub.book.id!!)
        Assertions.assertEquals(3, events.size)
        Assertions.assertEquals(
            listOf(old.id),
            events.values.filter { it.eventType == ReadingEventType.CURRENTLY_READING }.map { it.id },
        )
        Assertions.assertEquals(old.startDate, events.getValue(old.id!!).startDate)
        Assertions.assertEquals(old.modificationDate, events.getValue(old.id).modificationDate)
        val state = bookService.findUserBookById(ub.id)
        Assertions.assertEquals(ReadingEventType.FINISHED, state.lastReadingEvent)
        Assertions.assertEquals(100, state.percentRead)
    }

    // the add-event modal sends startDate = now (stored with millisecond precision)
    @Test
    fun readingWithAStartDateStartsANewOneWhenTheOpenOneIsOvertaken() {
        val (ub, old) = finishedBookWithOldOpenReading()
        val start = nowDateTime().truncatedTo(ChronoUnit.MILLIS)
        val started = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, start)
        Assertions.assertEquals(ReadingEventType.CURRENTLY_READING, bookService.findUserBookById(ub.id!!).lastReadingEvent)
        Assertions.assertNotEquals(old.id, started.id)
        Assertions.assertEquals(start, started.startDate)
        val events = eventsOf(ub.book.id)
        Assertions.assertEquals(3, events.size)
        Assertions.assertEquals(old.startDate, events.getValue(old.id!!).startDate)
        Assertions.assertEquals(old.modificationDate, events.getValue(old.id).modificationDate)
    }

    // a future date (a typo such as 2062) never overtakes, or every request would add another open reading
    @Test
    fun futureDatedFinishDoesNotPileUpOpenReadings() {
        val ub = newUserBook()
        event(ReadingEventType.FINISHED, ub.book.id!!, nowDateTime().plusYears(30), null)
        val first = event(ReadingEventType.CURRENTLY_READING, ub.book.id, null, null)
        event(ReadingEventType.CURRENTLY_READING, ub.book.id, null, null)
        Assertions.assertEquals(
            listOf(first.id),
            eventsOf(ub.book.id).values.filter { it.eventType == ReadingEventType.CURRENTLY_READING }.map { it.id },
        )
    }

    private fun newUserBook(): UserBookLightDto = bookService.save(createUserBookDto(bookDto()), user(), null)

    // a finished book with a back-filled old start still open; the open event is read back so its dates compare as stored
    private fun finishedBookWithOldOpenReading(): Pair<UserBookLightDto, ReadingEventDto> {
        val now = nowDateTime()
        val ub = bookService.save(createUserBookDto(bookDto(), ReadingEventType.FINISHED, now), user(), null)
        val old = event(ReadingEventType.CURRENTLY_READING, ub.book.id!!, null, now.minusDays(300))
        return ub to eventsOf(ub.book.id).getValue(old.id!!)
    }

    private fun eventsOf(bookId: UUID): Map<UUID, ReadingEventDto> =
        readingEventService
            .findAll(null, null, bookId, null, null, null, null, Pageable.ofSize(30))
            .content
            .associateBy { it.id!! }

    private fun event(
        type: ReadingEventType,
        bookId: UUID,
        eventDate: OffsetDateTime?,
        startDate: OffsetDateTime?,
    ): ReadingEventDto = readingEventService.save(CreateReadingEventDto(type, bookId, eventDate, startDate), user())

    fun user(): UserDto = (userService.loadUserByUsername("readingstate") as JeluUser).user
}
