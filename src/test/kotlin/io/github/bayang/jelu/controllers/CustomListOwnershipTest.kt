package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.dto.CustomListDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.service.CustomListService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.util.UUID

class CustomListOwnershipTest : OwnershipTestBase("cl") {
    @Autowired lateinit var customListService: CustomListService

    @Test
    fun anonymousCannotRemoveBooksFromLists() {
        mvc.post("/api/v1/custom-lists/remove") { json("""{"books":[],"tags":[]}""") }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun userCanRemoveBooksFromLists() {
        mvc
            .post("/api/v1/custom-lists/remove") {
                asUser(bob)
                json("""{"books":[],"tags":[]}""")
            }.andExpect { status { isNoContent() } }
    }

    private fun list(public: Boolean = false) =
        customListService.save(
            CustomListDto(
                id = null,
                name = "original",
                tags = "ownership-none",
                public = public,
                actionable = false,
                creationDate = null,
                modificationDate = null,
            ),
            alice.id!!,
        )

    private fun updateAs(
        user: UserDto,
        id: UUID?,
        name: String,
    ) = mvc.post("/api/v1/custom-lists") {
        asUser(user)
        json("""{"id":"$id","name":"$name","tags":"x","public":true,"actionable":false}""")
    }

    @Test
    fun otherCannotUpdate() {
        val l = list()
        updateAs(bob, l.id, "bob was here").andExpect { status { isForbidden() } }
        assertEquals("original", customListService.findById(l.id!!).name)
    }

    @Test
    fun otherCannotDelete() {
        val l = list()
        mvc.delete("/api/v1/custom-lists/${l.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        assertEquals(l.id, customListService.findById(l.id!!).id)
    }

    @Test
    fun otherCannotReadPrivate() {
        val l = list()
        mvc.get("/api/v1/custom-lists/${l.id}") { asUser(bob) }.andExpect { status { isForbidden() } }
        mvc.get("/api/v1/custom-lists/${l.id}/books") { asUser(bob) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun anonymousReadsPublicOnly() {
        val pub = list(public = true)
        mvc.get("/api/v1/custom-lists/${pub.id}").andExpect { status { isOk() } }
        mvc.get("/api/v1/custom-lists/${pub.id}/books").andExpect { status { isOk() } }
        mvc.get("/api/v1/custom-lists/${list().id}").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun ownerAndAdminCanReadUpdateDelete() {
        val l = list()
        mvc.get("/api/v1/custom-lists/${l.id}") { asUser(alice) }.andExpect { status { isOk() } }
        mvc.get("/api/v1/custom-lists/${l.id}/books") { asUser(alice) }.andExpect { status { isOk() } }
        updateAs(alice, l.id, "renamed").andExpect { status { isOk() } }
        mvc.get("/api/v1/custom-lists/${l.id}") { asUser(root) }.andExpect { status { isOk() } }
        mvc.delete("/api/v1/custom-lists/${l.id}") { asUser(root) }.andExpect { status { isNoContent() } }
    }
}
