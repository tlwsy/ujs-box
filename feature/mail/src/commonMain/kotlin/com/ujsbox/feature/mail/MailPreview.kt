package com.ujsbox.feature.mail

import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import com.ujsbox.schoolauth.CampusNetworkMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock

enum class MailPreset { CONTENT, EMPTY, LOADING, ERROR, VPN_CONFLICT, OFFLINE }

/** Never overlay fake envelopes on a live mailbox. Every event targets this disposable repository. */
class MailPreview internal constructor(dispatcher: CoroutineDispatcher) {
    constructor() : this(Dispatchers.Main.immediate)
    private val source = SampleMailRepository()
    val viewModel = MailViewModel(source, dispatcher, dispatcher)
    fun select(preset: MailPreset) = source.select(preset)
    fun close() = viewModel.viewModelScope.cancel()
}

private class SampleMailRepository : MailRepository {
    private var preset = MailPreset.CONTENT
    private val samples = listOf(
        MailEnvelope("reading", "1", "图书馆阅读活动报名通知", "本周五下午在一楼报告厅举办读书分享会，欢迎参加。",
            "图书馆", "library@example.invalid", "今天 09:30", 0, true, false, true),
        MailEnvelope("course", "1", "选课日程更新", "请在选课结束前确认课表，注意课程时间冲突。",
            "教务处", "courses@example.invalid", "昨天 15:20", 0, false, true, false),
        MailEnvelope("garden", "1", "校园植物观察记录", "本月自然观察手册已发布，欢迎到服务台领取。",
            "校园服务中心", "campus@example.invalid", "周一 10:00", 0, true, false, false),
    )
    private var letters = samples
    private fun context() = MailContext(preset.name, CampusNetworkMode.AUTO, CampusAuthSessionState.Authenticated)
    override val contexts = MutableStateFlow(context())
    override fun current() = contexts.value
    fun select(value: MailPreset) {
        if (preset == value) return
        preset = value
        letters = if (value == MailPreset.EMPTY) emptyList() else samples
        contexts.value = context()
    }
    private fun inbox() = MailFolder("1", "收件箱", letters.count { it.isUnread }, letters.size)
    override suspend fun restore(owner: MailContext): MailCache? = if (preset == MailPreset.OFFLINE) {
        MailCache(preset.name, listOf(inbox()), "1", inbox().unreadCount, letters, Clock.System.now().toEpochMilliseconds())
    } else null
    override suspend fun save(owner: MailContext, snapshot: MailCache) = Unit // transient preview only
    override suspend fun folders(owner: MailContext, ignore: Boolean): MailFolders {
        when (preset) {
            MailPreset.LOADING -> awaitCancellation()
            MailPreset.ERROR, MailPreset.OFFLINE -> throw CampusFailure(DomainError.NetworkUnavailable)
            MailPreset.VPN_CONFLICT -> if (!ignore) throw CampusFailure(DomainError.VpnConflict("请检查网络连接", true))
            else -> Unit
        }
        return MailFolders("", inbox().unreadCount, listOf(inbox(), MailFolder("2", "已发送", 0, 0)))
    }
    override suspend fun page(owner: MailContext, ignore: Boolean, folder: String, query: String, page: Int): MailPage {
        val result = when {
            query.isNotEmpty() -> MailUiState(messages = letters, query = query).visibleMessages
            folder == STARRED -> letters.filter { it.isStarred }
            else -> letters.filter { it.folderId == folder }
        }
        return MailPage(result, -1)
    }
    override suspend fun detail(owner: MailContext, ignore: Boolean, envelope: MailEnvelope): MailDetail {
        val html = "<p>同学们好：</p><p><strong>${envelope.subject}</strong></p><p>${envelope.snippet}</p><p>本邮件为本机预览示例。</p>"
        val files = if (envelope.hasAttachment) listOf(MailAttachment("活动日程.pdf", "48 KB")) else emptyList()
        return MailDetail(envelope, listOf("示例收件人"), emptyList(), "2 KB", MailHtmlSanitizer.sanitize(html),
            MailHtmlSanitizer.plainText(html), files)
    }
    override suspend fun download(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, file: MailAttachment): Nothing =
        throw CampusFailure(DomainError.Unknown("示例模式不下载附件"))
    override suspend fun mutate(owner: MailContext, ignore: Boolean, envelope: MailEnvelope, action: MailChange) {
        letters = MailUiState(messages = letters).changed(envelope, action).messages
    }
    override suspend fun send(owner: MailContext, ignore: Boolean, sentFolder: String, draft: MailDraft): Nothing =
        throw CampusFailure(DomainError.Unknown("示例模式不发送邮件"))
}
