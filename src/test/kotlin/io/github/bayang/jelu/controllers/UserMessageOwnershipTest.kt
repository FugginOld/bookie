package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dao.MessageCategory
import io.github.bayang.jelu.dto.CreateUserMessageDto
import io.github.bayang.jelu.service.UserMessageService
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.Pageable
import org.springframework.test.web.servlet.put
import java.util.UUID

class UserMessageOwnershipTest : OwnershipTestBase("um") {
    @Autowired lateinit var userMessageService: UserMessageService

    private fun message() = userMessageService.save(CreateUserMessageDto("hello", null, MessageCategory.INFO), alice)

    private fun isRead(id: UUID) =
        userMessageService
            .find(alice, null, null, Pageable.ofSize(200))
            .content
            .first { it.id == id }
            .read

    @Test
    fun otherCannotUpdate() {
        val m = message()
        mvc
            .put("/api/v1/user-messages/${m.id}") {
                asUser(bob)
                json("""{"read":true}""")
            }.andExpect { status { isForbidden() } }
        assertFalse(isRead(m.id!!))
    }

    @Test
    fun ownerCanUpdate() {
        val m = message()
        mvc
            .put("/api/v1/user-messages/${m.id}") {
                asUser(alice)
                json("""{"read":true}""")
            }.andExpect { status { isOk() } }
        assertTrue(isRead(m.id!!))
    }

    @Test
    fun adminCanUpdate() {
        mvc
            .put("/api/v1/user-messages/${message().id}") {
                asUser(root)
                json("""{"read":true}""")
            }.andExpect { status { isOk() } }
    }

    @Test
    fun anonymousIsRejected() {
        mvc.put("/api/v1/user-messages/${message().id}") { json("""{"read":true}""") }.andExpect { status { isUnauthorized() } }
    }
}
