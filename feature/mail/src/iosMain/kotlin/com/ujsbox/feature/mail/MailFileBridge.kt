package com.ujsbox.feature.mail

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/** Copy at the platform boundary instead of crossing Swift/Kotlin once per byte. */
@OptIn(ExperimentalForeignApi::class)
object MailFileBridge {
    fun add(model: MailViewModel, draft: MailDraft, name: String, data: NSData) {
        if (data.length > draft.remainingBytes.toULong()) {
            model.fileIssue(draft, "附件合计不能超过 10 MB")
            return
        }
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        model.addFile(draft, name, bytes)
    }

    fun contents(file: MailFile): NSData = file.data.usePinned {
        NSData.create(bytes = it.addressOf(0), length = file.data.size.toULong())
    }
}
