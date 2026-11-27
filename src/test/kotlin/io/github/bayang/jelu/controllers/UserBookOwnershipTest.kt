package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dto.UserDto
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import java.util.UUID

class UserBookOwnershipTest : OwnershipTestBase("ub") {
    private fun notes(id: UUID) = bookService.findUserBookById(id).personalNotes

    @Test
    fun otherCannotUpdate() {
        val ub = newUserBook(alice)
        val before = notes(ub.id!!)
        mvc
            .put("/api/v1/userbooks/${ub.id}") {
                asUser(bob)
                json("""{"personalNotes":"bob was here"}""")
            }.andExpect { status { isForbidden() } }
        assertEquals(before, notes(ub.id!!))
    }

    @Test
    fun otherCannotUpdateMultipart() {
        val ub = newUserBook(alice)
        val before = notes(ub.id!!)
        val part =
            MockPart(
                "book",
                """{"personalNotes":"bob was here"}""".toByteArray(),
            ).apply { headers.contentType = MediaType.APPLICATION_JSON }
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart(HttpMethod.PUT, "/api/v1/userbooks/{id}", ub.id)
                    .part(part)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
            ).andExpect(MockMvcResultMatchers.status().isForbidden)
        assertEquals(before, notes(ub.id!!))
    }

    @Test
    fun otherCannotDelete() {
        val ub = newUserBook(alice)
        mvc.delete("/api/v1/userbooks/${ub.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertDoesNotThrow { bookService.findUserBookById(ub.id!!) }
    }

    private fun updateAndDeleteAs(user: UserDto) {
        val ub = newUserBook(alice)
        mvc
            .put("/api/v1/userbooks/${ub.id}") {
                asUser(user)
                json("""{"personalNotes":"edit by ${user.login}"}""")
            }.andExpect { status { isOk() } }
        assertEquals("edit by ${user.login}", notes(ub.id!!))
        mvc.delete("/api/v1/userbooks/${ub.id}") { asUser(user) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun ownerCanUpdateAndDelete() {
        updateAndDeleteAs(alice)
    }

    @Test
    fun adminCanUpdateAndDelete() {
        updateAndDeleteAs(root)
    }

    @Test
    fun anonymousIsRejected() {
        val ub = newUserBook(alice)
        mvc.put("/api/v1/userbooks/${ub.id}") { json("""{"personalNotes":"x"}""") }.andExpect { status { isUnauthorized() } }
        mvc.delete("/api/v1/userbooks/${ub.id}").andExpect { status { isUnauthorized() } }
    }

    private fun bulkToRead(
        user: UserDto,
        vararg ids: UUID?,
        toRead: Boolean = true,
    ) = mvc.put("/api/v1/userbooks") {
        asUser(user)
        json("""{"ids":[${ids.joinToString { "\"$it\"" }}],"toRead":$toRead}""")
    }

    @Test
    fun otherCannotBulkEdit() {
        val ub = newUserBook(alice)
        bulkToRead(bob, ub.id).andExpect { status { isForbidden() } }
        assertEquals(false, bookService.findUserBookById(ub.id!!).toRead)
    }

    @Test
    fun bulkEditIsAllOrNothing() {
        val mine = newUserBook(bob)
        val theirs = newUserBook(alice)
        bulkToRead(bob, mine.id, theirs.id).andExpect { status { isForbidden() } }
        assertEquals(false, bookService.findUserBookById(mine.id!!).toRead)
    }

    @Test
    fun ownerAndAdminCanBulkEdit() {
        val ub = newUserBook(alice)
        bulkToRead(alice, ub.id).andExpect { status { isOk() } }
        assertEquals(true, bookService.findUserBookById(ub.id!!).toRead)
        bulkToRead(root, ub.id, toRead = false).andExpect { status { isOk() } }
        assertEquals(false, bookService.findUserBookById(ub.id!!).toRead)
    }

    @Test
    fun bulkEditWithUnknownIdIsNotFoundAndChangesNothing() {
        val ub = newUserBook(alice)
        bulkToRead(alice, ub.id, UUID.randomUUID()).andExpect { status { isNotFound() } }
        assertEquals(false, bookService.findUserBookById(ub.id!!).toRead)
    }

    private fun bodyAs(
        user: UserDto,
        url: String,
    ): String =
        mvc
            .get(url) { asUser(user) }
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    @Test
    fun otherCannotReadById() {
        mvc.get("/api/v1/userbooks/${newUserBook(alice).id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun otherCannotListByUserId() {
        mvc.get("/api/v1/userbooks?userId=${alice.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun ownerAndAdminReadById() {
        val ub = newUserBook(alice)
        mvc.get("/api/v1/userbooks/${ub.id}") { asUser(alice) }.andExpect { status { isOk() } }
        mvc.get("/api/v1/userbooks/${ub.id}") { asUser(root) }.andExpect { status { isOk() } }
    }

    @Test
    fun ownerAndAdminList() {
        val ub = newUserBook(alice)
        assertTrue(bodyAs(alice, "/api/v1/userbooks?size=200").contains(ub.id.toString()))
        assertTrue(bodyAs(root, "/api/v1/userbooks?userId=${alice.id}&size=200").contains(ub.id.toString()))
    }

    @Test
    fun byBookIsOwnOnly() {
        val ub = newUserBook(alice)
        assertFalse(bodyAs(bob, "/api/v1/userbooks?bookId=${ub.book.id}&size=200").contains(ub.id.toString()))
    }

    @Test
    fun anonymousCannotListBookUsers() {
        mvc.get("/api/v1/books/${newUserBook(alice).book.id}/users").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun otherCannotListBookUsers() {
        mvc.get("/api/v1/books/${newUserBook(alice).book.id}/users") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun adminCanListBookUsers() {
        assertTrue(bodyAs(root, "/api/v1/books/${newUserBook(alice).book.id}/users").contains(alice.login))
    }
}
