package com.ujsbox.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelWaybillParser
import com.ujsbox.feature.parcel.ParcelWaybillSearchPhase
import com.ujsbox.feature.parcel.WaybillSearchState
import com.ujsbox.feature.parcel.WaybillTraceNode

/**
 * Compact inline waybill lookup card embedded directly inside the 取件码 tab.
 * Submitting a waybill automatically adds arrived parcels to the pending pickup list or
 * tracks in-transit parcels under "在途快递".
 */
@Composable
internal fun ParcelInlineWaybillSearchCard(
    searchState: WaybillSearchState,
    hasNativeSession: Boolean,
    isLoggingOut: Boolean,
    onEvent: (ParcelUiEvent) -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun submitQuery(raw: String) {
        keyboard?.hide()
        onEvent(ParcelUiEvent.SearchWaybill(raw))
    }

    fun pasteAndSearch() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (raw.isBlank()) {
            Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
            return
        }
        val extracted = ParcelWaybillParser.extractWaybillNo(raw)
        if (extracted.isEmpty()) {
            onEvent(ParcelUiEvent.UpdateWaybillQuery(raw.trim()))
            Toast.makeText(context, "未从剪贴板识别到运单号，请手动编辑", Toast.LENGTH_SHORT).show()
        } else {
            onEvent(ParcelUiEvent.UpdateWaybillQuery(extracted))
            submitQuery(extracted)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "查快递 / 添加运单",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (hasNativeSession) {
                    "输入或粘贴运单号，已到站自动显示取件码，未到站自动加入在途快递。"
                } else {
                    "登录淘宝后输入运单号，自动查取件码或在途物流并加入列表。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = searchState.query,
                onValueChange = { onEvent(ParcelUiEvent.UpdateWaybillQuery(it)) },
                singleLine = true,
                placeholder = { Text("输入运单号（支持京东/顺丰/三通一达等）") },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (searchState.query.isNotEmpty()) {
                        IconButton(
                            onClick = { onEvent(ParcelUiEvent.ClearWaybillSearch) },
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cd_clear_search),
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitQuery(searchState.query) }),
                shape = UjsRadius.smallShape,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                FilledTonalButton(
                    onClick = ::pasteAndSearch,
                    enabled = !isLoggingOut && searchState.phase != ParcelWaybillSearchPhase.SEARCHING,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_paste),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("粘贴查单", modifier = Modifier.padding(start = UjsSpacing.sm))
                }
                Button(
                    onClick = { submitQuery(searchState.query) },
                    enabled = searchState.query.isNotBlank() &&
                        !isLoggingOut &&
                        searchState.phase != ParcelWaybillSearchPhase.SEARCHING,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text(
                        text = if (searchState.phase == ParcelWaybillSearchPhase.SEARCHING) "查询中…" else "查询并添加",
                        modifier = Modifier.padding(start = UjsSpacing.sm),
                    )
                }
            }

            when (searchState.phase) {
                ParcelWaybillSearchPhase.SEARCHING -> {
                    Text(
                        text = searchState.message ?: "正在查询运单物流与到站状态…",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UjsLoadingSkeleton(itemCount = 1)
                }

                ParcelWaybillSearchPhase.LOGIN_REQUIRED -> {
                    WaybillInlineStatusBanner(
                        message = searchState.message ?: "需要登录淘宝账号后再查询运单",
                        isError = false,
                        actionLabel = "前往登录",
                        onAction = { onOpenTaobaoAuth(false) },
                    )
                }

                ParcelWaybillSearchPhase.RISK_CONTROL -> {
                    WaybillInlineStatusBanner(
                        message = searchState.message ?: "触发淘宝安全验证，完成后自动恢复查单",
                        isError = false,
                        actionLabel = "去验证",
                        onAction = { onOpenTaobaoAuth(true) },
                    )
                }

                ParcelWaybillSearchPhase.NOT_FOUND,
                ParcelWaybillSearchPhase.ERROR,
                -> {
                    WaybillInlineStatusBanner(
                        message = searchState.message ?: "暂未查到该运单记录，请核对单号后重试",
                        isError = searchState.phase == ParcelWaybillSearchPhase.ERROR,
                        actionLabel = "重试",
                        onAction = { submitQuery(searchState.query) },
                    )
                }

                ParcelWaybillSearchPhase.IDLE,
                ParcelWaybillSearchPhase.RESULT,
                -> Unit
            }
        }
    }
}

@Composable
private fun WaybillInlineStatusBanner(
    message: String,
    isError: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = UjsRadius.smallShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onAction,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(actionLabel)
            }
        }
    }
}

/**
 * In-transit parcel card displayed inside the 取件码 list for waybills that have not yet arrived at a station.
 */
@Composable
internal fun ParcelInTransitCard(
    record: ParcelRecord,
    onRefresh: () -> Unit,
    onCopyWaybill: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember(record.id) { mutableStateOf(false) }
    val latestTrace = record.traces.firstOrNull()

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(
                    text = record.courier.ifBlank { "快递包裹" },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = UjsRadius.capsuleShape,
                ) {
                    Text(
                        text = record.transitStatusLabel.ifBlank { "在途" },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
            }

            if (record.waybillNo.isNotBlank()) {
                Text(
                    text = "运单号 ${record.waybillNo}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (latestTrace != null) {
                Text(
                    text = if (latestTrace.formatTime.isNotBlank()) {
                        "${latestTrace.formatTime} · ${latestTrace.detail.ifBlank { latestTrace.actionDesc }}"
                    } else {
                        latestTrace.detail.ifBlank { latestTrace.actionDesc }
                    },
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = "在途运输中，到达菜鸟驿站后点同步将自动更新取件码",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded && record.traces.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                ParcelWaybillTimelineBlock(traces = record.traces)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                if (record.traces.isNotEmpty()) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (expanded) "收起物流" else "查看物流 (${record.traces.size})")
                        Icon(
                            painter = painterResource(
                                if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                }
                IconButton(
                    onClick = onCopyWaybill,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.cd_copy_pickup_code))
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.cd_delete_parcel))
                }
            }
        }
    }
}

@Composable
internal fun ParcelWaybillTimelineBlock(traces: List<WaybillTraceNode>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        traces.forEachIndexed { index, node ->
            val isLatest = index == 0
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = UjsSpacing.xs),
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isLatest) UjsSpacing.md else UjsSpacing.sm)
                            .clip(UjsRadius.capsuleShape)
                            .background(
                                if (isLatest) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                            ),
                    )
                    if (index < traces.lastIndex) {
                        Spacer(Modifier.height(UjsSpacing.xs))
                        Box(
                            modifier = Modifier
                                .width(UjsSpacing.xs / 2)
                                .height(UjsSpacing.xl)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            text = node.actionDesc,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isLatest) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (node.formatTime.isNotBlank()) {
                            Text(
                                text = node.formatTime,
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (node.detail.isNotBlank()) {
                        Text(
                            text = node.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isLatest) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
