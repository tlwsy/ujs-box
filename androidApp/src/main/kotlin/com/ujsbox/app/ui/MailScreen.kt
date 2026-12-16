package com.ujsbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.mail.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun MailScreen(viewModel: MailViewModel, onLogin: () -> Unit, allowsWebmail: Boolean = true) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val detail = state.detail
    val error = campusErrorForDisplay(state.error, showingCache = state.fromCache && state.folders.isNotEmpty())
    val position = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var deleteId by remember(viewModel, state.folderId, detail?.envelope?.mailId) { mutableStateOf<String?>(null) }
    val requestDelete: (String) -> Unit = { deleteId = it }
    val reading = detail != null || state.detailLoading
    LaunchedEffect(state.feedback) {
        if (state.feedback.isNotBlank()) {
            snackbar.showSnackbar(state.feedback)
            viewModel.dismissFeedback()
        }
    }
    LaunchedEffect(state.folderId, state.remoteQuery, state.query) { position.scrollToItem(0) }
    LaunchedEffect(error) {
        if (error != null && !reading && state.feedback.isBlank()) position.scrollToItem(0)
    }
    Box(Modifier.fillMaxSize().imePadding()) {
        when {
            state.loading || state.detailLoading -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                UjsLoadingSkeleton()
            }
            detail != null -> MailDetailScreen(detail, state, viewModel, onLogin, requestDelete, allowsWebmail)
            state.folders.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (error == null) UjsLoadingSkeleton() else CampusRecordError(error, onLogin, viewModel::refresh)
            }
            else -> Mailbox(state, position, viewModel, onLogin, requestDelete, allowsWebmail, error)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    deleteId?.let { id ->
        val mail = detail?.envelope?.takeIf { it.mailId == id } ?: state.messages.find { it.mailId == id }
        if (mail != null && state.canOperate) {
            ConfirmMailDelete(mail, onDismiss = { deleteId = null }) {
                deleteId = null
                viewModel.deleteMessage(id)
            }
        }
    }
    if (allowsWebmail) {
        val plan by viewModel.webmailPlan.collectAsStateWithLifecycle()
        plan?.let { launch ->
            // Do not restore a one-shot launch after its editor has been detached.
            DisposableEffect(launch) {
                onDispose {
                    if (viewModel.webmailPlan.value === launch) viewModel.dismissWebmail()
                }
            }
            key(launch) { WebmailEditor(launch, viewModel::dismissWebmail) }
        }
    }
}

internal val MailUiState.canOperate: Boolean
    get() = !loading && !refreshing && !busy && !fromCache && !detailLoading && error !is DomainError.AuthExpired

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Mailbox(
    state: MailUiState,
    position: LazyListState,
    viewModel: MailViewModel,
    onLogin: () -> Unit,
    requestDelete: (String) -> Unit,
    allowsWebmail: Boolean,
    error: DomainError?,
) {
    val focus = LocalFocusManager.current
    val messages = remember(state.messages, state.query, state.remoteQuery) { state.visibleMessages }
    val localFilter = state.query.isNotBlank() && state.query.trim() != state.remoteQuery
    val refresh = { if (!state.busy && !state.refreshing) viewModel.refresh(false) }
    Column(Modifier.fillMaxSize()) {
        MailboxActions(state, viewModel, refresh, allowsWebmail)
        CampusRecordSearch(state.query, if (state.fromCache) "搜索离线摘要" else "搜索主题、发件人或收件人",
            viewModel::search, enabled = !state.busy && !state.refreshing) {
            if (state.canOperate) viewModel.submitSearch()
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PullToRefreshBox(state.refreshing, refresh, Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = position, contentPadding = PaddingValues(vertical = UjsSpacing.md)) {
                if (state.fromCache) item {
                    val headline by viewModel.headline.collectAsStateWithLifecycle()
                    CampusCacheLabel(headline.lastSyncedAtMillis)
                    Text("仅显示最近的邮件摘要。联网刷新后可读信和操作邮件。",
                        Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (error != null) item { CampusRecordError(error, onLogin, viewModel::refresh) }
                if (localFilter && !state.fromCache) item {
                    TextButton(onClick = { focus.clearFocus(); viewModel.submitSearch() }, enabled = state.canOperate,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm).heightIn(min = UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_search), null)
                        Spacer(Modifier.width(UjsSpacing.sm))
                        Text("在服务器上搜索全部邮件")
                    }
                }
                if (messages.isEmpty() && error == null && !state.refreshing) item {
                    when {
                        state.query.isNotBlank() -> UjsEmptyStateView(R.drawable.ic_search, "未找到匹配的邮件",
                            if (localFilter) "当前已加载的邮件中没有匹配项。" else "试试其他关键词。",
                            actionLabel = "清除搜索", onAction = { viewModel.search("") })
                        state.fromCache -> UjsEmptyStateView(R.drawable.ic_mail, "暂无离线摘要", "请联网后刷新。")
                        else -> UjsEmptyStateView(R.drawable.ic_mail, "暂无邮件", "这个文件夹目前是空的。")
                    }
                }
                items(messages, key = { it.mailId }) { mail ->
                    MailListRow(mail, state.canOperate, viewModel, requestDelete) {
                        focus.clearFocus()
                        viewModel.openMessage(mail.mailId)
                    }
                }
                if (state.nextPage >= 0 && !state.fromCache && !localFilter) item {
                    // Do not trigger background pagination during rollback, errors or an open message.
                    if (state.canOperate && state.error == null) {
                        LaunchedEffect(state.nextPage) { viewModel.nextPage() }
                    }
                    TextButton(onClick = viewModel::nextPage, enabled = state.canOperate,
                        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum)) {
                        Text(if (state.refreshing) "正在加载…" else "加载更多邮件")
                    }
                }
            }
        }
    }
}

@Composable
private fun MailboxActions(
    state: MailUiState,
    viewModel: MailViewModel,
    refresh: () -> Unit,
    allowsWebmail: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val folder = state.folders.find { it.id == state.folderId }
    Row(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Surface(onClick = { expanded = true }, enabled = state.canOperate,
                color = MaterialTheme.colorScheme.surfaceContainer, shape = UjsRadius.capsuleShape,
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                Row(Modifier.padding(horizontal = UjsSpacing.md), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(folder?.name ?: "选择文件夹", Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    UnreadCount(folder?.unreadCount ?: 0)
                    Icon(painterResource(R.drawable.ic_expand_more), "切换文件夹", Modifier.size(UjsSpacing.xl))
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                state.folders.forEach { entry ->
                    DropdownMenuItem(
                        text = { Text(entry.name, fontWeight = if (entry.id == state.folderId) FontWeight.Bold else FontWeight.Normal) },
                        trailingIcon = { UnreadCount(entry.unreadCount) },
                        enabled = state.canOperate,
                        onClick = { expanded = false; viewModel.selectFolder(entry.id) },
                    )
                }
            }
        }
        IconButton(onClick = refresh, enabled = !state.busy && !state.refreshing, modifier = Modifier.size(UjsTouchTarget.minimum)) {
            Icon(painterResource(R.drawable.ic_refresh), "刷新邮箱")
        }
        FilledTonalButton(onClick = { viewModel.openWebmail(false) }, enabled = allowsWebmail && state.canOperate,
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum), contentPadding = PaddingValues(horizontal = UjsSpacing.md)) {
            Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(UjsSpacing.xl))
            Spacer(Modifier.width(UjsSpacing.xs))
            Text("网页写信")
        }
    }
}

@Composable
private fun UnreadCount(count: Int) {
    if (count > 0) {
        Badge(Modifier.semantics { stateDescription = "$count 封未读" }, containerColor = MaterialTheme.colorScheme.primary) {
            Text(count.toString(), style = MaterialTheme.typography.labelMedium.tabularNumbers())
        }
    }
}

@Composable
private fun MailListRow(mail: MailEnvelope, enabled: Boolean, viewModel: MailViewModel,
                        requestDelete: (String) -> Unit, open: () -> Unit) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val weight = if (mail.isUnread) FontWeight.Bold else FontWeight.Normal
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = open)
        .padding(start = UjsSpacing.lg, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs)) {
        Box(Modifier.padding(top = UjsSpacing.xl).size(UjsSpacing.sm)) {
            if (mail.isUnread) Box(Modifier.fillMaxSize().background(colors.primary, UjsRadius.capsuleShape)
                .semantics { stateDescription = "未读" })
        }
        Spacer(Modifier.width(UjsSpacing.sm))
        Column(Modifier.weight(1f).padding(vertical = UjsSpacing.sm), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(mail.displaySender, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = type.titleMedium, fontWeight = weight)
                if (mail.hasAttachment) Icon(painterResource(R.drawable.ic_attach_file), "含附件", Modifier.size(UjsSpacing.lg),
                    tint = colors.onSurfaceVariant)
                Text(mail.formattedTime(), Modifier.widthIn(max = UjsTouchTarget.minimum * 2), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = type.labelMedium.tabularNumbers(),
                    color = if (mail.isUnread) colors.primary else colors.onSurfaceVariant)
            }
            Text(mail.displaySubject, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = type.bodyLarge, fontWeight = weight)
            if (mail.snippet.isNotBlank()) Text(mail.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
        Column {
            MailStar(mail, enabled) { viewModel.toggleStar(mail.mailId) }
            Box {
                IconButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                    Icon(painterResource(R.drawable.ic_more_vert), "更多邮件操作")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(mail.readAction) }, enabled = enabled,
                        onClick = { menu = false; viewModel.toggleRead(mail.mailId) })
                    DropdownMenuItem(text = { Text(mail.starAction) }, enabled = enabled,
                        onClick = { menu = false; viewModel.toggleStar(mail.mailId) })
                    DropdownMenuItem(text = { Text("删除", color = colors.error) }, enabled = enabled,
                        onClick = { menu = false; requestDelete(mail.mailId) })
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = UjsSpacing.lg), color = colors.outlineVariant)
}

@Composable
internal fun MailStar(mail: MailEnvelope, enabled: Boolean, toggle: () -> Unit) {
    IconToggleButton(checked = mail.isStarred, onCheckedChange = { toggle() }, enabled = enabled,
        modifier = Modifier.size(UjsTouchTarget.minimum),
        colors = IconButtonDefaults.iconToggleButtonColors(checkedContentColor = MaterialTheme.colorScheme.primary)) {
        Icon(painterResource(if (mail.isStarred) R.drawable.ic_star else R.drawable.ic_star_outline), mail.starAction)
    }
}

@Composable
private fun ConfirmMailDelete(mail: MailEnvelope, onDismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, shape = UjsRadius.cardShape,
        title = { Text("删除这封邮件？") },
        text = { Text("将删除「${mail.displaySubject}」。请确认是否继续。", maxLines = 5, overflow = TextOverflow.Ellipsis) },
        confirmButton = {
            Button(onClick = confirm, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError)) { Text("删除") }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("取消") } })
}

internal val MailEnvelope.displaySender get() = senderName.ifBlank { senderAddress.ifBlank { "未知发件人" } }
internal val MailEnvelope.displaySubject get() = subject.ifBlank { "（无主题）" }
internal val MailEnvelope.readAction get() = if (isUnread) "标为已读" else "标为未读"
private val MailEnvelope.starAction get() = if (isStarred) "取消星标" else "添加星标"

internal fun MailEnvelope.formattedTime(full: Boolean = false): String {
    if (timestampEpochSec !in 1..253402300799L) return displayTime.ifBlank { if (full) "时间未标注" else "" }
    val time = Instant.ofEpochSecond(timestampEpochSec).atZone(ZoneId.systemDefault())
    val today = LocalDate.now(time.zone)
    val pattern = when {
        full -> "yyyy-MM-dd HH:mm:ss"
        time.toLocalDate() == today -> "HH:mm"
        time.toLocalDate() == today.minusDays(1) -> return "昨天"
        time.year == today.year -> "MM-dd"
        else -> "yyyy-MM-dd"
    }
    return time.format(DateTimeFormatter.ofPattern(pattern))
}
