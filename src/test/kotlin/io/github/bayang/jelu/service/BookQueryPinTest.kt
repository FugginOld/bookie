package io.github.bayang.jelu.service

import io.github.bayang.jelu.authorDto
import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.createUserBookDto
import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dto.AuthorUpdateDto
import io.github.bayang.jelu.dto.BookCreateDto
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.CreateUserDto
import io.github.bayang.jelu.dto.LibraryFilter
import io.github.bayang.jelu.dto.ReadingEventTypeFilter
import io.github.bayang.jelu.dto.Role
import io.github.bayang.jelu.dto.SeriesOrderDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.search.LuceneEntity
import io.github.bayang.jelu.search.LuceneHelper
import io.github.bayang.jelu.tagDto
import io.github.bayang.jelu.utils.nowDateTime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import java.util.UUID

// Pins what each book listing in BookRepository returns today, so a fix or a refactor of one finder shows up as a diff here.
// Fixture: a1 alice reading, owned; a2 alice to-read, borrowed, owned unset; a3 bob finished; a4 nobody's.
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookQueryPinTest(
    @Autowired private val bookService: BookService,
    @Autowired private val userService: UserService,
    @Autowired private val luceneHelper: LuceneHelper,
    @Autowired private val searchIndexService: SearchIndexService,
) {
    lateinit var alice: UserDto
    lateinit var bob: UserDto
    lateinit var tagId: UUID
    lateinit var seriesId: UUID
    private val bookIds = mutableListOf<UUID>()
    private val all = listOf("a1", "a2", "a3", "a4")
    private val none = listOf<String>()

    @BeforeAll
    fun fixture() {
        alice = userService.save(CreateUserDto(login = "bq-alice", password = "1234", admin = false))
        bob = userService.save(CreateUserDto(login = "bq-bob", password = "1234", admin = false))
        own(
            alice,
            book("a1", authors = listOf("bqann"), tags = listOf("bqtag"), series = 2.0),
            ReadingEventType.CURRENTLY_READING,
            toRead = false,
            owned = true,
            borrowed = false,
        )
        own(alice, book("a2", authors = listOf("bqann"), translators = listOf("bqtom")), null, toRead = true, owned = null, borrowed = true)
        own(
            bob,
            book("a3", authors = listOf("bqbeth"), narrators = listOf("bqnat"), tags = listOf("bqtag"), series = 1.0),
            ReadingEventType.FINISHED,
            toRead = false,
            owned = true,
            borrowed = false,
        )
        bookIds.add(bookService.save(book("a4", authors = listOf("bqbeth"), tags = listOf("bqtag")), null).id!!)
        tagId =
            bookService
                .findAllTags("bqtag", Pageable.ofSize(5))
                .content
                .single()
                .id!!
        seriesId =
            bookService
                .findAllSeries("bqser", null, Pageable.ofSize(5))
                .content
                .single()
                .id!!
    }

    @AfterAll
    fun cleanUp() {
        listOf(alice, bob).forEach { userService.deleteUser(it.id!!) }
        // authors first: findAllAuthors only lists authors still linked to a book, and orphans break BookServiceTest.testFindOrphanAuthors
        val names = listOf("bqann", "bqbeth", "bqtom", "bqnat", "bqlocauth", "bqloctr", "bqlocnar", "bqrenauth", "bqrentr", "bqrennar")
        names.forEach { name ->
            bookService.findAllAuthors(name, pageable = Pageable.ofSize(5)).forEach { bookService.deleteAuthorById(it.id!!) }
        }
        bookIds.forEach { bookService.deleteBookById(it) }
        bookService.deleteTagById(tagId)
        bookService.deleteSeriesById(seriesId)
    }

    private fun book(
        title: String,
        authors: List<String> = emptyList(),
        translators: List<String> = emptyList(),
        narrators: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        series: Double? = null,
    ): BookCreateDto =
        bookDto("bqfix $title").copy(
            authors = authors.map { authorDto(it) },
            translators = translators.map { authorDto(it) },
            narrators = narrators.map { authorDto(it) },
            tags = tags.map { tagDto(it) },
            series = series?.let { listOf(SeriesOrderDto(name = "bqser", numberInSeries = it)) },
        )

    private fun own(
        user: UserDto,
        book: BookCreateDto,
        event: ReadingEventType?,
        toRead: Boolean,
        owned: Boolean?,
        borrowed: Boolean,
    ) {
        val dto = createUserBookDto(book, event, if (event != null) nowDateTime() else null, toRead, owned, borrowed)
        bookIds.add(bookService.save(dto, user, null).book.id!!)
    }

    private fun page(sort: Sort = Sort.by("title")): Pageable = PageRequest.of(0, 20, sort)

    private fun Page<BookDto>.titles(): List<String> = content.map { it.title.removePrefix("bqfix ") }

    private fun authorId(name: String): UUID =
        bookService
            .findAllAuthors(name, pageable = Pageable.ofSize(5))
            .content
            .single()
            .id!!

    private fun search(
        user: UserDto = alice,
        filter: LibraryFilter = LibraryFilter.ANY,
        events: List<ReadingEventTypeFilter>? = null,
        toRead: Boolean? = null,
        owned: Boolean? = null,
        borrowed: Boolean? = null,
        sort: Sort = Sort.by("title"),
        query: String = "bqfix",
    ): List<String> = bookService.findAll(query, page(sort), user, events, toRead, owned, borrowed, filter).titles()

    private fun fields(
        title: String? = "bqfix",
        isbn10: String? = null,
        series: String? = null,
        authors: List<String>? = null,
        translators: List<String>? = null,
        narrators: List<String>? = null,
        tags: List<String>? = null,
        filter: LibraryFilter = LibraryFilter.ANY,
    ): List<String> =
        bookService.findAll(title, isbn10, null, series, authors, translators, narrators, tags, page(), alice, filter).titles()

    private fun tag(
        user: UserDto = alice,
        filter: LibraryFilter = LibraryFilter.ANY,
        events: List<ReadingEventType>? = null,
        sort: Sort = Sort.by("title"),
    ): List<String> = bookService.findTagBooksById(tagId, user, page(sort), filter, events).titles()

    private fun series(
        filter: LibraryFilter = LibraryFilter.ANY,
        sort: Sort = Sort.by("title"),
    ): List<String> = bookService.findSeriesBooksById(seriesId, alice, page(sort), filter).titles()

    private fun author(
        name: String,
        filter: LibraryFilter = LibraryFilter.ANY,
        role: Role = Role.ANY,
        sort: Sort = Sort.by("title"),
    ): List<String> = bookService.findAuthorBooksById(authorId(name), alice, page(sort), filter, role).titles()

    private fun rename(
        from: String,
        to: String,
    ) {
        val id = authorId(from)
        bookService.updateAuthor(
            id,
            AuthorUpdateDto(
                id = id,
                creationDate = null,
                modificationDate = null,
                name = to,
                biography = null,
                dateOfBirth = null,
                dateOfDeath = null,
                image = null,
                notes = null,
                officialPage = null,
                wikipediaPage = null,
                goodreadsPage = null,
                twitterPage = null,
                facebookPage = null,
                instagramPage = null,
            ),
        )
    }

    // GET /books (BookRepository.findAll with book ids from the search index)
    @Test
    fun searchListingFilters() {
        assertEquals(all, search())
        assertEquals(none, search(query = "bqnomatch"))
        assertEquals(listOf("a1", "a2"), search(filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a3", "a4"), search(filter = LibraryFilter.ONLY_NON_USER_BOOKS))
        assertEquals(listOf("a3"), search(user = bob, filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a2"), search(toRead = true))
        assertEquals(listOf("a1"), search(toRead = false))
        assertEquals(listOf("a1"), search(owned = true))
        assertEquals(listOf("a2"), search(owned = false))
        assertEquals(listOf("a2"), search(borrowed = true))
        assertEquals(listOf("a1"), search(borrowed = false))
        assertEquals(listOf("a1"), search(events = listOf(ReadingEventTypeFilter.CURRENTLY_READING)))
        assertEquals(listOf("a2"), search(events = listOf(ReadingEventTypeFilter.NONE)))
        assertEquals(listOf("a1", "a2"), search(events = listOf(ReadingEventTypeFilter.NONE, ReadingEventTypeFilter.CURRENTLY_READING)))
        assertEquals(none, search(events = listOf(ReadingEventTypeFilter.FINISHED)))
    }

    @Test
    fun searchListingPagingSortingAndCallerUserbook() {
        val first = bookService.findAll("bqfix", PageRequest.of(0, 2, Sort.by("title")), alice, null, null, null, null, LibraryFilter.ANY)
        assertEquals(4, first.totalElements)
        assertEquals(listOf("a1", "a2"), first.titles())
        val second = bookService.findAll("bqfix", PageRequest.of(1, 2, Sort.by("title")), alice, null, null, null, null, LibraryFilter.ANY)
        assertEquals(listOf("a3", "a4"), second.titles())
        assertEquals(all.reversed(), search(sort = Sort.by(Sort.Direction.DESC, "title")))
        assertEquals(all.toSet(), search(sort = Sort.by("random")).toSet())
        // each book carries only the caller's userbook
        val forAlice = bookService.findAll("bqfix", page(), alice, null, null, null, null, LibraryFilter.ANY).content
        assertEquals(listOf(true, true, false, false), forAlice.map { it.userBookId != null })
        val forBob = bookService.findAll("bqfix", page(), bob, null, null, null, null, LibraryFilter.ANY).content
        assertEquals(listOf(false, false, true, false), forBob.map { it.userBookId != null })
    }

    // BookService.findAll(title, isbn...): only the CSV import calls it, with isbn10 and isbn13
    @Test
    fun fieldListingFilters() {
        assertEquals(all, fields())
        assertEquals(listOf("a1", "a2"), fields(authors = listOf("bqann")))
        assertEquals(listOf("a2"), fields(translators = listOf("bqtom")))
        assertEquals(listOf("a3"), fields(narrators = listOf("bqnat")))
        assertEquals(listOf("a1", "a3", "a4"), fields(tags = listOf("bqtag")))
        assertEquals(listOf("a1", "a3"), fields(series = "bqser"))
        assertEquals(listOf("a1", "a2"), fields(filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a3", "a4"), fields(filter = LibraryFilter.ONLY_NON_USER_BOOKS))
        assertEquals(listOf("a1", "a2"), fields(title = null, isbn10 = "1566199093", filter = LibraryFilter.ONLY_USER_BOOKS))
    }

    // a second name in a list is OR-ed onto every filter before it (BookRepository.kt:295, :406); the library filter comes last and holds
    @Test
    fun fieldListingSecondNameWidensPastTitleNotPastLibraryFilter() {
        assertEquals(listOf("a1", "a3", "a4"), fields(title = "bqfix a1", authors = listOf("bqann", "bqbeth")))
        assertEquals(listOf("a1"), fields(title = "bqfix a1", authors = listOf("bqann", "bqbeth"), filter = LibraryFilter.ONLY_USER_BOOKS))
    }

    @Test
    fun tagListing() {
        assertEquals(listOf("a1", "a3", "a4"), tag())
        assertEquals(listOf("a1"), tag(filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a3", "a4"), tag(filter = LibraryFilter.ONLY_NON_USER_BOOKS))
        assertEquals(listOf("a1"), tag(events = listOf(ReadingEventType.CURRENTLY_READING)))
        assertEquals(listOf("a3"), tag(user = bob, events = listOf(ReadingEventType.FINISHED)))
        // with event types the non-user filter is dropped (BookRepository.kt:640)
        assertEquals(listOf("a1"), tag(filter = LibraryFilter.ONLY_NON_USER_BOOKS, events = listOf(ReadingEventType.CURRENTLY_READING)))
        assertEquals(setOf("a1", "a3", "a4"), tag(sort = Sort.by("random")).toSet())
    }

    @Test
    fun seriesListing() {
        assertEquals(listOf("a1", "a3"), series())
        assertEquals(listOf("a1"), series(filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a3"), series(filter = LibraryFilter.ONLY_NON_USER_BOOKS))
        assertEquals(listOf("a3", "a1"), series(sort = Sort.by("numberInSeries")))
        assertEquals(listOf("a1", "a3"), series(sort = Sort.by("random")))
    }

    @Test
    fun authorListing() {
        assertEquals(listOf("a1", "a2"), author("bqann"))
        assertEquals(listOf("a2"), author("bqtom"))
        assertEquals(listOf("a3"), author("bqnat"))
        assertEquals(none, author("bqnat", role = Role.AUTHOR))
        assertEquals(listOf("a3"), author("bqnat", role = Role.NARRATOR))
        assertEquals(listOf("a2"), author("bqtom", role = Role.TRANSLATOR))
        assertEquals(listOf("a1", "a2"), author("bqann", filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(none, author("bqbeth", filter = LibraryFilter.ONLY_USER_BOOKS))
        assertEquals(listOf("a3", "a4"), author("bqbeth", filter = LibraryFilter.ONLY_NON_USER_BOOKS))
        assertEquals(listOf("a1", "a2"), author("bqann", sort = Sort.by("random")))
        assertEquals(listOf("bqnat"), bookService.findAllAuthors("bqnat", Role.ANY, Pageable.ofSize(5)).content.map { it.name })
    }

    // findAllNoFilters feeds the index rebuild
    @Test
    fun indexRebuildListsEveryBook() {
        searchIndexService.rebuildIndex(setOf(LuceneEntity.Book))
        assertEquals(4, luceneHelper.searchEntitiesIds("bqfix", LuceneEntity.Book)?.size)
    }

    // findAuthorBooksByIdNoFilters picks the books to reindex when an author is renamed or deleted
    @Test
    fun renamingAnAuthorOrTranslatorReindexesTheirBooks() {
        val id =
            bookService
                .save(
                    bookDto("bqloc r1").copy(authors = listOf(authorDto("bqlocauth")), translators = listOf(authorDto("bqloctr"))),
                    null,
                ).id!!
        bookIds.add(id)
        rename("bqlocauth", "bqrenauth")
        rename("bqloctr", "bqrentr")
        assertEquals(listOf(id.toString()), luceneHelper.searchEntitiesIds("author:bqrenauth", LuceneEntity.Book))
        assertEquals(listOf(id.toString()), luceneHelper.searchEntitiesIds("translator:bqrentr", LuceneEntity.Book))
    }

    // BookRepository.kt:868: Role.ANY leaves narrators out, so a renamed narrator's books keep the old name in the index
    @Test
    fun renamingANarratorReindexesTheirBooks() {
        val id = bookService.save(bookDto("bqloc n1").copy(authors = emptyList(), narrators = listOf(authorDto("bqlocnar"))), null).id!!
        bookIds.add(id)
        rename("bqlocnar", "bqrennar")
        assertEquals(listOf(id.toString()), luceneHelper.searchEntitiesIds("narrator:bqrennar", LuceneEntity.Book))
        assertEquals(none, luceneHelper.searchEntitiesIds("narrator:bqlocnar", LuceneEntity.Book))
    }

    @Test
    fun deletingANarratorReindexesTheirBooks() {
        val id = bookService.save(bookDto("bqloc d1").copy(authors = emptyList(), narrators = listOf(authorDto("bqdelnar"))), null).id!!
        bookIds.add(id)
        assertEquals(listOf(id.toString()), luceneHelper.searchEntitiesIds("narrator:bqdelnar", LuceneEntity.Book))
        bookService.deleteAuthorById(
            bookService
                .findAllAuthors("bqdelnar", pageable = Pageable.ofSize(5))
                .content
                .single()
                .id!!,
        )
        assertEquals(none, luceneHelper.searchEntitiesIds("narrator:bqdelnar", LuceneEntity.Book))
    }
}
