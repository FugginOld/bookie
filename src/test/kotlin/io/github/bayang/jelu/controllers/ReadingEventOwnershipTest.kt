package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dto.CreateReadingEventDto
import io.github.bayang.jelu.dto.ReadingEventDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.errors.JeluAuthenticationException
import io.github.bayang.jelu.service.ReadingEventService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.Pageable
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import java.time.OffsetDateTime
import java.util.UUID

class ReadingEventOwnershipTest : OwnershipTestBase("re") {
    @Autowired lateinit var readingEventService: ReadingEventService

    @Autowired lateinit var controller: ReadingEventsController

    private fun event(): ReadingEventDto =
        readingEventService.save(
            CreateReadingEventDto(ReadingEventType.CURRENTLY_READING, newUserBook(alice).book.id, OffsetDateTime.now(), null),
            alice,
        )

    private fun find(id: UUID): ReadingEventDto? =
        readingEventService
            .findAll(null, alice.id, null, null, null, null, null, Pageable.ofSize(200))
            .content
            .firstOrNull { it.id == id }

    @Test
    fun otherCannotUpdate() {
        val e = event()
        mvc
            .put("/api/v1/reading-events/${e.id}") {
                asUser(bob)
                json("""{"eventType":"DROPPED"}""")
            }.andExpect { status { isForbidden() } }
        assertEquals(ReadingEventType.CURRENTLY_READING, find(e.id!!)!!.eventType)
    }

    @Test
    fun otherCannotDelete() {
        val e = event()
        mvc.delete("/api/v1/reading-events/${e.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertNotNull(find(e.id!!))
    }

    @Test
    fun ownerCanDelete() {
        mvc.delete("/api/v1/reading-events/${event().id}") { asUser(alice) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun adminCanDelete() {
        mvc.delete("/api/v1/reading-events/${event().id}") { asUser(root) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun anonymousIsRejected() {
        val e = event()
        mvc.put("/api/v1/reading-events/${e.id}") { json("""{"eventType":"DROPPED"}""") }.andExpect { status { isUnauthorized() } }
        mvc.delete("/api/v1/reading-events/${e.id}").andExpect { status { isUnauthorized() } }
    }

    private fun ids(
        user: UserDto?,
        query: String,
    ): String =
        mvc
            .get("/api/v1/reading-events?$query&size=200") { asUser(user) }
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    @Test
    fun otherCannotListByUserId() {
        mvc.get("/api/v1/reading-events?userId=${alice.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun defaultListIsOwnOnly() {
        val e = event()
        assertFalse(ids(bob, "bookId=${e.userBook.book.id}").contains(e.id.toString()))
        assertFalse(ids(bob, "eventTypes=CURRENTLY_READING").contains(e.id.toString()))
    }

    @Test
    fun ownerCanList() {
        val e = event()
        assertTrue(ids(alice, "userId=${alice.id}").contains(e.id.toString()))
    }

    @Test
    fun adminCanList() {
        val e = event()
        assertTrue(ids(root, "userId=${alice.id}").contains(e.id.toString()))
        assertTrue(ids(root, "eventTypes=CURRENTLY_READING").contains(e.id.toString()))
    }

    @Test
    fun anonymousCannotList() {
        mvc.get("/api/v1/reading-events").andExpect { status { isUnauthorized() } }
    }

    // the filter chain never lets such a principal through, so call the controller directly
    @Test
    fun listFailsClosedWithoutJeluUser() {
        assertThrows<JeluAuthenticationException> {
            controller.readingEvents(null, null, null, null, null, null, null, Pageable.ofSize(1), TestingAuthenticationToken("x", "y"))
        }
    }

    private fun updateAs(user: UserDto) {
        val e = event()
        mvc
            .put("/api/v1/reading-events/${e.id}") {
                asUser(user)
                json("""{"eventType":"DROPPED"}""")
            }.andExpect { status { isOk() } }
        assertEquals(ReadingEventType.DROPPED, find(e.id!!)!!.eventType)
    }

    @Test
    fun ownerCanUpdate() {
        updateAs(alice)
    }

    @Test
    fun adminCanUpdate() {
        updateAs(root)
    }
}
