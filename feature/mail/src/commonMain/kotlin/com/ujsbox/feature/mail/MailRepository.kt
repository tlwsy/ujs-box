package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal const val STARRED = "virtual:starred"
private const val BASE = "https://mail.ujs.edu.cn/cgi-bin/"
private const val LOGIN = "https://pass.ujs.edu.cn/cas/login?service=http%3A%2F%2Fmailqzj.ujs.edu.cn%2F"
private const val CACHE = "inbox.v1"
private val namespace = StorageNamespace.MAIL
internal fun mailExpired(): Nothing = throw CampusFailure(DomainError.AuthExpired("校园邮箱会话已过期，请重新登录"))
private fun invalid(): Nothing = throw CampusFailure(DomainError.ParseFailure("暂时无法识别校园邮箱响应"))

internal data class MailContext(val scope: String?, val mode: CampusNetworkMode, val auth: CampusAuthSessionState, val offline: Boolean = false) {
    val active get() = !scope.isNullOrEmpty() && auth == CampusAuthSessionState.Authenticated
    override fun toString() = "MailContext(active=$active)"
}
@Serializable
internal class MailCache(val owner: String, val folders: List<MailFolder>, val inbox: String,
    val unread: Int, val messages: List<MailEnvelope>, val synced: Long)

internal object MailLanding {
    private val assignment = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"\s]+)['"]""", RegexOption.IGNORE_CASE)
    // The HTTPS login page builds its redirect in JS. Accept only the quoted sibling
    // frame path and resolve it against our own origin; never execute or follow arbitrary JS.
    private val relativeFrame = Regex("""(["'])(frame_html\?sid=[^'"\\\s#]+)\1""")
    private val landing = Regex("""https?://mail\.ujs\.edu\.cn/cgi-bin/frame_html\?[^\\\s#]+""")
    private val vpn = WrdWebVpnUrlRewriter()
    fun upstream(url: String) = vpn.restore(url) ?: url
    fun redirect(body: String): String {
        val value = assignment.find(body)?.groupValues?.get(1)?.replace("&amp;", "&") ?: invalid()
        val address = upstream(value)
        if (!landing.matches(address)) invalid()
        return address.replaceFirst("http://", "https://")
    }
    fun loginRedirect(body: String): String {
        val target = relativeFrame.findAll(body).map { it.groupValues[2] }.distinct().singleOrNull() ?: invalid()
        val url = BASE + target.replace("&amp;", "&")
        if (url.any(Char::isISOControl) || session(url) == null) invalid()
        return url
    }
    fun session(url: String): String? {
        val address = upstream(url)
        if (!landing.matches(address) || !address.startsWith("https://")) return null
        return Url(address).parameters.getAll("sid")?.singleOrNull()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    }
}

internal interface MailRepository {
    val contexts: Flow<MailContext>
    fun current(): MailContext
    suspend fun restore(owner: MailContext): MailCache?
    suspend fun save(owner: MailContext, snapshot: MailCache)
    suspend fun folders(owner: MailContext, ignore: Boolean): MailFolders
    suspend fun page(owner: MailContext, ignore: Boolean, folder: String, query: String, page: Int): MailPage
    suspend fun detail(owner: MailContext, ignore: Boolean, envelope: MailEnvelope): MailDetail
    suspend fun download(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, file: MailAttachment): MailFile
    suspend fun mutate(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, action: MailChange)
    suspend fun send(owner: MailContext, ignore: Boolean, sentFolder: String, draft: MailDraft): Boolean
}

internal class DefaultMailRepository(private val client: CampusSessionClient, private val storage: SecureStorage) : MailRepository {
    private class Session(val owner: MailContext, val sid: String)
    private var session: Session? = null
    private val mutex = Mutex()
    override fun current() = MailContext(client.cacheScope.value, client.networkMode.value, client.sessionState.value, client.offlineAccess.value)
    override val contexts get() = combine(client.cacheScope, client.networkMode, client.sessionState, client.offlineAccess) { _, _, _, _ -> current() }.distinctUntilChanged()
    private suspend fun verify(owner: MailContext) {
        currentCoroutineContext().ensureActive()
        if (owner != current()) mailExpired()
    }
    override suspend fun restore(owner: MailContext): MailCache? = mutex.withLock {
        verify(owner)
        session = null
        val cached = try { storage.read(namespace, CACHE)?.let { Json.decodeFromString<MailCache>(it) } }
        catch (_: SerializationException) {
            storage.clear(namespace)
            invalid()
        }
        if (owner.scope == null || owner.auth == CampusAuthSessionState.Expired || cached != null && owner.scope != cached.owner) {
            storage.clear(namespace)
            return@withLock null
        }
        verify(owner)
        cached
    }
    override suspend fun save(owner: MailContext, snapshot: MailCache) = mutex.withLock {
        verify(owner)
        if (!owner.active || owner.scope != snapshot.owner) mailExpired()
        // Only the first page of display data belongs on disk. Omit addresses, recipients,
        // bodies, attachment paths and the live account alias, even in the encrypted store.
        val reduced = snapshot.messages.take(20).map { item ->
            item.copy(senderName = item.senderName.takeUnless { it == item.senderAddress || '@' in it }.orEmpty().take(80),
                senderAddress = "", recipientLabel = "", subject = item.subject.take(200), snippet = item.snippet.take(160))
        }
        val offline = MailCache(snapshot.owner, snapshot.folders, snapshot.inbox, snapshot.unread, reduced, snapshot.synced)
        storage.write(namespace, CACHE, Json.encodeToString(offline))
        if (current().scope != owner.scope) storage.clear(namespace)
    }
    private fun checked(page: CampusResponse): CampusResponse {
        if (page.needsAuthentication || page.statusCode == 403 || MailLanding.upstream(page.finalUrl).startsWith("https://pass.ujs.edu.cn/cas/login")) mailExpired()
        if (page.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(page.statusCode, "邮箱服务暂不可用"))
        return page
    }
    private suspend fun establish(owner: MailContext, ignore: Boolean): Session {
        val page = checked(client.get(LOGIN, ignore))
        verify(owner)
        val sid = MailLanding.session(page.finalUrl) ?: run {
            val upstream = MailLanding.upstream(page.finalUrl)
            val target = when {
                upstream.substringBefore('?') == BASE + "login" -> MailLanding.loginRedirect(page.body)
                Url(upstream).host == "mailqzj.ujs.edu.cn" -> MailLanding.redirect(page.body)
                else -> invalid()
            }
            val landed = checked(client.get(target, ignore))
            MailLanding.session(landed.finalUrl) ?: mailExpired()
        }
        verify(owner)
        return Session(owner, sid).also { session = it }
    }
    // Only explicit authentication rejection can trigger a retry. A lost POST response is ambiguous.
    private suspend fun <T> authorized(owner: MailContext, ignore: Boolean, allowReplay: Boolean = true, block: suspend (String) -> T): T = mutex.withLock {
        if (!owner.active) mailExpired()
        for (attempt in 0..1) {
            verify(owner)
            var dispatched = false
            try {
                val grant = session?.takeIf { it.owner == owner } ?: establish(owner, ignore)
                dispatched = true
                val result = block(grant.sid)
                verify(owner)
                return@withLock result
            } catch (e: CampusFailure) {
                if (e.error !is DomainError.AuthExpired) throw e
                session = null
                verify(owner)
                // A non-zero vendor code after dispatch is not proof the server did not apply
                // a mutation. In particular, repeating a delete can permanently remove mail.
                if (attempt != 0 || dispatched && !allowReplay) throw e
                client.revalidateSession(owner.scope ?: mailExpired(), owner.mode, ignore)
            }
        }
        mailExpired()
    }
    private fun url(path: String, sid: String, args: Map<String, String>, json: Boolean = true) = URLBuilder(BASE + path).apply {
        parameters.append("sid", sid)
        args.forEach { (key, value) -> parameters.append(key, value) }
        if (json) {
            parameters.append("resp_charset", "UTF8")
            parameters.append("f", "json")
        }
    }.buildString()
    private suspend fun <T> read(owner: MailContext, ignore: Boolean, path: String, args: Map<String, String>, parse: (String) -> T) =
        authorized(owner, ignore) { sid ->
            val response = checked(client.get(url(path, sid, args), ignore))
            if (MailLanding.upstream(response.finalUrl).substringBefore('?') != BASE + path) mailExpired()
            parse(response.body)
        }
    override suspend fun folders(owner: MailContext, ignore: Boolean) =
        read(owner, ignore, "folderlist", mapOf("t" to "folderlist"), MailProtocolParser::folders)
    override suspend fun page(owner: MailContext, ignore: Boolean, folder: String, query: String, page: Int): MailPage {
        val args = when {
            query.isNotBlank() -> mapOf("s" to "search", "folderid" to "all", "subject" to query, "sender" to query,
                "receiver" to query, "searchmode" to "", "topmails" to "0")
            folder == STARRED -> mapOf("s" to "star", "folderid" to "all", "flag" to "star")
            else -> mapOf("folderid" to folder)
        }
        return read(owner, ignore, "mail_list", args + ("page" to page.toString()), MailProtocolParser::page)
    }
    override suspend fun detail(owner: MailContext, ignore: Boolean, envelope: MailEnvelope) =
        read(owner, ignore, "readmail", mapOf("mailid" to envelope.mailId, "t" to "readmail")) { MailProtocolParser.detail(it, envelope) }

    override suspend fun download(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, file: MailAttachment): MailFile =
        authorized(owner, ignore) { sid ->
            val part = file.part ?: invalid()
            val target = url("download", sid, mapOf("mailid" to envelope.mailId, "attachid" to part,
                "filename" to file.name, "dispop" to "attach"), json = false)
            MailFile(file.name, client.downloadMailFile(target, ignore))
        }

    override suspend fun mutate(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, action: MailChange) = authorized(owner, ignore, allowReplay = false) { sid ->
        val flags = when (action) {
            MailChange.DELETE -> mapOf("mailaction" to "mail_del", "srcfolderid" to envelope.folderId)
            MailChange.READ -> mapOf("mailaction" to "mail_flag", "flag" to "new", "status" to (!envelope.isUnread).toString())
            MailChange.STAR -> mapOf("mailaction" to "mail_flag", "flag" to "star", "status" to (!envelope.isStarred).toString())
        }
        val response = checked(client.postForm(url("mail_mgr", sid, emptyMap()), flags + mapOf("mailid" to envelope.mailId, "sid" to sid), ignore))
        if (MailLanding.upstream(response.finalUrl).substringBefore('?') != BASE + "mail_mgr") invalid()
        MailProtocolParser.mutation(response.body)
    }
    override suspend fun send(owner: MailContext, ignore: Boolean, sentFolder: String, draft: MailDraft): Boolean {
        if (draft.validation.isNotEmpty() || draft.unconfirmed || sentFolder.isBlank()) invalid()
        // compose_send returns an HTML page containing localized strings and scripts, not
        // a trustworthy receipt. Compare only the first Sent page, never the inbox cache.
        val previous = page(owner, ignore, sentFolder, "", 0).messages.mapTo(mutableSetOf()) { it.mailId }
        val submitted = authorized(owner, ignore, allowReplay = false) { sid ->
            val template = checked(client.get(url("readtemplate", sid, mapOf("t" to "compose"), json = false), ignore))
            if (MailLanding.upstream(template.finalUrl).substringBefore('?') != BASE + "readtemplate") mailExpired()
            if (!MailSubmission.hasComposer(template.body)) invalid()
            if (draft.files.isNotEmpty() && "cattachelist" !in template.body) invalid()
            val uploads = draft.files.map { file ->
                verify(owner)
                val target = url("upload", sid, mapOf("mode" to "file", "resp_charset" to "UTF8",
                    "insertParam" to "true"), json = false)
                MailUpload.parse(client.uploadMailFile(target, file.name, file.data, ignore))
            }
            val fields = MailSubmission.fields(sid, draft, uploads)
            verify(owner)
            try {
                val result = checked(client.postMultipart(BASE + "compose_send", fields, ignore))
                MailLanding.upstream(result.finalUrl).substringBefore('?') == BASE + "compose_send"
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                // A POST can have reached the server even on timeout. Never queue a retry.
                session = null
                false
            }
        }
        if (!submitted) return false
        return try {
            val sent = page(owner, ignore, sentFolder, "", 0)
            sent.messages.singleOrNull { row ->
                row.folderId == sentFolder && row.mailId !in previous && row.subject == draft.subject &&
                    row.singleRecipient.equals(draft.recipient, ignoreCase = true) && (draft.files.isEmpty() || row.hasAttachment)
            } != null
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { false } // Keep the draft locked until the user checks Sent.
    }
}
internal enum class MailChange { READ, STAR, DELETE }
