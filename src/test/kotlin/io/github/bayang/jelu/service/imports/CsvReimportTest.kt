package io.github.bayang.jelu.service.imports

import com.ninjasquad.springmockk.MockkBean
import io.github.bayang.jelu.config.JeluProperties
import io.github.bayang.jelu.dao.ImportSource
import io.github.bayang.jelu.dao.ProcessingStatus
import io.github.bayang.jelu.dto.AuthorDto
import io.github.bayang.jelu.dto.BookCreateDto
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.CreateUserBookDto
import io.github.bayang.jelu.dto.CreateUserDto
import io.github.bayang.jelu.dto.ImportConfigurationDto
import io.github.bayang.jelu.dto.JeluUser
import io.github.bayang.jelu.dto.LibraryFilter
import io.github.bayang.jelu.dto.MetadataDto
import io.github.bayang.jelu.dto.SeriesOrderDto
import io.github.bayang.jelu.dto.TagDto
import io.github.bayang.jelu.dto.UserBookUpdateDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.importConfigurationDto
import io.github.bayang.jelu.service.BookService
import io.github.bayang.jelu.service.ImportService
import io.github.bayang.jelu.service.ReadingEventService
import io.github.bayang.jelu.service.UserService
import io.github.bayang.jelu.service.metadata.FetchMetadataService
import io.github.bayang.jelu.service.metadata.providers.CalibreMetadataProvider
import io.mockk.every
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
import java.util.UUID

// A csv row matched to a book already in the db must only fill blanks (CsvImportService.merge), never clear or replace
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CsvReimportTest(
    @Autowired private val bookService: BookService,
    @Autowired private val userService: UserService,
    @Autowired private val jeluProperties: JeluProperties,
    @Autowired private val readingEventService: ReadingEventService,
    @Autowired private val csvImportService: CsvImportService,
    @Autowired private val importService: ImportService,
) {
    companion object {
        @TempDir
        lateinit var tempDir: File

        const val HEADER =
            "Book Id,Title,Author,Author l-f,Additional Authors,ISBN,ISBN13,My Rating,Average Rating,Publisher,Binding," +
                "Number of Pages,Year Published,Original Publication Year,Date Read,Date Added,Bookshelves," +
                "Bookshelves with positions,Exclusive Shelf,My Review,Spoiler,Private Notes,Read Count,Owned Copies"
    }

    @MockkBean
    private lateinit var fetchMetadataService: FetchMetadataService

    @BeforeAll
    fun setup() {
        userService.save(CreateUserDto(login = "reimporta", password = "1234", admin = true))
        userService.save(CreateUserDto(login = "reimportb", password = "1234", admin = false))
        jeluProperties.files.images = File(tempDir, "images").apply { mkdirs() }.absolutePath
    }

    @AfterAll
    fun tearDown() {
        userService.findAll(null).forEach { userService.deleteUser(it.id!!) }
    }

    @AfterEach
    fun cleanTest() {
        for (login in listOf("reimporta", "reimportb")) {
            importService.deleteByprocessingStatusAndUser(ProcessingStatus.SAVED, user(login).id!!)
        }
        readingEventService.findAll(null, null, null, null, null, null, null, Pageable.ofSize(30)).content.forEach {
            readingEventService.deleteReadingEventById(it.id!!)
        }
        for (login in listOf("reimporta", "reimportb")) {
            bookService
                .findUserBookByCriteria(user(login).id!!, null, null, null, null, null, Pageable.ofSize(30))
                .forEach { bookService.deleteUserBookById(it.id!!) }
        }
        bookService.findAllAuthors(null, pageable = Pageable.ofSize(30)).forEach { bookService.deleteAuthorById(it.id!!) }
        bookService.findAllTags(null, Pageable.ofSize(30)).content.forEach { bookService.deleteTagById(it.id!!) }
        bookService.findAllSeries(null, null, Pageable.ofSize(30)).content.forEach { bookService.deleteSeriesById(it.id!!) }
        bookService.findAll(null, Pageable.ofSize(30), user("reimporta"), null, null, null, null, LibraryFilter.ANY).forEach {
            bookService.deleteBookById(it.id!!)
        }
    }

    fun user(login: String): UserDto = (userService.loadUserByUsername(login) as JeluUser).user

    fun author(name: String) = AuthorDto(null, null, null, name, null, null, null, null, null, null, null, null, null, null, null)

    fun fullBook(
        isbn10: String,
        isbn13: String,
    ) = BookCreateDto(
        title = "Reimport Title",
        isbn10 = isbn10,
        isbn13 = isbn13,
        summary = "reimport summary",
        publisher = "Reimport Publisher",
        pageCount = 321,
        publishedDate = "1999",
        authors = listOf(author("Alice Author"), author("Bob Author")),
        translators = listOf(author("Tina Translator")),
        narrators = listOf(author("Ned Narrator")),
        tags = listOf(TagDto(null, null, null, "reimport-a"), TagDto(null, null, null, "reimport-b")),
        series = listOf(SeriesOrderDto(name = "Reimport Saga", numberInSeries = 2.0)),
        googleId = "g-1",
        language = "en",
        originalTitle = "Reimport Original",
    )

    // book + userbook for [u] with a real cover file and 40% progress, returns the userbook id
    fun seed(
        u: UserDto,
        isbn10: String,
        isbn13: String,
    ): UUID {
        val ub =
            bookService.save(
                CreateUserBookDto(null, null, "reimport notes", true, fullBook(isbn10, isbn13), true, null, null, true, 12.5),
                u,
                null,
            )
        val img = CalibreMetadataProvider.FILE_PREFIX + "reimport-${UUID.randomUUID()}.jpg"
        File(this::class.java.getResource("/test-cover.jpg")!!.file).copyTo(File(jeluProperties.files.images, img))
        val book = fullBook(isbn10, isbn13).copy(id = ub.book.id, image = img)
        bookService.update(ub.id!!, UserBookUpdateDto(null, null, null, book, null, 40, null, null, null), null)
        return ub.id!!
    }

    // one goodreads row: same isbns, title and first author as the seeded book, every other column empty
    fun importRow(
        u: UserDto,
        isbn10: String,
        isbn13: String,
        additionalAuthors: String = "",
        bookshelves: String = "",
        config: ImportConfigurationDto = importConfigurationDto(),
    ) {
        val row = "77,Reimport Title,Alice Author,\"Author, Alice\",$additionalAuthors,$isbn10,$isbn13,0,,,,,,,,,$bookshelves,,,,,,,"
        // outside @TempDir: parseCsv never closes its reader, so Windows cannot delete the file
        val csv = File.createTempFile("reimport-", ".csv").apply { deleteOnExit() }
        csv.writeText("$HEADER\n$row\n")
        csvImportService.parse(csv, u.id!!, config)
        val (success, failures) = csvImportService.importFromDb(u.id!!, config)
        Assertions.assertEquals(1L, success)
        Assertions.assertEquals(0L, failures)
    }

    fun names(list: List<AuthorDto>?) = list.orEmpty().map { it.name }.sorted()

    fun assertKeptScalarsAndContributors(b: BookDto) {
        Assertions.assertEquals(321, b.pageCount)
        Assertions.assertEquals("1999", b.publishedDate)
        Assertions.assertEquals(listOf("Tina Translator"), names(b.translators))
        Assertions.assertEquals(listOf("Ned Narrator"), names(b.narrators))
        Assertions.assertEquals(listOf("Reimport Saga#2.0"), b.series.orEmpty().map { "${it.name}#${it.numberInSeries}" })
    }

    @Test
    fun blankRowOverOwnBookKeepsScalarsAndContributors() {
        val u = user("reimporta")
        val id = seed(u, "1111111111", "9781111111111")
        importRow(u, "1111111111", "9781111111111")
        val after = bookService.findUserBookById(id)
        assertKeptScalarsAndContributors(after.book)
        Assertions.assertEquals(listOf("Alice Author", "Bob Author"), names(after.book.authors))
        Assertions.assertEquals(
            listOf("reimport-a", "reimport-b"),
            after.book.tags
                .orEmpty()
                .map { it.name }
                .sorted(),
        )
    }

    @Test
    fun rowWithNewAuthorAndShelfAddsWithoutDropping() {
        val u = user("reimporta")
        val id = seed(u, "2222222222", "9782222222222")
        importRow(u, "2222222222", "9782222222222", additionalAuthors = "Zed Newauthor", bookshelves = "newshelf")
        val after = bookService.findUserBookById(id).book
        Assertions.assertEquals(listOf("Alice Author", "Bob Author", "Zed Newauthor"), names(after.authors))
        Assertions.assertEquals(
            listOf("newshelf", "reimport-a", "reimport-b"),
            after.tags
                .orEmpty()
                .map { it.name }
                .sorted(),
        )
        assertKeptScalarsAndContributors(after)
    }

    @Test
    fun rowOverBookOnlyAnotherUserHasKeepsTheSharedBook() {
        val owner = user("reimportb")
        val id = seed(owner, "3333333333", "9783333333333")
        val imageBefore = bookService.findUserBookById(id).book.image
        importRow(user("reimporta"), "3333333333", "9783333333333")
        val after = bookService.findUserBookById(id).book
        assertKeptScalarsAndContributors(after)
        Assertions.assertEquals(imageBefore, after.image)
        Assertions.assertNotNull(imageBefore)
    }

    // a goodreads row has no series column, so the new one comes from fetched metadata
    @Test
    fun rowWithNewSeriesFromMetadataAddsWithoutDropping() {
        val u = user("reimporta")
        val id = seed(u, "5555555555", "9785555555555")
        every { fetchMetadataService.fetchMetadata(any(), any()) } returns
            MetadataDto().apply {
                series = "Other Saga"
                numberInSeries = 5.0
            }
        val previousPath = jeluProperties.metadata.calibre.path
        jeluProperties.metadata.calibre.path = "stubbed"
        try {
            importRow(u, "5555555555", "9785555555555", config = ImportConfigurationDto(true, false, ImportSource.GOODREADS))
        } finally {
            jeluProperties.metadata.calibre.path = previousPath
        }
        Assertions.assertEquals(
            listOf("Other Saga#5.0", "Reimport Saga#2.0"),
            bookService
                .findUserBookById(id)
                .book.series
                .orEmpty()
                .map { "${it.name}#${it.numberInSeries}" }
                .sorted(),
        )
    }

    // guard: the edit form's full payload must keep clearing exactly what it clears today
    @Test
    fun editFormPayloadStillClearsFields() {
        val u = user("reimporta")
        val id = seed(u, "4444444444", "9784444444444")
        val cur = bookService.findUserBookById(id)
        val emptied =
            BookCreateDto(
                id = cur.book.id,
                title = "Reimport Title",
                isbn10 = "",
                isbn13 = "",
                summary = "",
                publisher = "",
                pageCount = null,
                publishedDate = "",
                authors = listOf(),
                translators = listOf(),
                narrators = listOf(),
                tags = listOf(),
                series = listOf(),
                googleId = "",
                language = "",
                originalTitle = "",
            )
        bookService.update(id, UserBookUpdateDto(null, "", false, emptied, false, null, null, false, null), null)
        val after = bookService.findUserBookById(id)
        Assertions.assertEquals("", after.book.isbn10)
        Assertions.assertEquals("", after.book.publisher)
        Assertions.assertNull(after.book.pageCount)
        Assertions.assertEquals("", after.book.publishedDate)
        Assertions.assertEquals(listOf<String>(), names(after.book.translators))
        Assertions.assertEquals(listOf<String>(), names(after.book.narrators))
        Assertions.assertEquals(
            0,
            after.book.series
                .orEmpty()
                .size,
        )
        Assertions.assertEquals("", after.book.googleId)
        Assertions.assertEquals("", after.book.originalTitle)
        Assertions.assertNull(after.book.image)
        Assertions.assertEquals("", after.personalNotes)
        Assertions.assertEquals(false, after.owned)
        Assertions.assertEquals(false, after.toRead)
        Assertions.assertEquals(false, after.borrowed)
    }

    // progress is not a csv column: a re-import keeps it exactly, 130 of 321 is 40% and 40% of 321 would be page 128
    @Test
    fun blankRowKeepsExactReadingProgress() {
        val u = user("reimporta")
        val id = seed(u, "6666666666", "9786666666666")
        bookService.update(id, UserBookUpdateDto(null, null, null, null, null, null, 130, null, null), null)
        val before = bookService.findUserBookById(id)
        Assertions.assertEquals(40, before.percentRead)
        Assertions.assertEquals(130, before.currentPageNumber)
        importRow(u, "6666666666", "9786666666666")
        val after = bookService.findUserBookById(id)
        Assertions.assertEquals(40, after.percentRead)
        Assertions.assertEquals(130, after.currentPageNumber)
        Assertions.assertEquals(before.readingEvents?.size, after.readingEvents?.size)
    }

    // EditBookModal.vue:121 sends percentRead = null when the progress slider was not touched
    @Test
    fun editFormUntouchedProgressKeepsPercentWithoutPageCount() {
        val u = user("reimporta")
        val book = fullBook("7777777777", "9787777777777").copy(pageCount = null)
        val id = bookService.save(CreateUserBookDto(null, null, null, true, book, null, null, null, null, null), u, null).id!!
        bookService.update(id, UserBookUpdateDto(null, null, null, null, null, 40, null, null, null), null)
        val cur = bookService.findUserBookById(id)
        val form = book.copy(id = cur.book.id)
        bookService.update(
            id,
            UserBookUpdateDto(null, null, cur.owned, form, cur.toRead, null, cur.currentPageNumber, cur.borrowed, null),
            null,
        )
        Assertions.assertEquals(40, bookService.findUserBookById(id).percentRead)
    }

    // the edit form sends the stored page number back: saving a book that never had a page count must keep it
    @Test
    fun editFormKeepsPageNumberOfBookWithoutPageCount() {
        val u = user("reimporta")
        val book = fullBook("7070707070", "9787070707070").copy(pageCount = null)
        val id = bookService.save(CreateUserBookDto(null, null, null, true, book, null, null, null, null, null), u, null).id!!
        bookService.update(id, UserBookUpdateDto(null, null, null, null, null, 40, 20, null, null), null)
        val cur = bookService.findUserBookById(id)
        Assertions.assertEquals(20, cur.currentPageNumber)
        val form = book.copy(id = cur.book.id)
        bookService.update(
            id,
            UserBookUpdateDto(null, null, cur.owned, form, cur.toRead, null, cur.currentPageNumber, cur.borrowed, null),
            null,
        )
        val after = bookService.findUserBookById(id)
        Assertions.assertEquals(40, after.percentRead)
        Assertions.assertEquals(20, after.currentPageNumber)
    }

    // EditBookModal.vue:595, the page count bin empties the page number too and leaves the slider untouched
    @Test
    fun clearingPageCountKeepsPercentAndDropsPageNumber() {
        val u = user("reimporta")
        val id = seed(u, "8888888888", "9788888888888")
        val cur = bookService.findUserBookById(id)
        Assertions.assertEquals(128, cur.currentPageNumber)
        val form = fullBook("8888888888", "9788888888888").copy(id = cur.book.id, pageCount = null, image = cur.book.image)
        bookService.update(id, UserBookUpdateDto(null, null, null, form, null, null, null, null, null), null)
        val after = bookService.findUserBookById(id)
        Assertions.assertNull(after.book.pageCount)
        Assertions.assertEquals(40, after.percentRead)
        Assertions.assertNull(after.currentPageNumber)
    }

    // guard: emptying the page number in the edit form makes the ui send percentRead 0, which still resets progress
    @Test
    fun deliberateResetToZeroStillApplies() {
        val u = user("reimporta")
        val id = seed(u, "9999999999", "9789999999999")
        bookService.update(id, UserBookUpdateDto(null, null, null, null, null, 0, null, null, null), null)
        val after = bookService.findUserBookById(id)
        Assertions.assertEquals(0, after.percentRead)
        Assertions.assertEquals(0, after.currentPageNumber)
    }
}
