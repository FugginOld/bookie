package io.github.bayang.jelu.controllers

import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.get

// GET /books and GET /custom-lists sit under the anonymous GET rules but list the caller's own library
class BookListAccessTest : OwnershipTestBase("bl") {
    @Test
    fun anonymousCannotListBooks() {
        mvc.get("/api/v1/books").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun anonymousCannotListCustomLists() {
        mvc.get("/api/v1/custom-lists").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun userListsBooksAndCustomLists() {
        mvc.get("/api/v1/books") { asUser(bob) }.andExpect { status { isOk() } }
        mvc.get("/api/v1/custom-lists") { asUser(bob) }.andExpect { status { isOk() } }
    }

    @Test
    fun anonymousStillReadsABookAndPublishers() {
        val id = newBook().id
        mvc.get("/api/v1/books/$id").andExpect { status { isOk() } }
        mvc.get("/api/v1/books/publishers").andExpect { status { isOk() } }
    }
}
