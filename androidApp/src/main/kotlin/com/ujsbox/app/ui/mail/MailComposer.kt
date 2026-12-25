package com.ujsbox.app.ui.mail

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.mail.MailDraft
import com.ujsbox.feature.mail.MailViewModel
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*

@Composable
internal fun MailComposer(draft: MailDraft, sending: Boolean, model: MailViewModel) {
    var confirm by remember(draft) { mutableStateOf<Boolean?>(null) }
    var discard by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val editable = !sending && !draft.unconfirmed && !importing
    val close = {
        if (!sending) {
            if (draft.dirty) discard = true else model.discardDraft()
        }
    }
    // Protect the overview snapshot without blacking out the live editor on mirrored displays.
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        if (Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(false)
        onDispose { if (Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(true) }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false,
    )) {
        val view = LocalView.current
        val scope = rememberCoroutineScope()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                importing = true
                scope.launch {
                    try {
                        val (name, data) = withContext(Dispatchers.IO) {
                            view.context.contentResolver.readMailFile(uri, draft.remainingBytes)
                        }
                        model.addFile(draft, name, data)
                    } catch (e: CancellationException) { throw e }
                    catch (_: FileTooLarge) { model.fileIssue(draft, "附件合计不能超过 10 MB") }
                    catch (_: Exception) { model.fileIssue(draft, "无法读取文件，请重新选择") }
                    finally { importing = false }
                }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = close, enabled = !sending) { Text("关闭") }
                    Text(if (draft.reply) "回复" else "写信", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Button(onClick = { confirm = false }, enabled = editable && draft.validation.isEmpty()) {
                        Text(if (sending) "发送中…" else "发送")
                    }
                }
                if (sending || importing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                    if (draft.unconfirmed) Text("发送结果未确认，请先到「已发送」核对，避免重复发送。",
                        color = MaterialTheme.colorScheme.error)
                    draft.error?.let { error ->
                        if (error is DomainError.VpnConflict) {
                            UjsVpnConflictStateView(error, { confirm = false }, { confirm = true })
                        } else {
                            Text(error.toReadableMessage(), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    OutlinedTextField(draft.recipient, model::editRecipient, Modifier.fillMaxWidth(),
                        readOnly = !editable, singleLine = true, label = { Text("收件人") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
                    OutlinedTextField(draft.subject, model::editSubject, Modifier.fillMaxWidth(),
                        readOnly = !editable, singleLine = true, label = { Text("主题") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                    OutlinedTextField(draft.body, model::editBody, Modifier.fillMaxWidth(),
                        readOnly = !editable, minLines = 8, label = { Text("正文") })
                    if (draft.validation.isNotEmpty() && draft.dirty) Text(draft.validation,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    draft.files.forEach { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(file.name, Modifier.weight(1f))
                            Text(file.sizeLabel, style = MaterialTheme.typography.labelMedium.tabularNumbers())
                            TextButton(onClick = { model.removeFile(file) }, enabled = editable) { Text("移除") }
                        }
                    }
                    if (draft.fileIssue.isNotEmpty()) {
                        Text(draft.fileIssue, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { model.fileIssue(draft, "") }, enabled = editable) { Text("忽略并继续") }
                    }
                    OutlinedButton(onClick = {
                        try { picker.launch(arrayOf("*/*")) }
                        catch (_: android.content.ActivityNotFoundException) { model.fileIssue(draft, "无法打开文件选择器") }
                    }, enabled = editable && draft.files.size < 5 && draft.remainingBytes > 0,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_attach_file), null)
                        Text(if (importing) "读取中…" else "添加附件")
                    }
                    Text("最多 5 个附件，合计 10 MB。确认发送后才上传，不附原信及其附件。网页版需单独登录。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { openMailLink(view, Uri.parse("https://mail.ujs.edu.cn/")) },
                        enabled = !sending) { Text("在浏览器打开校园邮箱") }
                }
            }
        }
        if (discard) AlertDialog(onDismissRequest = { discard = false },
            title = { Text("放弃这封邮件？") }, text = { Text("关闭后不会保留草稿。") },
            confirmButton = { TextButton(onClick = model::discardDraft) { Text("放弃") } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } })
        confirm?.let { ignore ->
            AlertDialog(onDismissRequest = { confirm = null },
                title = { Text("确认发送？") },
                text = { Text(draft.confirmation, Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { confirm = null; model.send(draft, ignore) }) { Text("确认发送") } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
        }
    }
}

private class FileTooLarge : Exception()

private fun ContentResolver.readMailFile(uri: Uri, limit: Int): Pair<String, ByteArray> {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val name = query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        check(it.moveToFirst())
        it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
    } ?: error("Missing file name")
    val bytes = ByteArrayOutputStream()
    checkNotNull(openInputStream(uri)).use { input ->
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (n == 0 || bytes.size() + n > limit) throw FileTooLarge()
            bytes.write(chunk, 0, n)
        }
    }
    return name to bytes.toByteArray()
}
