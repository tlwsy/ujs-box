package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.*

internal object MailProtocolParser {
    fun folders(body: String): MailFolders = parse(body) { root ->
        val folders = root.firstObject("folders")
        val system = folders.objects("sysfolders")
        val custom = folders.objects("userfolders", optional = true).filterNot { it.emptyGroup("folder") }
        MailFolders(
            accountAddress = root.required("alias"),
            sentFolderId = system.flatMap { it.objects("folder") }
                .singleOrNull { it.text("DATA")?.trim()?.lowercase() in setOf("已发送", "已发送邮件", "sent", "sent items") }
                ?.required("id"),
            totalUnread = folders.count("totalnew"),
            folders = (system + custom).flatMap { group ->
                group.objects("folder").map { folder ->
                    MailFolder(
                        id = folder.required("id"),
                        name = folder.required("DATA"),
                        unreadCount = folder.count("unread"),
                        totalCount = folder.count("total"),
                    )
                }
            },
        )
    }

    fun page(body: String): MailPage = parse(body) { root ->
        val mails = root.firstObject("mails")
        val next = mails["nextpage"] ?: root["nextpage"]
        val explicitFlags = mutableSetOf<String>()
        val messages = mails.objects("items").filterNot { it.emptyGroup("item") }.flatMap { group ->
            group.objects("item").map { row ->
                val unread = row.flag("unread")
                val message = envelope(row, unread ?: false)
                if (unread != null) explicitFlags += message.mailId
                message
            }
        }
        MailPage(
            messages = messages,
            explicitReadFlags = explicitFlags,
            nextPage = if (next == null) -1 else next.value()?.toIntOrNull()?.takeIf { it >= -1 } ?: invalid(),
        )
    }

    // Empty vendor groups can carry whitespace DATA and a zero count instead of a child array.
    // A missing child in a populated or unrecognized group must not silently erase records.
    private fun JsonObject.emptyGroup(child: String): Boolean {
        if (child in this || "DATA" !in this || text("DATA") != null) return false
        return if ("count" in this) count("count") == 0 else child == "folder"
    }

    private fun envelope(item: JsonObject, unread: Boolean): MailEnvelope {
        val sender = item.objects("senderlist", optional = true).firstOrNull()
            ?.objects("sender", optional = true)?.firstOrNull()
        val address = item.text("fromaddr") ?: sender?.address().orEmpty()
        return MailEnvelope(
            mailId = item.required("id"),
            folderId = item.required("folderid"),
            subject = item.text("subject").orEmpty(),
            snippet = item.text("abstract").orEmpty(),
            senderName = item.text("fromname") ?: sender?.text("name", "fromname", "DATA") ?: address,
            senderAddress = address,
            displayTime = item.displayTime().orEmpty(),
            timestampEpochSec = item.epochSeconds() ?: 0L,
            isUnread = unread,
            isStarred = item.flag("starflag") ?: false,
            hasAttachment = item.flag("attach") ?: false,
            recipientLabel = when (item["tolist"]) {
                is JsonArray -> item.people("tolist", "to", "tosingle", "receiver").joinToString("、")
                else -> item.text("toaddr", "toname", "tolist").orEmpty()
            },
        )
    }

    fun detail(body: String, envelope: MailEnvelope): MailDetail = parse(body) { root ->
        val mail = root.firstObject("mail")
        for (key in listOf("id", "mailid")) {
            if (key in mail && mail.required(key) != envelope.mailId) invalid()
        }
        val content = mail.firstObject("content")["DATA"] as? JsonPrimitive ?: invalid()
        if (!content.isString) invalid()
        val raw = content.content
        val attachments = mail.attachments()
        MailDetail(
            envelope = envelope.copy(
                subject = mail.text("subject") ?: envelope.subject,
                senderName = mail.text("fromname") ?: envelope.senderName,
                senderAddress = mail.text("fromaddr") ?: envelope.senderAddress,
                displayTime = mail.displayTime() ?: envelope.displayTime,
                timestampEpochSec = mail.epochSeconds() ?: envelope.timestampEpochSec,
                isStarred = mail.flag("star") ?: envelope.isStarred,
                hasAttachment = attachments.isNotEmpty() || envelope.hasAttachment,
            ),
            recipients = mail.people("tolist", "to", "tosingle", "receiver"),
            ccRecipients = mail.people("ccsingle", "cc", "receiver"),
            sizeLabel = mail.text("size").orEmpty(),
            sanitizedHtmlBody = MailHtmlSanitizer.sanitize(raw),
            plainTextFallback = MailHtmlSanitizer.plainText(raw),
            attachments = attachments,
        )
    }

    private fun JsonObject.people(key: String, vararg children: String): List<String> =
        records(key, *children).mapNotNull { person ->
            val name = person.text("name", "DATA")
            val address = person.address()
            when {
                name == null -> address
                address == null || address == name -> name
                else -> "$name <$address>"
            }
        }

    private fun JsonObject.address() = text("addr", "email", "address", "fromaddr")

    private fun JsonObject.attachments(): List<MailAttachment> {
        val key = when {
            "attachlist" in this -> "attachlist"
            "attachments" in this -> "attachments"
            this["attach"] is JsonArray -> "attach"
            else -> return emptyList()
        }
        return records(key, "attach", "attachment").map { file ->
            val name = file.text("name", "filename", "DATA") ?: "未命名附件"
            val size = file.text("size", "filesize").orEmpty()
            // Ignore all links in the payload. Resolve identifiers only against this message.
            val id = file.text("id", "attachid")?.takeIf { it.length <= 256 && it.none(Char::isISOControl) }
            MailAttachment(if (safeMailName(name)) name else "附件.bin",
                if (size.toLongOrNull() != null) "$size B" else size, id)
        }
    }

    // Some lists contain rows directly, others group rows under a child array.
    private fun JsonObject.records(key: String, vararg children: String): List<JsonObject> =
        objects(key, optional = true).flatMap { row ->
            val child = children.firstOrNull { it in row }
            if (child == null) listOf(row) else row.objects(child)
        }

    private fun JsonObject.displayTime(): String? = listOf("datetime", "tdatetime", "realtime", "totime")
        .firstNotNullOfOrNull { text(it)?.takeUnless { value -> value.toLongOrNull() != null } }

    private fun JsonObject.epochSeconds(): Long? = listOf("realtime", "totime", "tdatetime", "datetime")
        .firstNotNullOfOrNull { text(it)?.toLongOrNull()?.takeIf { value -> value >= 0 } }
        ?.let { if (it >= 1_000_000_000_000L) it / 1000 else it }

    private fun JsonObject.flag(key: String): Boolean? = when (val value = this[key]?.value(allowBoolean = true)?.lowercase()) {
        null -> null
        "true", "1" -> true
        "false", "0" -> false
        else -> if (key == "attach" && (value.toIntOrNull() ?: 0) > 1) true else invalid()
    }

    private fun JsonObject.objects(key: String, optional: Boolean = false): List<JsonObject> {
        val rows = this[key]
        if (optional && (rows == null || rows == JsonNull)) return emptyList()
        return (rows as? JsonArray ?: invalid()).map { it as? JsonObject ?: invalid() }
    }

    private fun JsonObject.firstObject(key: String) = objects(key).firstOrNull() ?: invalid()

    // Only unwrap the protocol's scalar and [ { "DATA": ... } ] representations.
    private fun JsonElement.value(allowBoolean: Boolean = false): String? {
        val scalar = if (this is JsonArray) {
            if (isEmpty()) return null
            (first() as? JsonObject)?.get("DATA") ?: invalid()
        } else this
        if (scalar == JsonNull) return null
        val primitive = scalar as? JsonPrimitive ?: invalid()
        if (!primitive.isString && primitive.content.toLongOrNull() == null) {
            if (!allowBoolean || primitive.booleanOrNull == null) invalid()
        }
        return primitive.content.trim().ifEmpty { null }
    }

    private fun JsonObject.text(vararg keys: String): String? = keys.firstNotNullOfOrNull { this[it]?.value() }
    private fun JsonObject.required(key: String) = text(key) ?: invalid()
    private fun JsonObject.count(key: String) = required(key).toIntOrNull()?.takeIf { it >= 0 } ?: invalid()

    fun mutation(body: String) {
        parse(body) { root ->
            // A read payload, a nested code or a generic success message is not a write acknowledgement.
            if (root.keys.any { it !in acknowledgementKeys } || !root.containsKey("RetCode")) invalid()
            if ("success" in root && root["success"] != JsonPrimitive(true)) invalid()
            if ("RetMsg" in root && (root["RetMsg"] as? JsonPrimitive)?.isString != true) invalid()
            if (memberCount(body) != root.size) invalid()
        }
    }

    private val acknowledgementKeys = setOf("RetCode", "RetMsg", "success")

    // JsonObject overwrites duplicate keys. Count members of the flat acknowledgement before trusting it.
    private fun memberCount(body: String): Int {
        var quoted = false
        var escaped = false
        var count = 0
        for (ch in body) {
            when {
                escaped -> escaped = false
                quoted && ch < ' ' -> invalid()
                quoted && ch == '\\' -> escaped = true
                ch == '"' -> quoted = !quoted
                !quoted && ch == ':' -> count++
            }
        }
        return count
    }

    private val expiredMessage = Regex(
        "(?:登录(?:状态|态)?|会话)(?:已)?(?:过期|超时|失效)|重新登录|未登录|" +
            "(?:login|session)[ _-]?(?:expired|timeout|required)|not[ _-]?logged[ _-]?in",
        RegexOption.IGNORE_CASE,
    )
    private val nonZeroCode = Regex("-?[1-9][0-9]*")

    private inline fun <T> parse(body: String, decode: (JsonObject) -> T): T = try {
        val response = body.trimStart().removePrefix("\uFEFF")
        if (response.startsWith('<') && expiredMessage.containsMatchIn(response)) expired()
        val root = Json.parseToJsonElement(response) as? JsonObject ?: invalid()
        // Never look for authentication errors inside subjects, snippets or message bodies.
        for ((key, field) in root) {
            when (key.lowercase()) {
                "retcode" -> {
                    val code = (field as? JsonPrimitive)?.contentOrNull ?: invalid()
                    if (nonZeroCode.matches(code) || expiredMessage.containsMatchIn(code)) expired()
                    if (code != "0") invalid()
                }
                "retmsg", "errmsg", "msg", "message", "error", "code" -> {
                    if (expiredMessage.containsMatchIn((field as? JsonPrimitive)?.contentOrNull.orEmpty())) expired()
                }
            }
        }
        decode(root)
    } catch (e: CampusFailure) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Decoder exceptions can include excerpts from the response. Never retain them as a cause.
        invalid()
    }

    private fun expired(): Nothing = throw CampusFailure(DomainError.AuthExpired("校园邮箱会话已过期，请重新登录"))
    private fun invalid(): Nothing = throw CampusFailure(DomainError.ParseFailure("暂时无法识别校园邮箱响应"))
}
