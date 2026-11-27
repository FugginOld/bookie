package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.dto.CreateApiTokenDto
import io.github.bayang.jelu.dto.SeriesCreateDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.service.ApiTokenService
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.put
import java.util.UUID

class SharedDataOwnershipTest : OwnershipTestBase("sd") {
    @Autowired lateinit var apiTokenService: ApiTokenService

    // not tracked by the harness: its teardown fails on a book a test already deleted
    private fun book(): UUID = bookService.save(bookDto("sd-delete").copy(authors = emptyList()), null).id!!

    private fun token(user: UserDto): String =
        "Bearer " +
            apiTokenService
                .createToken(
                    CreateApiTokenDto(
                        name = "t-${UUID.randomUUID()}",
                        scopes = listOf("books:write", "reading:write", "reviews:write", "lists:write"),
                    ),
                    user.id!!,
                ).rawToken

    private fun assertKept(id: UUID) {
        assertDoesNotThrow { bookService.findBookById(id) }
        bookService.deleteBookById(id)
    }

    @Test
    fun anonymousCannotDeleteBook() {
        val id = book()
        mvc.delete("/api/v1/books/$id").andExpect { status { isUnauthorized() } }
        assertKept(id)
    }

    @Test
    fun userCannotDeleteBook() {
        val id = book()
        mvc.delete("/api/v1/books/$id") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertKept(id)
    }

    @Test
    fun adminTokenCannotDeleteBook() {
        val id = book()
        mvc.delete("/api/v1/books/$id") { header("Authorization", token(root)) }.andExpect { status { isForbidden() } }
        assertKept(id)
    }

    @Test
    fun adminCanDeleteBook() {
        val id = book()
        mvc.delete("/api/v1/books/$id") { asUser(root) }.andExpect { status { isNoContent() } }
        assertThrows(Exception::class.java) { bookService.findBookById(id) }
    }

    @Test
    fun adminTokenCannotUpdateOrDeleteUsers() {
        mvc
            .put("/api/v1/users/${bob.id}") {
                header("Authorization", token(root))
                json("""{"password":"changed"}""")
            }.andExpect { status { isForbidden() } }
        mvc.delete("/api/v1/users/${bob.id}") { header("Authorization", token(root)) }.andExpect { status { isForbidden() } }
        assertDoesNotThrow { userService.findUserById(bob.id!!) }
    }

    private fun ratedSeries(): UUID = bookService.saveSeries(SeriesCreateDto("sd-${UUID.randomUUID()}", 8.0, null), alice).id!!

    private fun assertRatingKept(id: UUID) {
        assertEquals(8.0, bookService.findSeriesRating(id, alice.id!!)?.rating)
        bookService.deleteSeriesById(id)
    }

    @Test
    fun anonymousCannotDeleteSeries() {
        val id = ratedSeries()
        mvc.delete("/api/v1/series/$id").andExpect { status { isUnauthorized() } }
        assertRatingKept(id)
    }

    @Test
    fun userCannotDeleteSeries() {
        val id = ratedSeries()
        mvc.delete("/api/v1/series/$id") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertRatingKept(id)
    }

    @Test
    fun adminTokenCannotDeleteSeries() {
        val id = ratedSeries()
        mvc.delete("/api/v1/series/$id") { header("Authorization", token(root)) }.andExpect { status { isForbidden() } }
        assertRatingKept(id)
    }

    @Test
    fun adminCanDeleteSeries() {
        val id = ratedSeries()
        mvc.delete("/api/v1/series/$id") { asUser(root) }.andExpect { status { isNoContent() } }
        assertThrows(Exception::class.java) { bookService.findSeriesById(id) }
        assertEquals(null, bookService.findSeriesRating(id, alice.id!!))
    }
}
