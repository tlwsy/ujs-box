package com.ujsbox.app.ui.dashboard

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.ui.serviceIconRes
import com.ujsbox.feature.portal.CampusHubState
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.portal.DashboardCard
import com.ujsbox.feature.portal.DashboardCardDensity

/**
 * Shared dashboard editor content used both inline on [TodayDashboardScreen] and inside
 * [DashboardCustomizationSheet] from MeScreen. Editing state remains purely in UI layer.
 */
@Composable
internal fun DashboardEditorContent(
    prefs: CampusHubState,
    onAddShortcut: (String) -> Unit,
    onRemoveShortcut: (String) -> Unit,
    onMoveShortcut: (Int, Int) -> Unit,
    onToggleCard: (String) -> Unit,
    onMoveCard: (Int, Int) -> Unit,
    onSetCardDensity: (String, DashboardCardDensity) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    showHeaderActions: Boolean = true,
) {
    var showShortcutPicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
    ) {
        if (showHeaderActions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("自定义今日页", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "拖动左侧手柄排序，点按开关控制显隐，改动即时保存。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onDone,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }
        }

        Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(UjsSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_water_drop),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    "进行中的饮水、洗衣与待核对订单始终置顶，不受排序或隐藏影响。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (prefs.preferenceError) {
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "偏好设置读写失败，请重试或恢复默认布局。",
                    modifier = Modifier.padding(UjsSpacing.md),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }

        // Section 1: Shortcuts customization (merged with pinned services)
        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "快捷入口",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    onClick = { showShortcutPicker = true },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_add), null, Modifier.size(UjsSpacing.lg))
                    Text("添加快捷入口", modifier = Modifier.padding(start = UjsSpacing.xs))
                }
            }
            if (prefs.shortcuts.isEmpty()) {
                Surface(
                    shape = UjsRadius.cardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "暂无快捷入口，可点上方“添加快捷入口”选择常用服务。",
                        modifier = Modifier.padding(UjsSpacing.lg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                DraggableEditList(
                    items = prefs.shortcuts,
                    itemKey = { it.key },
                    itemLabel = { it.title },
                    rolePrefix = "快捷入口",
                    onMove = onMoveShortcut,
                ) { service, _, isDragged, dragHandleModifier ->
                    ShortcutEditRow(
                        service = service,
                        isDragged = isDragged,
                        dragHandleModifier = dragHandleModifier,
                        onRemove = { onRemoveShortcut(service.key) },
                    )
                }
            }
        }

        // Section 2: Dashboard cards ordering, visibility, and density
        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Text(
                "今日卡片",
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            DraggableEditList(
                items = prefs.cards,
                itemKey = { it.key },
                itemLabel = { it.title },
                rolePrefix = "卡片",
                onMove = onMoveCard,
            ) { card, _, isDragged, dragHandleModifier ->
                DashboardCardEditRow(
                    card = card,
                    isDragged = isDragged,
                    dragHandleModifier = dragHandleModifier,
                    onToggleVisible = { onToggleCard(card.key) },
                    onSelectDensity = { density -> onSetCardDensity(card.key, density) },
                )
            }
        }

        // Section 3: Reset action
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            OutlinedButton(
                onClick = onReset,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.weight(1f).heightIn(min = UjsTouchTarget.minimum),
            ) {
                Text("恢复默认布局")
            }
            if (!showHeaderActions) {
                FilledTonalButton(
                    onClick = onDone,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.weight(1f).heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }
        }
    }

    if (showShortcutPicker) {
        DashboardShortcutPickerSheet(
            prefs = prefs,
            onAdd = onAddShortcut,
            onRemove = onRemoveShortcut,
            onDismiss = { showShortcutPicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardCustomizationSheet(
    hub: CampusHubViewModel,
    onDismiss: () -> Unit,
) {
    val prefs by hub.state.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Text("今日首页自定义", style = MaterialTheme.typography.titleLarge)
            DashboardEditorContent(
                prefs = prefs,
                onAddShortcut = hub::addShortcut,
                onRemoveShortcut = hub::removeShortcut,
                onMoveShortcut = hub::moveShortcut,
                onToggleCard = hub::toggleCard,
                onMoveCard = hub::moveCard,
                onSetCardDensity = hub::setCardDensity,
                onReset = hub::resetDashboardPreferences,
                onDone = onDismiss,
                showHeaderActions = false,
            )
        }
    }
}

@Composable
private fun <T> DraggableEditList(
    items: List<T>,
    itemKey: (T) -> String,
    itemLabel: (T) -> String,
    rolePrefix: String,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    rowContent: @Composable (item: T, index: Int, isDragged: Boolean, dragHandleModifier: Modifier) -> Unit,
) {
    val latestItems by rememberUpdatedState(items)
    val latestOnMove by rememberUpdatedState(onMove)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val fallbackHeightPx = with(density) { (UjsTouchTarget.minimum + UjsSpacing.md).toPx() }
    val itemHeights = remember { mutableStateMapOf<String, Int>() }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        items.forEachIndexed { index, item ->
            val currentKey = itemKey(item)
            key(currentKey) {
                val isDragged = draggedKey == currentKey
                val label = itemLabel(item)
                val actions = buildList {
                    if (index > 0) {
                        add(CustomAccessibilityAction("上移$rolePrefix$label") {
                            latestOnMove(index, index - 1)
                            true
                        })
                    }
                    if (index < items.lastIndex) {
                        add(CustomAccessibilityAction("下移$rolePrefix$label") {
                            latestOnMove(index, index + 1)
                            true
                        })
                    }
                }
                val dragHandleModifier = Modifier
                    .size(UjsTouchTarget.minimum)
                    .semantics {
                        contentDescription = "拖动排序$rolePrefix$label"
                        customActions = actions
                    }
                    .pointerInput(currentKey) {
                        detectDragGestures(
                            onDragStart = {
                                draggedKey = currentKey
                                dragOffsetY = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragEnd = {
                                draggedKey = null
                                dragOffsetY = 0f
                            },
                            onDragCancel = {
                                draggedKey = null
                                dragOffsetY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetY += dragAmount.y
                                val list = latestItems
                                val currentIdx = list.indexOfFirst { itemKey(it) == currentKey }
                                if (currentIdx < 0) return@detectDragGestures
                                if (dragOffsetY > 0f && currentIdx < list.lastIndex) {
                                    val nextKey = itemKey(list[currentIdx + 1])
                                    val nextH = (itemHeights[nextKey]?.toFloat() ?: fallbackHeightPx)
                                    if (dragOffsetY > nextH * 0.5f) {
                                        latestOnMove(currentIdx, currentIdx + 1)
                                        dragOffsetY -= nextH
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                } else if (dragOffsetY < 0f && currentIdx > 0) {
                                    val prevKey = itemKey(list[currentIdx - 1])
                                    val prevH = (itemHeights[prevKey]?.toFloat() ?: fallbackHeightPx)
                                    if (dragOffsetY < -prevH * 0.5f) {
                                        latestOnMove(currentIdx, currentIdx - 1)
                                        dragOffsetY += prevH
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                        )
                    }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragged) dragOffsetY else 0f
                        }
                        .onSizeChanged { size ->
                            itemHeights[currentKey] = size.height
                        },
                ) {
                    rowContent(item, index, isDragged, dragHandleModifier)
                }
            }
        }
    }
}

@Composable
private fun ShortcutEditRow(
    service: CampusService,
    isDragged: Boolean,
    dragHandleModifier: Modifier,
    onRemove: () -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = if (isDragged) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.xs, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Box(modifier = dragHandleModifier, contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_drag_indicator),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painter = painterResource(serviceIconRes(service.key)),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Column(
                modifier = Modifier.weight(1f).padding(start = UjsSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(service.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    service.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "移除快捷入口${service.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DashboardCardEditRow(
    card: DashboardCard,
    isDragged: Boolean,
    dragHandleModifier: Modifier,
    onToggleVisible: () -> Unit,
    onSelectDensity: (DashboardCardDensity) -> Unit,
) {
    val containerColor = when {
        isDragged -> MaterialTheme.colorScheme.surfaceContainerHigh
        card.visible -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }
    Surface(
        shape = UjsRadius.cardShape,
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.xs, vertical = UjsSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Box(modifier = dragHandleModifier, contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_drag_indicator),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = UjsTouchTarget.minimum)
                        .toggleable(
                            value = card.visible,
                            role = Role.Switch,
                            onValueChange = { onToggleVisible() },
                        )
                        .padding(end = UjsSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    Icon(
                        painter = painterResource(dashboardCardIconRes(card.key)),
                        contentDescription = null,
                        tint = if (card.visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Column(
                        modifier = Modifier.weight(1f).alpha(if (card.visible) 1f else 0.6f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(card.title, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (card.visible) {
                                if (card.supportsDensity) {
                                    "显示中 · ${if (card.density == DashboardCardDensity.COMPACT) card.compactLabel else card.detailedLabel}"
                                } else {
                                    "显示中"
                                }
                            } else {
                                "已隐藏"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = card.visible, onCheckedChange = null)
                }
            }

            if (card.visible && card.supportsDensity) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = UjsTouchTarget.minimum, end = UjsSpacing.md, bottom = UjsSpacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    FilterChip(
                        selected = card.density == DashboardCardDensity.COMPACT,
                        onClick = { onSelectDensity(DashboardCardDensity.COMPACT) },
                        label = { Text(card.compactLabel.ifBlank { "简洁" }) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                    FilterChip(
                        selected = card.density == DashboardCardDensity.DETAILED,
                        onClick = { onSelectDensity(DashboardCardDensity.DETAILED) },
                        label = { Text(card.detailedLabel.ifBlank { "详细" }) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardShortcutPickerSheet(
    prefs: CampusHubState,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectedKeys = remember(prefs.shortcuts) { prefs.shortcuts.map { it.key }.toSet() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm))
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("管理快捷入口", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "与服务页置顶共用同一份列表，点按即可增删。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("确定")
                }
            }

            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    prefs.allServices.forEachIndexed { index, service ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                        }
                        val selected = service.key in selectedKeys
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = UjsTouchTarget.minimum)
                                .toggleable(
                                    value = selected,
                                    role = Role.Checkbox,
                                    onValueChange = { checked ->
                                        if (checked) onAdd(service.key) else onRemove(service.key)
                                    },
                                )
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            Icon(
                                painter = painterResource(serviceIconRes(service.key)),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(UjsSpacing.xl),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text(service.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    service.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                painter = painterResource(
                                    if (selected) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked,
                                ),
                                contentDescription = if (selected) "已添加${service.title}" else "未添加${service.title}",
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun dashboardCardIconRes(key: String): Int = when (key) {
    "academic" -> R.drawable.ic_calendar_today
    "volunteer" -> R.drawable.ic_volunteer_activism
    "mail" -> R.drawable.ic_mail
    "bus" -> R.drawable.ic_directions_bus
    "study" -> R.drawable.ic_local_library
    "parcel" -> R.drawable.ic_inventory_2
    "card" -> R.drawable.ic_credit_card
    "bath" -> R.drawable.ic_shower
    else -> R.drawable.ic_dashboard
}
