package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dto.CreateShelfDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.service.ShelfService
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import java.util.UUID

class ShelfOwnershipTest : OwnershipTestBase("sh") {
    @Autowired lateinit var shelfService: ShelfService

    private fun shelf() = shelfService.save(CreateShelfDto(name = "shelf-${UUID.randomUUID()}", targetId = UUID.randomUUID()), alice)

    @Test
    fun otherCannotRead() {
        mvc.get("/api/v1/shelves/${shelf().id}") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun otherCannotDelete() {
        val s = shelf()
        mvc.delete("/api/v1/shelves/${s.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertDoesNotThrow { shelfService.findById(s.id!!) }
    }

    private fun readAndDeleteAs(user: UserDto) {
        val s = shelf()
        mvc.get("/api/v1/shelves/${s.id}") { asUser(user) }.andExpect { status { isOk() } }
        mvc.delete("/api/v1/shelves/${s.id}") { asUser(user) }.andExpect { status { isNoContent() } }
    }

    @Test
    fun ownerCanReadAndDelete() {
        readAndDeleteAs(alice)
    }

    @Test
    fun adminCanReadAndDelete() {
        readAndDeleteAs(root)
    }

    @Test
    fun anonymousIsRejected() {
        val s = shelf()
        mvc.get("/api/v1/shelves/${s.id}").andExpect { status { isUnauthorized() } }
        mvc.delete("/api/v1/shelves/${s.id}").andExpect { status { isUnauthorized() } }
    }
}
