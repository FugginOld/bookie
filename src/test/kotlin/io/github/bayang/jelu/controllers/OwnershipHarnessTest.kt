package io.github.bayang.jelu.controllers

import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.get

class OwnershipHarnessTest : OwnershipTestBase("hn") {
    @Test
    fun anonymousIsRejected() {
        mvc.get("/api/v1/users/me").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun basicAuthSignsIn() {
        mvc.get("/api/v1/users/me") { asUser(alice) }.andExpect {
            status { isOk() }
            jsonPath("$.user.login") { value(alice.login) }
        }
    }
}
