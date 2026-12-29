package com.ujsbox.feature.feedback

import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace

internal const val LEGACY_RELAY = "https://ujsbox-feedback.forupage.workers.dev"
internal const val PRODUCTION_RELAY = "https://ujsbox-feedback.487965.xyz"

internal val FeedbackRelaySettingsState.adoptLegacy: Boolean
    get() = debugOverrideUrl == null && effectiveBaseUrl == PRODUCTION_RELAY

// Even an override pointing at the new host must not create a production identity before adoption.
internal val FeedbackRelaySettingsState.storageOrigin: String
    get() = when (debugOverrideUrl) {
        LEGACY_RELAY, PRODUCTION_RELAY -> "debug.$debugOverrideUrl"
        else -> effectiveBaseUrl.orEmpty()
    }

private val identityFormat = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}:[0-9a-f]{64}")

internal suspend fun SecureStorage.legacyIdentity(): String? =
    read(StorageNamespace.FEEDBACK, "anonymous.v1.$LEGACY_RELAY")?.takeIf(identityFormat::matches)

internal fun LocalData.adoptHistory(): LocalData {
    val source = byOrigin[LEGACY_RELAY] ?: return this
    val target = byOrigin[PRODUCTION_RELAY] ?: Records()
    val merged = target.tickets.toMutableList()
    for (old in source.tickets) {
        val index = merged.indexOfFirst {
            it.localId == old.localId || (old.remoteFeedbackId != null && it.remoteFeedbackId == old.remoteFeedbackId)
        }
        if (index < 0) {
            // Only the new origin can provide fresh, validated capability URLs.
            merged += old.copy(attachments = old.attachments.map { it.copy(url = null) })
        } else {
            val current = merged[index]
            val sent = current.comments.mapNotNull { it.clientCommentId }.toSet()
            merged[index] = current.copy(
                pendingComments = (current.pendingComments + old.pendingComments)
                    .distinctBy { it.clientCommentId }.filterNot { it.clientCommentId in sent },
                hasUnreadUpdates = current.hasUnreadUpdates || old.hasUnreadUpdates,
                unreadReplyCount = maxOf(current.unreadReplyCount, old.unreadReplyCount),
            )
        }
    }
    val refreshed = Records(tickets = merged.sortedByDescending { it.updatedAtEpochMillis })
    return copy(byOrigin = byOrigin - LEGACY_RELAY + (PRODUCTION_RELAY to refreshed))
}
