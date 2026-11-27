package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dao.Visibility
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.CreateApiTokenDto
import io.github.bayang.jelu.dto.CreateReviewDto
import io.github.bayang.jelu.dto.ReviewDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.errors.JeluNotFoundException
import io.github.bayang.jelu.service.ApiTokenService
import io.github.bayang.jelu.service.ReviewService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.util.UUID

class ReviewOwnershipTest : OwnershipTestBase("rv") {
    @Autowired lateinit var reviewService: ReviewService

    @Autowired lateinit var apiTokenService: ApiTokenService

    lateinit var book: BookDto

    @BeforeAll
    fun setUpBook() {
        book = newBook()
    }

    private fun review(
        owner: UserDto = alice,
        visibility: Visibility = Visibility.PRIVATE,
    ): ReviewDto =
        reviewService.save(
            CreateReviewDto(reviewDate = null, text = "original", rating = 5.0, visibility = visibility, bookId = book.id!!),
            owner,
        )

    @Test
    fun anonymousCannotUpdate() {
        val r = review(visibility = Visibility.PUBLIC)
        mvc.put("/api/v1/reviews/${r.id}") { json("""{"text":"defaced"}""") }.andExpect { status { isUnauthorized() } }
        assertEquals("original", reviewService.findById(r.id!!).text)
    }

    @Test
    fun anonymousCannotDelete() {
        val r = review(visibility = Visibility.PUBLIC)
        mvc.delete("/api/v1/reviews/${r.id}").andExpect { status { isUnauthorized() } }
        assertEquals(r.id, reviewService.findById(r.id!!).id)
    }

    @Test
    fun anonymousCannotCreate() {
        mvc
            .post("/api/v1/reviews") { json("""{"text":"x","rating":5.0,"visibility":"PUBLIC","bookId":"${book.id}"}""") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun anonymousReadsPublic() {
        val r = review(visibility = Visibility.PUBLIC)
        mvc.get("/api/v1/reviews/${r.id}").andExpect { status { isOk() } }
        mvc.get("/api/v1/reviews?bookId=${book.id}").andExpect { status { isOk() } }
    }

    @Test
    fun anonymousCannotReadPrivate() {
        val r = review()
        mvc.get("/api/v1/reviews/${r.id}").andExpect { status { isUnauthorized() } }
    }

    private fun token(user: UserDto): String =
        "Bearer " +
            apiTokenService
                .createToken(
                    CreateApiTokenDto(name = "t-${UUID.randomUUID()}", scopes = listOf("reviews:write")),
                    user.id!!,
                ).rawToken

    @Test
    fun ownerCanDelete() {
        mvc.delete("/api/v1/reviews/${review().id}") { asUser(alice) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun otherCannotUpdate() {
        val r = review(visibility = Visibility.PUBLIC)
        mvc
            .put("/api/v1/reviews/${r.id}") {
                asUser(bob)
                json("""{"text":"bob was here","visibility":"PUBLIC"}""")
            }.andExpect { status { isForbidden() } }
        assertEquals("original", reviewService.findById(r.id!!).text)
    }

    @Test
    fun otherCannotDelete() {
        val r = review(visibility = Visibility.PUBLIC)
        mvc.delete("/api/v1/reviews/${r.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertEquals(r.id, reviewService.findById(r.id!!).id)
    }

    @Test
    fun unknownIdIsNotFound() {
        val result =
            mvc
                .put("/api/v1/reviews/${UUID.randomUUID()}") {
                    asUser(alice)
                    json("""{"text":"x"}""")
                }.andExpect { status { isNotFound() } }
                .andReturn()
        // the repository also 404s on a missing row, so pin the answer to the ownership check
        assertTrue(result.resolvedException is JeluNotFoundException)
    }

    @Test
    fun otherCannotReadPrivate() {
        mvc.get("/api/v1/reviews/${review().id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun otherReadsPublic() {
        mvc.get("/api/v1/reviews/${review(visibility = Visibility.PUBLIC).id}") { asUser(bob) }.andExpect { status { isOk() } }
    }

    @Test
    fun adminCanReadUpdateDelete() {
        val r = review()
        mvc.get("/api/v1/reviews/${r.id}") { asUser(root) }.andExpect { status { isOk() } }
        mvc
            .put("/api/v1/reviews/${r.id}") {
                asUser(root)
                json("""{"text":"moderated"}""")
            }.andExpect { status { isOk() } }
        assertEquals("moderated", reviewService.findById(r.id!!).text)
        mvc.delete("/api/v1/reviews/${r.id}") { asUser(root) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun ownerTokenCanDelete() {
        mvc.delete("/api/v1/reviews/${review().id}") { header("Authorization", token(alice)) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun adminTokenIsNotAdmin() {
        val r = review()
        mvc.delete("/api/v1/reviews/${r.id}") { header("Authorization", token(root)) }.andExpect { status { isForbidden() } }
        assertEquals(r.id, reviewService.findById(r.id!!).id)
    }

    private fun listAs(
        user: UserDto?,
        query: String,
    ): String =
        mvc
            .get("/api/v1/reviews?$query&size=200") { asUser(user) }
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    @Test
    fun listHidesOthersPrivate() {
        val priv = review()
        val pub = review(visibility = Visibility.PUBLIC)
        val all = listAs(bob, "bookId=${book.id}")
        assertTrue(all.contains(pub.id.toString()))
        assertFalse(all.contains(priv.id.toString()))
        assertFalse(listAs(bob, "userId=${alice.id}&visibility=PRIVATE").contains(priv.id.toString()))
    }

    @Test
    fun adminListHidesOthersPrivate() {
        val priv = review()
        assertFalse(listAs(root, "bookId=${book.id}").contains(priv.id.toString()))
    }

    @Test
    fun listShowsOwnPrivate() {
        val priv = review()
        assertTrue(listAs(alice, "bookId=${book.id}").contains(priv.id.toString()))
    }

    @Test
    fun anonymousListHidesPrivate() {
        val priv = review()
        assertFalse(listAs(null, "bookId=${book.id}").contains(priv.id.toString()))
    }
}
