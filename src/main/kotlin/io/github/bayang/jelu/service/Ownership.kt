package io.github.bayang.jelu.service

import io.github.bayang.jelu.dao.BookQuote
import io.github.bayang.jelu.dao.CustomList
import io.github.bayang.jelu.dao.ReadingEvent
import io.github.bayang.jelu.dao.Review
import io.github.bayang.jelu.dao.Shelf
import io.github.bayang.jelu.dao.UserBook
import io.github.bayang.jelu.dao.UserMessage
import io.github.bayang.jelu.dto.JeluUser
import io.github.bayang.jelu.dto.ROLE_ADMIN
import io.github.bayang.jelu.errors.JeluAuthenticationException
import io.github.bayang.jelu.errors.JeluNotFoundException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Records that belong to one user. Book, author, tag and series data is shared and has no owner. */
enum class Owned {
    REVIEW,
    BOOK_QUOTE,
    READING_EVENT,
    USER_BOOK,
    CUSTOM_LIST,
    SHELF,
    USER_MESSAGE,
}

/**
 * Who may act on a user's record or library: its owner, or a caller holding ROLE_ADMIN.
 * Anonymous callers get 401, other users 403 (AccessDeniedException, answered by Spring Security), unknown ids 404.
 * API tokens never carry ROLE_ADMIN, so an admin's token only reaches the admin's own records.
 */
@Component
class Ownership {
    @Transactional
    fun check(
        kind: Owned,
        id: UUID,
        auth: Authentication?,
    ) {
        val owner = ownerOf(kind, id) ?: throw JeluNotFoundException("${kind.name.lowercase()} $id not found")
        checkOwner(owner, auth)
    }

    /** For reads keyed by a user id (another user's library) rather than a record id. */
    fun checkOwner(
        ownerId: UUID,
        auth: Authentication?,
    ) {
        val caller = callerId(auth) ?: throw JeluAuthenticationException("Resource unauthorized")
        if (caller != ownerId && !isAdmin(auth)) throw AccessDeniedException("Not the owner of this resource")
    }

    fun requireAdmin(auth: Authentication?) {
        callerId(auth) ?: throw JeluAuthenticationException("Resource unauthorized")
        if (!isAdmin(auth)) throw AccessDeniedException("Admin access required")
    }

    fun isAdmin(auth: Authentication?): Boolean = auth?.authorities?.any { it.authority == ROLE_ADMIN } == true

    fun callerId(auth: Authentication?): UUID? = (auth?.principal as? JeluUser)?.user?.id

    private fun ownerOf(
        kind: Owned,
        id: UUID,
    ): UUID? =
        when (kind) {
            Owned.REVIEW -> Review.findById(id)?.user
            Owned.BOOK_QUOTE -> BookQuote.findById(id)?.user
            Owned.READING_EVENT -> ReadingEvent.findById(id)?.userBook?.user
            Owned.USER_BOOK -> UserBook.findById(id)?.user
            Owned.CUSTOM_LIST -> CustomList.findById(id)?.user
            Owned.SHELF -> Shelf.findById(id)?.user
            Owned.USER_MESSAGE -> UserMessage.findById(id)?.user
        }?.id?.value
}
