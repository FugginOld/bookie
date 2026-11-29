package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.createUserBookDto
import io.github.bayang.jelu.dto.BookCreateDto
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.dto.CreateUserDto
import io.github.bayang.jelu.dto.UserBookLightDto
import io.github.bayang.jelu.dto.UserDto
import io.github.bayang.jelu.service.BookService
import io.github.bayang.jelu.service.UserService
import jakarta.servlet.Filter
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.util.Base64
import java.util.UUID

const val TEST_PASSWORD = "1234"

/**
 * HTTP-level harness: the real security filter chain in front of MockMvc and three users,
 * alice (owns the records), bob (another user) and root (admin). spring-security-test and
 * spring-boot-webmvc-test are not on the classpath, so MockMvc is built by hand.
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class OwnershipTestBase(
    private val prefix: String,
) {
    @Autowired lateinit var wac: WebApplicationContext

    @Autowired
    @Qualifier("springSecurityFilterChain")
    lateinit var securityFilterChain: Filter

    @Autowired lateinit var userService: UserService

    @Autowired lateinit var bookService: BookService

    lateinit var mvc: MockMvc
    lateinit var alice: UserDto
    lateinit var bob: UserDto
    lateinit var root: UserDto
    private val bookIds = mutableListOf<UUID>()

    @BeforeAll
    fun setUpHarness() {
        mvc = MockMvcBuilders.webAppContextSetup(wac).addFilters<DefaultMockMvcBuilder>(securityFilterChain).build()
        alice = userService.save(CreateUserDto(login = "$prefix-alice", password = TEST_PASSWORD, admin = false))
        bob = userService.save(CreateUserDto(login = "$prefix-bob", password = TEST_PASSWORD, admin = false))
        root = userService.save(CreateUserDto(login = "$prefix-root", password = TEST_PASSWORD, admin = true))
    }

    @AfterAll
    fun tearDownHarness() {
        listOf(alice, bob, root).forEach { userService.deleteUser(it.id!!) }
        bookIds.forEach { bookService.deleteBookById(it) }
    }

    fun newBook(): BookDto = bookService.save(bookDto("$prefix-book").copy(authors = emptyList()), null).also { bookIds.add(it.id!!) }

    fun newUserBook(
        owner: UserDto,
        book: BookCreateDto = bookDto("$prefix-userbook").copy(authors = emptyList()),
    ): UserBookLightDto =
        bookService
            .save(createUserBookDto(book), owner, null)
            .also { bookIds.add(it.book.id!!) }

    fun basicAuth(user: UserDto): String = "Basic " + Base64.getEncoder().encodeToString("${user.login}:$TEST_PASSWORD".toByteArray())

    fun MockHttpServletRequestDsl.asUser(user: UserDto?) {
        if (user != null) header(HttpHeaders.AUTHORIZATION, basicAuth(user))
    }

    fun MockHttpServletRequestDsl.json(body: String) {
        contentType = MediaType.APPLICATION_JSON
        content = body
    }
}
