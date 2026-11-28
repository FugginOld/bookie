package io.github.bayang.jelu.controllers

import io.github.bayang.jelu.config.JeluProperties
import io.github.bayang.jelu.dao.ReadingEventType
import io.github.bayang.jelu.dto.CreateReadingEventDto
import io.github.bayang.jelu.dto.JeluUser
import io.github.bayang.jelu.dto.MonthStatsDto
import io.github.bayang.jelu.dto.ReadingEventDto
import io.github.bayang.jelu.dto.ReadingEventStatsDto
import io.github.bayang.jelu.dto.UpdateReadingEventDto
import io.github.bayang.jelu.dto.YearStatsDto
import io.github.bayang.jelu.dto.assertIsJeluUser
import io.github.bayang.jelu.errors.JeluAuthenticationException
import io.github.bayang.jelu.service.Owned
import io.github.bayang.jelu.service.Ownership
import io.github.bayang.jelu.service.ReadingEventService
import io.github.bayang.jelu.service.ReadingStats
import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

private val logger = KotlinLogging.logger {}

@RestController
@RequestMapping("/api/v1")
class ReadingEventsController(
    private val repository: ReadingEventService,
    private val properties: JeluProperties,
    private val ownership: Ownership,
) {
    @GetMapping(path = ["/reading-events"])
    fun readingEvents(
        @RequestParam(name = "eventTypes", required = false) eventTypes: List<ReadingEventType>?,
        @RequestParam(name = "userId", required = false) userId: UUID?,
        @RequestParam(name = "bookId", required = false) bookId: UUID?,
        @RequestParam(name = "startedAfter", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        startedAfter: LocalDate?,
        @RequestParam(name = "startedBefore", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        startedBefore: LocalDate?,
        @RequestParam(name = "endedAfter", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        endedAfter: LocalDate?,
        @RequestParam(name = "endedBefore", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        endedBefore: LocalDate?,
        @PageableDefault(page = 0, size = 20, direction = Sort.Direction.DESC, sort = ["modificationDate"]) @ParameterObject pageable:
            Pageable,
        principal: Authentication,
    ): Page<ReadingEventDto> {
        // without a userId, non-admins only see their own events
        val target =
            if (userId == null && !ownership.isAdmin(principal)) {
                ownership.callerId(principal) ?: throw JeluAuthenticationException("Resource unauthorized")
            } else {
                userId
            }
        if (target != null) ownership.checkOwner(target, principal)
        return repository.findAll(eventTypes, target, bookId, startedAfter, startedBefore, endedAfter, endedBefore, pageable)
    }

    @GetMapping(path = ["/reading-events/me"])
    fun myReadingEvents(
        @RequestParam(name = "eventTypes", required = false) eventTypes: List<ReadingEventType>?,
        @RequestParam(name = "bookId", required = false) bookId: UUID?,
        @RequestParam(name = "startedAfter", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        startedAfter: LocalDate?,
        @RequestParam(name = "startedBefore", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        startedBefore: LocalDate?,
        @RequestParam(name = "endedAfter", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        endedAfter: LocalDate?,
        @RequestParam(name = "endedBefore", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        endedBefore: LocalDate?,
        @PageableDefault(page = 0, size = 20, direction = Sort.Direction.DESC, sort = ["modificationDate"]) @ParameterObject pageable:
            Pageable,
        principal: Authentication,
    ): Page<ReadingEventDto> {
        assertIsJeluUser(principal.principal)
        return repository.findAll(
            eventTypes,
            (principal.principal as JeluUser).user.id,
            bookId,
            startedAfter,
            startedBefore,
            endedAfter,
            endedBefore,
            pageable,
        )
    }

    @PostMapping(path = ["/reading-events"])
    fun saveReadingEvent(
        @RequestBody @Valid
        event: CreateReadingEventDto,
        principal: Authentication,
    ): ReadingEventDto {
        logger.debug { "event creation request for ${principal.name}" }
        assertIsJeluUser(principal.principal)
        return repository.save(event, (principal.principal as JeluUser).user)
    }

    @PutMapping(path = ["/reading-events/{id}"])
    fun updateReadingEvent(
        @PathVariable("id")
        readingEventId: UUID,
        @RequestBody
        @Valid
        readingEvent: UpdateReadingEventDto,
        principal: Authentication,
    ): ReadingEventDto {
        ownership.check(Owned.READING_EVENT, readingEventId, principal)
        return repository.updateReadingEvent(readingEventId, readingEvent)
    }

    @ApiResponse(responseCode = "204", description = "Deleted the reading event")
    @DeleteMapping(path = ["/reading-events/{id}"])
    fun deleteEventById(
        @PathVariable("id")
        eventId: UUID,
        principal: Authentication,
    ): ResponseEntity<Unit> {
        ownership.check(Owned.READING_EVENT, eventId, principal)
        repository.deleteReadingEventById(eventId)
        return ResponseEntity.noContent().build()
    }

    @GetMapping(path = ["/stats"])
    fun stats(principal: Authentication): ResponseEntity<List<YearStatsDto>> =
        ResponseEntity.ok(ReadingStats.byYear(finishedOrDropped(principal)))

    @GetMapping(path = ["/stats/{year}"])
    fun statsForYear(
        @PathVariable("year") year: Int,
        principal: Authentication,
    ): ResponseEntity<List<MonthStatsDto>> = ResponseEntity.ok(ReadingStats.byMonth(year, finishedOrDropped(principal)))

    // every finished or dropped event of the caller; sorted by id so offset paging cannot skip or repeat rows
    private fun finishedOrDropped(principal: Authentication): List<ReadingEventStatsDto> {
        val events = mutableListOf<ReadingEventStatsDto>()
        var currentPage = 0
        do {
            val page =
                repository.findAllForStats(
                    listOf(ReadingEventType.FINISHED, ReadingEventType.DROPPED),
                    (principal.principal as JeluUser).user.id,
                    null,
                    null,
                    null,
                    null,
                    null,
                    PageRequest.of(currentPage++, 200, Sort.by("id")),
                )
            events.addAll(page.content)
        } while (!page.isEmpty)
        return events
    }

    @ApiResponse(description = "Return a list of years for which there are reading events")
    @GetMapping(path = ["/stats/years"])
    fun years(principal: Authentication): ResponseEntity<List<Int>> {
        val years =
            repository.findYears(
                listOf(ReadingEventType.FINISHED, ReadingEventType.DROPPED),
                (principal.principal as JeluUser).user.id,
                null,
            )
        return if (years != null && years.isNotEmpty()) {
            ResponseEntity.ok(years.sorted())
        } else {
            ResponseEntity.ok(emptyList())
        }
    }
}
