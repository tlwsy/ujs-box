package com.ujsbox.app.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.ujsbox.app.design.*
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.mail.MailDraft
import com.ujsbox.feature.mail.MailViewModel

@Composable
internal fun MailComposer(draft: MailDraft, sending: Boolean, model: MailViewModel) {
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var discard by remember { mutableStateOf(false) }
    val editable = !sending && !draft.unconfirmed
    val close = {
        if (!sending) {
            if (draft.dirty) discard = true else model.discardDraft()
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        val view = LocalView.current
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
                if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                    Text("仅发送填写的文字，不附原邮件。网页版需单独登录，不会带入草稿。",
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
                text = { Text("收件人：${draft.recipient}\n主题：${draft.subject}", Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { confirm = null; model.send(draft, ignore) }) { Text("确认发送") } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
        }
    }
}
