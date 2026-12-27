package com.ujsbox.app.ui.scan

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.shared.ScanRoute
import com.ujsbox.shared.UnknownQrKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnifiedScanUnknownSheet(
    route: ScanRoute.Unknown,
    onRescan: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember(route.rawContent) { mutableStateOf(false) }
    val safeUrl = route.safeUrl?.takeIf { route.kind == UnknownQrKind.HTTP_URL }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(
                        if (safeUrl != null) R.drawable.ic_open_in_new else R.drawable.ic_qr_code,
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
                Text(
                    text = if (safeUrl != null) "网址" else "文本",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = route.rawContent,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = UjsSpacing.xxxl * 6)
                            .verticalScroll(rememberScrollState())
                            .padding(UjsSpacing.lg),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                if (safeUrl != null) {
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            onDismiss()
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text("打开", Modifier.padding(start = UjsSpacing.sm))
                    }
                    OutlinedButton(
                        onClick = {
                            copyPlainText(context, route.rawContent)
                            copied = true
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(if (copied) R.drawable.ic_check_circle else R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(if (copied) "已复制" else "复制", Modifier.padding(start = UjsSpacing.sm))
                    }
                } else {
                    Button(
                        onClick = {
                            copyPlainText(context, route.rawContent)
                            copied = true
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(if (copied) R.drawable.ic_check_circle else R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(if (copied) "已复制" else "复制", Modifier.padding(start = UjsSpacing.sm))
                    }
                }
            }

            TextButton(
                onClick = onRescan,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_qr_code_scanner),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text("继续扫码", Modifier.padding(start = UjsSpacing.sm))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnifiedScanTimetableSheet(
    route: ScanRoute.TimetableShare,
    requiresLogin: Boolean = false,
    onLogin: () -> Unit = {},
    onImport: (nicknameOverride: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val timetable = route.timetable
    var nickname by rememberSaveable(route.rawContent) { mutableStateOf(timetable.nickname) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_calendar_today),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = timetable.termLabel.ifBlank { timetable.termKey },
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${timetable.slots.size} 门时段",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!requiresLogin) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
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
                    onClick = {
                        if (requiresLogin) {
                            onLogin()
                        } else {
                            onImport(nickname.trim().takeIf { it.isNotEmpty() })
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (requiresLogin) "登录校内账号" else "导入课表")
                }
            }
        }
    }
}

private fun copyPlainText(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("qr", text))
}
