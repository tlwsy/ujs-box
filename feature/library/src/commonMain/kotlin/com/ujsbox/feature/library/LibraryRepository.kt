package com.ujsbox.feature.library

import com.ujsbox.core.common.*
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val OVERVIEW = "library.overview.v1"
private const val FAVORITES = "library.favorites.v1"
private const val FAVORITE_SEATS = "library.favorite_seats.v1"
private const val REMINDERS = "library.reminders.v1"
private fun mapKey(id: Int) = "library.seatmap.v1.$id"

@Serializable
internal data class LibraryMapSnapshot(val layout: LibrarySeatLayout, val time: Long)

internal data class LibraryLocalState(
    val overview: LibraryCachedOverview?, val favoriteIds: Set<Int>, val previousAccess: String?,
    val favoriteSeats: List<FavoriteLibrarySeat>, val reminders: LibraryReminderSettings, val authorized: Boolean,
)

internal data class LibraryAccessChange(val generation: Long = 0, val expired: Boolean = false, val clearing: Boolean = false)

class LibraryRepository internal constructor(
    private val client: IsolatedHttpClient,
    secure: SecureStorage,
    private val cache: NamespacedCacheStore,
    private val diagnostics: DiagnosticLogStore? = null,
    sessionProvider: LibrarySessionProvider?,
) {
    constructor(
        client: IsolatedHttpClient, secure: SecureStorage, cache: NamespacedCacheStore, diagnostics: DiagnosticLogStore? = null,
    ) : this(client, secure, cache, diagnostics, null)

    private val credentials = LibraryCredentialStore(secure, sessionProvider)
    // Shared across ViewModels. Held from admission until the post-write reads finish.
    internal val mutationLock = Mutex()
    private val samples = LibrarySampleStore(cache)
    private val storage = Mutex()
    private val revision = MutableStateFlow(LibraryAccessChange())
    internal val access = revision.asStateFlow()

    private suspend fun api(owner: LibraryAccessChange) = guarded(owner) {
        TraceintApiClient(client, diagnostics, credentials.authorization())
    }

    private inline fun <reified T> read(key: String): T? {
        val raw = cache.read(StorageNamespace.LIBRARY, key) ?: return null
        return try {
            Json.decodeFromString<T>(raw)
        } catch (_: IllegalArgumentException) {
            null // Discard a corrupt cache entry and request a fresh copy.
        }
    }

    private suspend fun <T> guarded(owner: LibraryAccessChange, block: suspend () -> T): T = withContext(Dispatchers.Default) {
        storage.withLock {
            ensureActive()
            if (owner != revision.value || owner.clearing) throw CancellationException("Library session changed")
            block()
        }
    }

    internal suspend fun local(owner: LibraryAccessChange) = guarded(owner) {
        val grant = credentials.authorization()
        LibraryLocalState(
            read(OVERVIEW), read<Set<Int>>(FAVORITES).orEmpty(), credentials.previousAccess(),
            readSeats(), read<LibraryReminderSettings>(REMINDERS)?.sanitized() ?: LibraryReminderSettings(),
            grant != null,
        )
    }

    private fun readSeats() = read<List<FavoriteLibrarySeat>>(FAVORITE_SEATS).orEmpty()
        .filter { it.libId > 0 && it.seatKey.isNotBlank() }
        .distinctBy { it.libId to it.seatKey }.take(12)

    internal suspend fun toggleSeat(
        owner: LibraryAccessChange, id: Int, key: String, candidate: FavoriteLibrarySeat?,
    ) = guarded(owner) {
        val next = readSeats().toggle(id, key, candidate)
        cache.write(StorageNamespace.LIBRARY, FAVORITE_SEATS, Json.encodeToString(next))
        next
    }

    internal suspend fun saveSettings(owner: LibraryAccessChange, settings: LibraryReminderSettings) = guarded(owner) {
        cache.write(StorageNamespace.LIBRARY, REMINDERS, Json.encodeToString(settings.sanitized()))
    }

    internal suspend fun submit(
        owner: LibraryAccessChange, event: LibraryUiEvent, reservation: LibraryReservationSummary?,
    ) {
        val api = api(owner)
        currentCoroutineContext().ensureActive()
        when (event) {
            is LibraryUiEvent.ReserveSeat -> api.reserveSeat(event.libId, event.seatKey, event.mode)
            LibraryUiEvent.CancelReservation -> api.cancelReservation(requireNotNull(reservation))
            is LibraryUiEvent.HoldSeatAway -> api.holdSeatAway(event.awayKind)
            LibraryUiEvent.ReleaseSeat -> api.releaseSeat()
            else -> error("Unsupported library action")
        }
    }

    internal suspend fun favorites(owner: LibraryAccessChange, id: Int): Set<Int> = guarded(owner) {
        val ids = read<Set<Int>>(FAVORITES).orEmpty()
        val next = if (id in ids) ids - id else ids + id
        cache.write(StorageNamespace.LIBRARY, FAVORITES, Json.encodeToString(next))
        next
    }

    internal suspend fun overview(owner: LibraryAccessChange): LibraryOverview = withContext(Dispatchers.Default) {
        val result = api(owner).overview()
        guarded(owner) {
            credentials.verified(result.sessionInfo)
            cache.write(StorageNamespace.LIBRARY, OVERVIEW, Json.encodeToString(result.summary))
            samples.append(result.summary)
        }
        result
    }

    internal suspend fun cachedMap(owner: LibraryAccessChange, id: Int) = guarded(owner) {
        read<LibraryMapSnapshot>(mapKey(id))?.takeIf { it.layout.libId == id }
    }

    internal suspend fun layout(owner: LibraryAccessChange, id: Int, mine: String?): LibraryMapSnapshot =
        withContext(Dispatchers.Default) {
            val layout = api(owner).layout(id, mine)
            val result = LibraryMapSnapshot(layout, Clock.System.now().toEpochMilliseconds())
            // Preserve geometry, never the provider's seat keys or the identity of the user's seat.
            val sanitized = layout.copy(seats = layout.seats.map {
                it.copy(key = "cell-${it.x}-${it.y}", seatStatus =
                    if (it.seatStatus == LibrarySeatStatus.MY_SEAT) LibrarySeatStatus.OCCUPIED else it.seatStatus)
            })
            guarded(owner) {
                cache.write(StorageNamespace.LIBRARY, mapKey(id), Json.encodeToString(result.copy(layout = sanitized)))
            }
            result
        }

    internal suspend fun expire(owner: LibraryAccessChange) = guarded(owner) {
        try {
            credentials.expired()
        } finally {
            // Invalidate every observer even if secure storage is temporarily unavailable.
            revision.compareAndSet(owner, LibraryAccessChange(owner.generation + 1, expired = true))
        }
        Unit
    }

    internal suspend fun clear() {
        val next = revision.updateAndGet { LibraryAccessChange(it.generation + 1, clearing = true) }
        withContext(NonCancellable + Dispatchers.Default) {
            storage.withLock {
                try {
                    try { credentials.clear() } finally { cache.clear(StorageNamespace.LIBRARY) }
                } finally {
                    revision.compareAndSet(next, next.copy(clearing = false))
                }
            }
        }
    }
}

internal fun List<FavoriteLibrarySeat>.toggle(
    id: Int, key: String, candidate: FavoriteLibrarySeat?,
): List<FavoriteLibrarySeat> {
    val existing = find { it.libId == id && it.seatKey == key }
    if (existing != null) return this - existing
    return if (candidate == null) this else (listOf(candidate) + this).take(12)
}
