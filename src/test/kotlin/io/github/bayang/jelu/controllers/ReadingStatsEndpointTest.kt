package io.github.bayang.jelu.controllers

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
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.dto.YearStatsDto
import io.github.bayang.jelu.service.BookService
import io.github.bayang.jelu.service.ReadingEventService
import io.github.bayang.jelu.service.UserService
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
import org.springframework.security.authentication.TestingAuthenticationToken
import java.io.File
import java.time.OffsetDateTime

// the /stats endpoints end to end, with the same data as the hardware check
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReadingStatsEndpointTest(
    @Autowired private val controller: ReadingEventsController,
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
        userService.save(CreateUserDto(login = "readingstats", password = "1234", admin = true))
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

    @Test
    fun yearStatsCountBothFinishesAndThePriceOnce() {
        finishedTwiceIn2025()
        Assertions.assertEquals(
            listOf(YearStatsDto(dropped = 0, finished = 2, year = 2025, pageCount = 100, price = 10.0)),
            controller.stats(auth()).body,
        )
    }

    @Test
    fun monthStatsCountTheBookPriceOnce() {
        finishedTwiceIn2025()
        Assertions.assertEquals(listOf(1 to 10.0, 3 to 0.0), controller.statsForYear(2025, auth()).body!!.map { it.month to it.price })
    }

    // upstream #296: what the edit modal sends when an open reading is switched to finished with the date left empty
    @Test
    fun undatedFinishedEventBreaksNoStatsEndpoint() {
        val ub = bookService.save(createUserBookDto(bookDto()), user(), null)
        val open = event(ReadingEventType.CURRENTLY_READING, ub, null, "2025-05-01")
        readingEventService.updateReadingEvent(open.id!!, UpdateReadingEventDto(ReadingEventType.FINISHED, null, null))
        Assertions.assertEquals(emptyList<Int>(), controller.years(auth()).body)
        Assertions.assertEquals(emptyList<YearStatsDto>(), controller.stats(auth()).body)
        Assertions.assertEquals(emptyList<Int>(), controller.statsForYear(2025, auth()).body!!.map { it.month })
    }

    // book A, 10.00 and 50 pages (bookDto), finished 15 Jan and 10 Mar 2025
    private fun finishedTwiceIn2025() {
        val ub = bookService.save(createUserBookDto(bookDto(), priceInCents = 1000), user(), null)
        event(ReadingEventType.FINISHED, ub, "2025-01-15", null)
        event(ReadingEventType.FINISHED, ub, "2025-03-10", null)
    }

    private fun event(
        type: ReadingEventType,
        ub: UserBookLightDto,
        eventDate: String?,
        startDate: String?,
    ): ReadingEventDto =
        readingEventService.save(CreateReadingEventDto(type, ub.book.id, eventDate?.let(::noon), startDate?.let(::noon)), user())

    private fun noon(day: String): OffsetDateTime = OffsetDateTime.parse("${day}T12:00:00Z")

    private fun auth() = TestingAuthenticationToken(JeluUser(user()), "n/a")

    fun user(): UserDto = (userService.loadUserByUsername("readingstats") as JeluUser).user
}
