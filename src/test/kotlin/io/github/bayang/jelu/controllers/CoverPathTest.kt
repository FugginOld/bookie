package io.github.bayang.jelu.controllers

import com.jayway.jsonpath.JsonPath
import io.github.bayang.jelu.bookDto
import io.github.bayang.jelu.config.JeluProperties
import io.github.bayang.jelu.dto.BookDto
import io.github.bayang.jelu.service.FileManager
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import java.io.File
import java.util.UUID
import kotlin.io.path.invariantSeparatorsPathString

// a client string must never make the server delete, move or rename a file outside the images dir
class CoverPathTest : OwnershipTestBase("cp") {
    @Autowired lateinit var properties: JeluProperties

    @Autowired lateinit var fileManager: FileManager

    private val bookIds = mutableSetOf<UUID>()
    private val authorIds = mutableSetOf<UUID>()

    // stands in for any file the server can write. Under build/, since the test images dir is the temp dir
    private val victim = File("build/cp-victim.txt").absoluteFile

    private val escape by lazy {
        File(properties.files.images)
            .absoluteFile
            .toPath()
            .relativize(victim.toPath())
            .invariantSeparatorsPathString
    }

    @BeforeEach
    fun writeVictim() = victim.writeText("x")

    @AfterEach
    fun removeVictim() {
        victim.delete()
    }

    @AfterAll
    fun deleteSeeded() {
        bookIds.forEach { bookService.deleteBookById(it) }
        authorIds.forEach { bookService.deleteAuthorById(it) }
    }

    private fun upload() = MockMultipartFile("file", "c.jpg", "image/jpeg", byteArrayOf(1, 2, 3))

    private fun jsonPart(
        name: String,
        body: String,
    ) = MockPart(name, body.toByteArray()).apply { headers.contentType = MediaType.APPLICATION_JSON }

    private fun seedBook(cover: MockMultipartFile? = null): BookDto =
        bookService.save(bookDto("cp-book").copy(authors = emptyList()), cover).also { bookIds.add(it.id!!) }

    private fun addNewBookWithUpload(image: String) {
        val response =
            mvc
                .perform(
                    MockMvcRequestBuilders
                        .multipart("/api/v1/userbooks")
                        .file(upload())
                        .part(jsonPart("book", """{"book":{"title":"cp-new","image":"$image"}}"""))
                        .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
                ).andExpect(MockMvcResultMatchers.status().isOk)
                .andReturn()
                .response
        bookIds.add(UUID.fromString(JsonPath.read(response.contentAsString, "$.book.id")))
    }

    private fun seedAuthor(image: String): UUID {
        val response =
            mvc
                .post("/api/v1/authors") {
                    asUser(bob)
                    json("""{"name":"cp-${UUID.randomUUID()}","image":"$image"}""")
                }.andExpect { status { isOk() } }
                .andReturn()
                .response
        return UUID.fromString(JsonPath.read<String>(response.contentAsString, "$.id")).also { authorIds.add(it) }
    }

    private fun assertVictimUntouched() {
        assertTrue(victim.exists(), "file outside the images dir is gone")
        assertEquals("x", victim.readText())
    }

    @Test
    fun addingANewBookLeavesAFileItsImagePointsAtAlone() {
        addNewBookWithUpload(escape)
        assertVictimUntouched()
    }

    @Test
    fun addingANewBookLeavesAnotherBooksCoverAlone() {
        val cover = seedBook(upload()).image!!
        addNewBookWithUpload(cover)
        assertTrue(File(properties.files.images, cover).exists())
    }

    @Test
    fun deleteImageOnlyTakesABareName() {
        assertFalse(fileManager.deleteImage(escape))
        assertFalse(fileManager.deleteImage(victim.absolutePath))
        assertFalse(fileManager.deleteImage(""))
        assertVictimUntouched()
        assertTrue(File(properties.files.images).isDirectory)
    }

    @Test
    fun replacingAnAuthorImageDoesNotMoveOutsideTheImagesDir() {
        val id = seedAuthor(escape)
        mvc
            .perform(
                MockMvcRequestBuilders
                    .multipart(HttpMethod.PUT, "/api/v1/authors/{id}", id)
                    .file(upload())
                    .part(jsonPart("author", "{}"))
                    .header(HttpHeaders.AUTHORIZATION, basicAuth(bob)),
            ).andExpect(MockMvcResultMatchers.status().isOk)
        assertVictimUntouched()
    }

    @Test
    fun aMetadataImportNameCannotRenameOutsideTheImagesDir() {
        // lets the ".." resolve on linux too, where every segment before it must exist
        val dir = File(properties.files.images, "meta-import-cp-dir").apply { mkdirs() }
        try {
            mvc
                .put("/api/v1/books/${seedBook().id}") {
                    asUser(bob)
                    json("""{"image":"${dir.name}/../$escape"}""")
                }.andExpect { status { isOk() } }
            assertVictimUntouched()
        } finally {
            dir.delete()
        }
    }

    @Test
    fun aMetadataImportCoverIsStillTakenOver() {
        val imported = File(properties.files.images, "meta-import-cp.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val id = seedBook().id!!
        mvc
            .put("/api/v1/books/$id") {
                asUser(bob)
                json("""{"image":"${imported.name}"}""")
            }.andExpect { status { isOk() } }
        val image = bookService.findBookById(id).image!!
        assertTrue(File(properties.files.images, image).exists())
        assertTrue(!imported.exists())
    }
}
