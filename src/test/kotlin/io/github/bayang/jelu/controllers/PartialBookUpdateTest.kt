package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.authorDto
import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.config.JeluProperties
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.SeriesOrderDto
import io.github.bayang.jelu.dto.UserBookLightDto
import io.github.bayang.jelu.dto.UserBookUpdateDto
import io.github.bayang.jelu.tagDto
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.Pageable
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import java.io.File
import java.util.UUID

// fork issue 7: a key left out of a book PUT keeps its value, an explicit null or [] clears it
class PartialBookUpdateTest : OwnershipTestBase("pp") {
    private val kept =
        mapOf(
            "authors" to listOf("PP Author"),
            "tags" to listOf("pp-tag"),
            "pageCount" to 321,
            "publishedDate" to "1999",
            "translators" to listOf("Tina"),
            "narrators" to listOf("Ned"),
            "series" to listOf("PP Saga" to 2.0),
            "currentPageNumber" to 128,
            "percentRead" to 39,
        )

    @Autowired lateinit var properties: JeluProperties

    private val authorIds = mutableSetOf<UUID>()
    private val tagIds = mutableSetOf<UUID>()
    private val seriesIds = mutableSetOf<UUID>()
    private val coverBookIds = mutableSetOf<UUID>()

    // the database is shared and BookServiceTest counts orphan authors, so nothing seeded here may outlive the class
    @AfterAll
    fun deleteSeeded() {
        authorIds.forEach { bookService.deleteAuthorById(it) }
        tagIds.forEach { bookService.deleteTagById(it) }
        seriesIds.forEach { bookService.deleteSeriesById(it) }
        coverBookIds.forEach { bookService.deleteBookById(it) }
    }

    private fun seed(): UserBookLightDto {
        val book =
            bookDto("pp-seed").copy(
                authors = listOf(authorDto("PP Author")),
                tags = listOf(tagDto("pp-tag")),
                pageCount = 321,
                publishedDate = "1999",
                translators = listOf(authorDto("Tina")),
                narrators = listOf(authorDto("Ned")),
                series = listOf(SeriesOrderDto(name = "PP Saga", numberInSeries = 2.0)),
            )
        val ub = newUserBook(alice, book)
        with(bookService.findUserBookById(ub.id!!).book) {
            listOfNotNull(authors, translators, narrators).flatten().forEach { authorIds.add(it.id!!) }
            tags?.forEach { tagIds.add(it.id!!) }
            series?.forEach { seriesIds.add(it.seriesId!!) }
        }
        bookService.update(ub.id!!, UserBookUpdateDto(null, null, null, null, null, null, 128, null, null))
        assertEquals(kept, fields(ub.id!!))
        return ub
    }

    private fun fields(userBookId: UUID): Map<String, Any?> {
        val ub = bookService.findUserBookById(userBookId)
        return mapOf(
            "authors" to ub.book.authors?.map { it.name },
            "tags" to ub.book.tags?.map { it.name },
            "pageCount" to ub.book.pageCount,
            "publishedDate" to ub.book.publishedDate,
            "translators" to ub.book.translators?.map { it.name },
            "narrators" to ub.book.narrators?.map { it.name },
            "series" to ub.book.series?.map { it.name to it.numberInSeries },
            "currentPageNumber" to ub.currentPageNumber,
            "percentRead" to ub.percentRead,
        )
    }

    private fun title(userBookId: UUID) = bookService.findUserBookById(userBookId).book.title

    @Test
    fun jsonPartialBookKeepsUnsentFields() {
        val ub = seed()
        mvc
            .put("/api/v1/userbooks/${ub.id}") {
                asUser(alice)
                json("""{"book":{"title":"pp renamed"}}""")
            }.andExpect { status { isOk() } }
        assertEquals("pp renamed", title(ub.id!!))
        assertEquals(kept, fields(ub.id!!))
    }

    @Test
    fun multipartPartialBookKeepsUnsentFields() {
        val ub = seed()
        val part =
            MockPart(
                "book",
                """{"book":{"title":"pp renamed"}}""".toByteArray(),
            ).apply { headers.contentType = MediaType.APPLICATION_JSON }
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart(HttpMethod.PUT, "/api/v1/userbooks/{id}", ub.id)
                    .part(part)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(alice)),
            ).andExpect(MockMvcResultMatchers.status().isOk)
        assertEquals("pp renamed", title(ub.id!!))
        assertEquals(kept, fields(ub.id!!))
    }

    @Test
    fun explicitNullOrEmptyStillClears() {
        val ub = seed()
        mvc
            .put("/api/v1/userbooks/${ub.id}") {
                asUser(alice)
                // the title is sent too: without one the request was a 400 before the fix
                json(
                    """{"book":{"title":"pp-seed","pageCount":null,"publishedDate":null,"translators":[],"narrators":[],"series":[]}}""",
                )
            }.andExpect { status { isOk() } }
        val cleared =
            kept +
                mapOf(
                    "pageCount" to null,
                    "publishedDate" to null,
                    "translators" to emptyList<String>(),
                    "narrators" to emptyList<String>(),
                    "series" to emptyList<Any>(),
                    "currentPageNumber" to null,
                )
        assertEquals(cleared, fields(ub.id!!))
    }

    @Test
    fun partialBookPutKeepsUnsentFields() {
        val ub = seed()
        mvc
            .put("/api/v1/books/${ub.book.id}") {
                asUser(alice)
                json("""{"title":"pp book renamed"}""")
            }.andExpect { status { isOk() } }
        assertEquals("pp book renamed", title(ub.id!!))
        assertEquals(kept, fields(ub.id!!))
    }

    private fun bobsFields(bookId: UUID): Map<String, Any?> {
        val ub = bookService.findUserBookByCriteria(bob.id!!, bookId, null, null, null, null, Pageable.ofSize(1)).content.first()
        // progress is alice's, not part of the book
        return fields(ub.id!!) - "currentPageNumber" - "percentRead"
    }

    private val keptBook = kept - "currentPageNumber" - "percentRead"

    // fork issue 14: adding an existing book to a library follows the same rule as a PUT
    @Test
    fun jsonAddingAnExistingBookKeepsUnsentFields() {
        val bookId = seed().book.id!!
        mvc
            .post("/api/v1/userbooks") {
                asUser(bob)
                json("""{"book":{"id":"$bookId","title":"pp-seed"}}""")
            }.andExpect { status { isOk() } }
        assertEquals(keptBook, bobsFields(bookId))
    }

    @Test
    fun multipartAddingAnExistingBookKeepsUnsentFields() {
        val bookId = seed().book.id!!
        val part =
            MockPart("book", """{"book":{"id":"$bookId","title":"pp-seed"}}""".toByteArray())
                .apply { headers.contentType = MediaType.APPLICATION_JSON }
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart("/api/v1/userbooks")
                    .part(part)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
            ).andExpect(MockMvcResultMatchers.status().isOk)
        assertEquals(keptBook, bobsFields(bookId))
    }

    @Test
    fun addingAnExistingBookStillClearsOnExplicitNullOrEmpty() {
        val bookId = seed().book.id!!
        mvc
            .post("/api/v1/userbooks") {
                asUser(bob)
                json(
                    """{"book":{"id":"$bookId","title":"pp-seed","pageCount":null,"publishedDate":null,"translators":[],"narrators":[],"series":[]}}""",
                )
            }.andExpect { status { isOk() } }
        val cleared =
            keptBook +
                mapOf(
                    "pageCount" to null,
                    "publishedDate" to null,
                    "translators" to emptyList<String>(),
                    "narrators" to emptyList<String>(),
                    "series" to emptyList<Any>(),
                )
        assertEquals(cleared, bobsFields(bookId))
    }

    @Test
    fun addingAnExistingBookWithoutAnImageKeepsTheCoverReference() {
        val cover = MockMultipartFile("file", "cover.jpg", "image/jpeg", byteArrayOf(1, 2, 3))
        val book = bookService.save(bookDto("pp-cover").copy(authors = emptyList()), cover)
        coverBookIds.add(book.id!!)
        val before = book.image!!
        // with the file gone, a filled in image would fail to save and clear the reference
        assertTrue(File(properties.files.images, before).delete())
        mvc
            .post("/api/v1/userbooks") {
                asUser(bob)
                json("""{"book":{"id":"${book.id}","title":"pp-cover"}}""")
            }.andExpect { status { isOk() } }
        assertEquals(before, bookService.findBookById(book.id!!).image)
    }

    private fun seedCover(): BookDto {
        val cover = MockMultipartFile("file", "cover.jpg", "image/jpeg", byteArrayOf(1, 2, 3))
        val book = bookService.save(bookDto("pp-cover").copy(authors = emptyList()), cover)
        coverBookIds.add(book.id!!)
        return book
    }

    // fork issue 16: an explicit null removes the cover when adding an existing book, as on a PUT
    @Test
    fun jsonAddingAnExistingBookWithANullImageRemovesTheCover() {
        val book = seedCover()
        mvc
            .post("/api/v1/userbooks") {
                asUser(bob)
                json("""{"book":{"id":"${book.id}","title":"pp-cover","image":null}}""")
            }.andExpect { status { isOk() } }
        assertNull(bookService.findBookById(book.id!!).image)
        assertFalse(File(properties.files.images, book.image!!).exists())
    }

    @Test
    fun multipartAddingAnExistingBookWithANullImageRemovesTheCover() {
        val book = seedCover()
        val part =
            MockPart("book", """{"book":{"id":"${book.id}","title":"pp-cover","image":null}}""".toByteArray())
                .apply { headers.contentType = MediaType.APPLICATION_JSON }
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart("/api/v1/userbooks")
                    .part(part)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
            ).andExpect(MockMvcResultMatchers.status().isOk)
        assertNull(bookService.findBookById(book.id!!).image)
        assertFalse(File(properties.files.images, book.image!!).exists())
    }

    @Test
    fun anUploadedCoverWinsOverANullImage() {
        val book = seedCover()
        val part =
            MockPart("book", """{"book":{"id":"${book.id}","title":"pp-cover","image":null}}""".toByteArray())
                .apply { headers.contentType = MediaType.APPLICATION_JSON }
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart("/api/v1/userbooks")
                    .file(MockMultipartFile("file", "new.png", "image/png", byteArrayOf(4, 5)))
                    .part(part)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
            ).andExpect(MockMvcResultMatchers.status().isOk)
        val image = bookService.findBookById(book.id!!).image!!
        assertTrue(image.endsWith(".png"))
        assertTrue(File(properties.files.images, image).exists())
    }

    @Test
    fun addingACoverlessBookWithANullImageLeavesTheImagesDirAlone() {
        val other = seedCover()
        val book = bookService.save(bookDto("pp-bare").copy(authors = emptyList()), null)
        coverBookIds.add(book.id!!)
        mvc
            .post("/api/v1/userbooks") {
                asUser(bob)
                json("""{"book":{"id":"${book.id}","title":"pp-bare","image":null}}""")
            }.andExpect { status { isOk() } }
        assertTrue(File(properties.files.images, other.image!!).exists())
    }

    @Test
    fun addingABookWithABadBodyIsRejected() {
        val cases =
            listOf(
                """{}""" to 400,
                """{"book":"x"}""" to 400,
                """{"book":{"title":"pp","pageCount":"abc"}}""" to 400,
                """{"book":{"id":"${UUID.randomUUID()}","title":"pp"}}""" to 404,
            )
        cases.forEach { (body, expected) ->
            mvc
                .post("/api/v1/userbooks") {
                    asUser(bob)
                    json(body)
                }.andExpect { status { isEqualTo(expected) } }
        }
    }

    @Test
    fun unreadableBookValueIsBadRequest() {
        val ub = seed()
        mvc
            .put("/api/v1/userbooks/${ub.id}") {
                asUser(alice)
                json("""{"book":{"pageCount":"abc"}}""")
            }.andExpect { status { isBadRequest() } }
    }
}
