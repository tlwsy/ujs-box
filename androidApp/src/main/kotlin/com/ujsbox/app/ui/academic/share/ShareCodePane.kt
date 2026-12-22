package com.ujsbox.app.ui.academic.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.ujsbox.app.AcademicCalendarBridge
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.SharePrivacyMode
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableShareCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.timetable.*

@Composable
internal fun ShareCodePane(
    content: AcademicUiState.Content,
    termConfig: TermCalendarConfig,
) {
    val context = LocalContext.current
    var nickname by rememberSaveable { mutableStateOf("") }
    var busyOnly by rememberSaveable { mutableStateOf(true) }
    var copyFeedback by remember { mutableStateOf<String?>(null) }

    val privacyMode = if (busyOnly) SharePrivacyMode.BUSY_ONLY else SharePrivacyMode.FULL

    val shareCode by produceState(
        initialValue = "",
        nickname,
        content.selectedTerm,
        content.termLabel,
        content.courses,
        termConfig,
        content.overlay,
        privacyMode,
    ) {
        value = withContext(Dispatchers.Default) {
            TimetableShareCodec.encode(
                nickname = nickname,
                term = content.selectedTerm,
                termLabel = content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                courses = content.courses,
                termConfig = termConfig,
                overlay = content.overlay,
                privacyMode = privacyMode,
            )
        }
    }

    val qrBitmap by produceState<Bitmap?>(initialValue = null, shareCode) {
        value = if (shareCode.isNotEmpty() && shareCode.length <= 2200) {
            withContext(Dispatchers.Default) { generateQrBitmap(shareCode, sizePx = 560) }
        } else {
            null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        OutlinedTextField(
            value = nickname,
            onValueChange = { if (it.length <= 24) nickname = it },
            label = { Text("显示昵称（选填，默认“同学”）") },
            placeholder = { Text("例如：302室友、小明") },
            supportingText = { Text("请勿填写学号、手机号等私人信息；分享码仅编码不加密。") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = busyOnly, role = Role.Switch, onValueChange = { busyOnly = it })
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "隐私仅看空课模式（推荐）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (busyOnly) {
                            "彻底剔除课程名称、教室、教师与备注，仅保留占用节次，适合约饭、约球与小组讨论。"
                        } else {
                            "完整模式将包含课名与教室，仍严格不含学号、教师、成绩、学分与个人备注。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = busyOnly, onCheckedChange = null)
            }
        }

        if (shareCode.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "当前课表日程超出单条分享码容量上限，请开启「隐私仅看空课模式」或精简多余自定义日程后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(UjsSpacing.lg),
                )
            }
        } else {
            // Local QR code card (zero network upload)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    if (qrBitmap != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = UjsRadius.cardShape,
                        ) {
                            Image(
                                bitmap = qrBitmap!!.asImageBitmap(),
                                contentDescription = "课表分享二维码",
                                modifier = Modifier
                                    .size(200.dp)
                                    .padding(UjsSpacing.sm),
                            )
                        }
                        Text(
                            text = "本机离线生成 · 好友在「共同空课」扫码或粘贴口令即可导入",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        Text(
                            text = "分享码较长（${shareCode.length} 字符），已省略二维码，请直接复制口令发送给好友。",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.smallShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = shareCode,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                }
            }

            copyFeedback?.let { feedback ->
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("UJS Box 课表分享码", shareCode))
                            copyFeedback = "已复制课表分享码，可直接发给微信/QQ 好友。"
                        } else {
                            copyFeedback = "无法访问系统剪贴板，请改用「分享口令」。"
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_copy),
                        contentDescription = stringResource(R.string.cd_copy_share_code),
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.width(UjsSpacing.xs))
                    Text("复制分享码")
                }

                FilledTonalButton(
                    onClick = {
                        val modeLabel = if (busyOnly) "仅忙闲空课" else "完整课表"
                        val label = nickname.trim().ifBlank { "同学" }
                        val message = "【UJS Box 课表分享 · $modeLabel】$label 的课表（复制整段到 UJS Box 共同空课即可导入）：\n$shareCode"
                        AcademicCalendarBridge.sharePlainText(
                            context = context,
                            subject = "UJS Box 课表分享",
                            text = message,
                        ).onFailure {
                            copyFeedback = "拉起系统分享失败，请直接点击「复制分享码」。"
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_share),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.width(UjsSpacing.xs))
                    Text("分享口令")
                }
            }
        }
    }
}


private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val offset = y * width
        for (x in 0 until width) {
            pixels[offset + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
}.getOrNull()
