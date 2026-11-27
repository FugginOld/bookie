package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dao.Visibility
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.BookQuoteDto
import io.github.bayang.jelu.dto.CreateBookQuoteDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.service.BookQuoteService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put

class BookQuoteOwnershipTest : OwnershipTestBase("bq") {
    @Autowired lateinit var bookQuoteService: BookQuoteService

    lateinit var book: BookDto

    @BeforeAll
    fun setUpBook() {
        book = newBook()
    }

    private fun quote(visibility: Visibility = Visibility.PRIVATE): BookQuoteDto =
        bookQuoteService.save(
            CreateBookQuoteDto(text = "original", visibility = visibility, bookId = book.id!!, position = null),
            alice,
        )

    @Test
    fun otherCannotUpdate() {
        val q = quote(visibility = Visibility.PUBLIC)
        mvc
            .put("/api/v1/book-quotes/${q.id}") {
                asUser(bob)
                json("""{"text":"bob was here"}""")
            }.andExpect { status { isForbidden() } }
        assertEquals("original", bookQuoteService.findById(q.id!!).text)
    }

    @Test
    fun otherCannotDelete() {
        val q = quote(visibility = Visibility.PUBLIC)
        mvc.delete("/api/v1/book-quotes/${q.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertEquals(q.id, bookQuoteService.findById(q.id!!).id)
    }

    @Test
    fun otherCannotReadPrivate() {
        mvc.get("/api/v1/book-quotes/${quote().id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun ownerCanDelete() {
        mvc.delete("/api/v1/book-quotes/${quote().id}") { asUser(alice) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun otherReadsPublic() {
        mvc.get("/api/v1/book-quotes/${quote(visibility = Visibility.PUBLIC).id}") { asUser(bob) }.andExpect { status { isOk() } }
    }

    @Test
    fun adminCanReadUpdateDelete() {
        val q = quote()
        mvc.get("/api/v1/book-quotes/${q.id}") { asUser(root) }.andExpect { status { isOk() } }
        mvc
            .put("/api/v1/book-quotes/${q.id}") {
                asUser(root)
                json("""{"text":"moderated"}""")
            }.andExpect { status { isOk() } }
        assertEquals("moderated", bookQuoteService.findById(q.id!!).text)
        mvc.delete("/api/v1/book-quotes/${q.id}") { asUser(root) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun anonymousIsRejected() {
        val q = quote(visibility = Visibility.PUBLIC)
        mvc.get("/api/v1/book-quotes/${q.id}").andExpect { status { isUnauthorized() } }
        mvc.put("/api/v1/book-quotes/${q.id}") { json("""{"text":"x"}""") }.andExpect { status { isUnauthorized() } }
        mvc.delete("/api/v1/book-quotes/${q.id}").andExpect { status { isUnauthorized() } }
    }

    private fun listAs(
        user: UserDto?,
        query: String,
    ): String =
        mvc
            .get("/api/v1/book-quotes?$query&size=200") { asUser(user) }
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    @Test
    fun listHidesOthersPrivate() {
        val priv = quote()
        val pub = quote(visibility = Visibility.PUBLIC)
        val all = listAs(bob, "bookId=${book.id}")
        assertTrue(all.contains(pub.id.toString()))
        assertFalse(all.contains(priv.id.toString()))
        assertFalse(listAs(bob, "userId=${alice.id}&visibility=PRIVATE").contains(priv.id.toString()))
    }

    @Test
    fun adminListHidesOthersPrivate() {
        val priv = quote()
        assertFalse(listAs(root, "bookId=${book.id}").contains(priv.id.toString()))
    }

    @Test
    fun listShowsOwnPrivate() {
        val priv = quote()
        assertTrue(listAs(alice, "bookId=${book.id}").contains(priv.id.toString()))
    }
}
