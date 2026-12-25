package com.ujsbox.app.ui.parcel

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParsedParcelDraft

@Composable
internal fun ParcelSmsImportSheetContent(
    previewParser: (String) -> List<ParsedParcelDraft>,
    onConfirmImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var rawText by remember { mutableStateOf("") }
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }
    val drafts = remember(rawText) {
        if (rawText.isBlank()) emptyList() else previewParser(rawText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text("粘贴短信导入取件码", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "仅在您点击粘贴或输入后本地解析取件码，不监听剪贴板、不读取系统短信、不保存短信原文。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            FilledTonalButton(
                onClick = {
                    val text = readClipboardExplicitly(context)
                    if (text.isNullOrBlank()) {
                        clipboardFeedback = "剪贴板中暂无可用文本"
                    } else {
                        rawText = text
                        clipboardFeedback = null
                    }
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_content_paste),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text("粘贴剪贴板", modifier = Modifier.padding(start = UjsSpacing.sm))
            }
            if (rawText.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        rawText = ""
                        clipboardFeedback = null
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("清空")
                }
            }
        }

        clipboardFeedback?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = rawText,
            onValueChange = {
                rawText = it
                clipboardFeedback = null
            },
            label = { Text("取件短信内容（支持多条同时粘贴）") },
            placeholder = { Text("例如：【菜鸟驿站】凭 3-2-1048 到江苏大学西山菜鸟驿站取件") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )

        if (rawText.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = if (drafts.isEmpty()) "未识别到取件码，请检查文本或改用手动添加"
                        else "识别预览（共 ${drafts.size} 条）",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = if (drafts.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    drafts.forEach { draft ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.smallShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(UjsSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text(
                                    text = draft.pickupCode,
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val meta = listOf(draft.stationName, draft.courier, draft.shelfOrLocker, draft.waybillNo)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
            Button(
                onClick = { onConfirmImport(rawText) },
                enabled = drafts.isNotEmpty(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(
                    text = if (drafts.isNotEmpty()) "导入 ${drafts.size} 条" else "导入",
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                )
            }
        }
    }
}

@Composable
internal fun ParcelManualEditorSheetContent(
    editing: ParcelRecord?,
    onSave: (pickupCode: String, stationName: String, courier: String, shelfOrLocker: String, note: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pickupCode by remember(editing) { mutableStateOf(editing?.pickupCode.orEmpty()) }
    var stationName by remember(editing) { mutableStateOf(editing?.stationName.orEmpty()) }
    var courier by remember(editing) { mutableStateOf(editing?.courier.orEmpty()) }
    var shelfOrLocker by remember(editing) { mutableStateOf(editing?.shelfOrLocker.orEmpty()) }
    var note by remember(editing) { mutableStateOf(editing?.note.orEmpty()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text(
            text = if (editing == null) "手动添加取件码" else "编辑取件记录",
            style = MaterialTheme.typography.titleLarge,
        )

        OutlinedTextField(
            value = pickupCode,
            onValueChange = { pickupCode = it },
            label = { Text("取件码 *") },
            placeholder = { Text("例如 3-2-1048") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = stationName,
            onValueChange = { stationName = it },
            label = { Text("驿站 / 快递点") },
            placeholder = { Text("例如 江苏大学西山菜鸟驿站") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedTextField(
                value = courier,
                onValueChange = { courier = it },
                label = { Text("快递公司") },
                placeholder = { Text("京东 / 顺丰 / 中通") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = shelfOrLocker,
                onValueChange = { shelfOrLocker = it },
                label = { Text("货架 / 柜号") },
                placeholder = { Text("7号柜 23-32") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("备注（选填）") },
            placeholder = { Text("例如 教材 / 大件包裹") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
            Button(
                onClick = {
                    onSave(
                        pickupCode.trim(),
                        stationName.trim(),
                        courier.trim(),
                        shelfOrLocker.trim(),
                        note.trim(),
                    )
                },
                enabled = pickupCode.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = UjsTouchTarget.minimum),
            ) {
                Text(if (editing == null) "保存取件码" else "保存修改")
            }
        }
    }
}

private fun readClipboardExplicitly(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}
