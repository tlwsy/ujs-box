package com.ujsbox.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.ujsbox.app.MainActivity
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.feature.parcel.ParcelWidgetItem
import com.ujsbox.feature.parcel.ParcelWidgetSnapshot

private const val WIDGET_SOON_MS = 48L * 3_600_000L
private const val WIDGET_OVERDUE_MS = 72L * 3_600_000L

class ParcelPickupWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ParcelPickupWidget()
}

private enum class ParcelItemUrgency { NORMAL, SOON, OVERDUE }

private data class ResolvedParcelWidgetModel(
    val isMaintenance: Boolean,
    val pendingCount: Int,
    val inTransitCount: Int,
    val soonCount: Int,
    val overdueCount: Int,
    val pendingItems: List<Pair<ParcelWidgetItem, ParcelItemUrgency>>,
    val inTransitItems: List<ParcelWidgetItem>,
)

class ParcelPickupWidget : GlanceAppWidget() {
    companion object {
        private val COMPACT_SIZE = DpSize(120.dp, 110.dp)
        private val WIDE_SIZE = DpSize(250.dp, 110.dp)
        private val EXPANDED_SIZE = DpSize(250.dp, 240.dp)
    }

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, WIDE_SIZE, EXPANDED_SIZE),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = ParcelWidgetStore.readSnapshot(context)
        val nowMs = System.currentTimeMillis()
        val openPickupAction = openParcelAction(context, identityTab = false)
        val openIdentityAction = openParcelAction(context, identityTab = true)
        provideContent {
            GlanceTheme {
                val size = LocalSize.current
                if (snapshot == null) {
                    EmptyParcelWidget(openPickupAction)
                } else {
                    val model = resolveModel(snapshot, nowMs)
                    when {
                        size.width < 220.dp -> CompactParcelWidget(model, openPickupAction)
                        size.height < 210.dp -> WideParcelWidget(model, openPickupAction, openIdentityAction)
                        else -> ExpandedParcelWidget(model, openPickupAction, openIdentityAction)
                    }
                }
            }
        }
    }

    private fun openParcelAction(context: Context, identityTab: Boolean): Action {
        val uri = if (identityTab) "ujsbox://parcel?tab=identity" else "ujsbox://parcel"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return actionStartActivity(intent)
    }

    private fun resolveModel(snapshot: ParcelWidgetSnapshot, nowMs: Long): ResolvedParcelWidgetModel {
        if (snapshot.isMaintenance) {
            return ResolvedParcelWidgetModel(
                isMaintenance = true,
                pendingCount = 0,
                inTransitCount = 0,
                soonCount = 0,
                overdueCount = 0,
                pendingItems = emptyList(),
                inTransitItems = emptyList(),
            )
        }
        val evaluated = snapshot.pendingItems.map { item ->
            val age = if (item.arrivedAtEpochMillis > 0L) nowMs - item.arrivedAtEpochMillis else 0L
            val urgency = when {
                age >= WIDGET_OVERDUE_MS -> ParcelItemUrgency.OVERDUE
                age >= WIDGET_SOON_MS -> ParcelItemUrgency.SOON
                else -> ParcelItemUrgency.NORMAL
            }
            item to urgency
        }.sortedWith(
            compareByDescending<Pair<ParcelWidgetItem, ParcelItemUrgency>> { it.second == ParcelItemUrgency.OVERDUE }
                .thenByDescending { it.second == ParcelItemUrgency.SOON }
                .thenByDescending { it.first.arrivedAtEpochMillis },
        )
        val overdueCount = maxOf(snapshot.overdueCount, evaluated.count { it.second == ParcelItemUrgency.OVERDUE })
        val soonCount = maxOf(snapshot.soonCount, evaluated.count { it.second == ParcelItemUrgency.SOON })
        return ResolvedParcelWidgetModel(
            isMaintenance = false,
            pendingCount = snapshot.pendingCount,
            inTransitCount = snapshot.inTransitCount,
            soonCount = soonCount,
            overdueCount = overdueCount,
            pendingItems = evaluated,
            inTransitItems = snapshot.inTransitItems,
        )
    }
}

@Composable
private fun EmptyParcelWidget(openAction: Action) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "UJS Box 驿站取件",
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(GlanceModifier.height(UjsSpacing.xs))
        Text(
            text = "暂无待取件",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
            ),
            maxLines = 2,
        )
    }
}

@Composable
private fun CompactParcelWidget(model: ResolvedParcelWidgetModel, openAction: Action) {
    val focus = model.pendingItems.firstOrNull()
    val inTransit = model.inTransitItems.firstOrNull()
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        ParcelWidgetStatusPill(
            text = when {
                model.isMaintenance -> "维护中"
                model.overdueCount > 0 -> "滞留 ${model.overdueCount} 件"
                model.pendingCount > 0 -> "待取 ${model.pendingCount} 件"
                model.inTransitCount > 0 -> "在途 ${model.inTransitCount} 件"
                else -> "驿站取件"
            },
            isAlert = model.overdueCount > 0 && !model.isMaintenance,
        )

        Spacer(GlanceModifier.height(UjsSpacing.sm))

        when {
            model.isMaintenance -> {
                Spacer(GlanceModifier.defaultWeight())
                Text(
                    text = "驿站取件服务维护中，轻触查看公告。",
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                    maxLines = 3,
                )
            }
            focus != null -> {
                val (item, urgency) = focus
                Text(
                    text = item.pickupCode,
                    style = TextStyle(
                        color = if (urgency == ParcelItemUrgency.OVERDUE) GlanceTheme.colors.error else GlanceTheme.colors.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = item.stationName.ifBlank { "校园驿站" },
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                    maxLines = 2,
                )
                Spacer(GlanceModifier.defaultWeight())
                val footer = buildString {
                    if (item.courier.isNotBlank()) append(item.courier)
                    if (model.pendingCount > 1) {
                        if (isNotEmpty()) append(" · ")
                        append("共 ${model.pendingCount} 件")
                    } else if (model.inTransitCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${model.inTransitCount} 在途")
                    }
                }.ifBlank { "轻触查看全部取件码" }
                Text(
                    text = footer,
                    style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 11.sp),
                    maxLines = 1,
                )
            }
            inTransit != null -> {
                Text(
                    text = inTransit.transitStatusLabel.ifBlank { "运输中" },
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = listOf(inTransit.courier, inTransit.pickupCode.takeIf { it.isNotBlank() }?.let { "尾号 $it" })
                        .filterNotNull()
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifBlank { "快递在途" },
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                    maxLines = 2,
                )
                Spacer(GlanceModifier.defaultWeight())
                Text(
                    text = "轻触刷新物流",
                    style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 11.sp),
                    maxLines = 1,
                )
            }
            else -> {
                Spacer(GlanceModifier.defaultWeight())
                Text(
                    text = "暂无待取件",
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun WideParcelWidget(
    model: ResolvedParcelWidgetModel,
    openPickupAction: Action,
    openIdentityAction: Action,
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openPickupAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        ParcelWidgetHeader(model, openIdentityAction)
        Spacer(GlanceModifier.height(UjsSpacing.sm))

        when {
            model.isMaintenance -> {
                Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "驿站取件维护中，轻触查看公告或打开官方页面。",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                        maxLines = 2,
                    )
                }
            }
            model.pendingItems.isNotEmpty() -> {
                val visible = model.pendingItems.take(2)
                visible.forEachIndexed { index, (item, urgency) ->
                    if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                    ParcelWidgetRow(item, urgency)
                }
                val overflow = model.pendingCount - visible.size
                if (overflow > 0) {
                    Spacer(GlanceModifier.height(UjsSpacing.xs))
                    Text(
                        text = "还有 $overflow 件待取包裹 · 轻触查看全部",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
            }
            model.inTransitItems.isNotEmpty() -> {
                val visible = model.inTransitItems.take(2)
                visible.forEachIndexed { index, item ->
                    if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                    ParcelWidgetInTransitRow(item)
                }
            }
            else -> {
                Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "暂无待取件",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandedParcelWidget(
    model: ResolvedParcelWidgetModel,
    openPickupAction: Action,
    openIdentityAction: Action,
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openPickupAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        ParcelWidgetHeader(model, openIdentityAction)
        Spacer(GlanceModifier.height(UjsSpacing.sm))

        when {
            model.isMaintenance -> {
                Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "驿站取件维护中，轻触查看公告或打开官方页面。",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                        maxLines = 3,
                    )
                }
            }
            model.pendingItems.isEmpty() && model.inTransitItems.isEmpty() -> {
                Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "暂无待取件",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                        maxLines = 1,
                    )
                }
            }
            else -> {
                Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                    val visiblePending = model.pendingItems.take(4)
                    visiblePending.forEachIndexed { index, (item, urgency) ->
                        if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                        ParcelWidgetRow(item, urgency)
                    }
                    val overflow = model.pendingCount - visiblePending.size
                    if (overflow > 0) {
                        Spacer(GlanceModifier.height(UjsSpacing.xs))
                        Text(
                            text = "其余 $overflow 件待取包裹 · 轻触展开完整列表",
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                            maxLines = 1,
                        )
                    }
                    if (model.inTransitItems.isNotEmpty() && visiblePending.size < 4) {
                        Spacer(GlanceModifier.height(UjsSpacing.sm))
                        val slots = (4 - visiblePending.size).coerceAtMost(2)
                        model.inTransitItems.take(slots).forEachIndexed { index, item ->
                            if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                            ParcelWidgetInTransitRow(item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParcelWidgetHeader(model: ResolvedParcelWidgetModel, openIdentityAction: Action) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ParcelWidgetStatusPill(
            text = when {
                model.isMaintenance -> "维护中"
                model.overdueCount > 0 -> "滞留预警 · ${model.overdueCount} 件"
                model.pendingCount > 0 -> "待取 · ${model.pendingCount} 件"
                model.inTransitCount > 0 -> "在途 · ${model.inTransitCount} 件"
                else -> "驿站取件"
            },
            isAlert = model.overdueCount > 0 && !model.isMaintenance,
        )
        Spacer(GlanceModifier.width(UjsSpacing.sm))
        val subtitle = when {
            model.isMaintenance -> ""
            model.pendingCount > 0 && model.inTransitCount > 0 -> "${model.inTransitCount} 件在途"
            model.soonCount > 0 -> "${model.soonCount} 件超48h"
            else -> "江大校园驿站"
        }
        Text(
            text = subtitle,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        if (!model.isMaintenance) {
            Box(
                modifier = GlanceModifier
                    .background(GlanceTheme.colors.secondaryContainer)
                    .cornerRadius(UjsRadius.small)
                    .clickable(openIdentityAction)
                    .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "身份码",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSecondaryContainer,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ParcelWidgetStatusPill(text: String, isAlert: Boolean) {
    val bg = if (isAlert) GlanceTheme.colors.errorContainer else GlanceTheme.colors.primaryContainer
    val fg = if (isAlert) GlanceTheme.colors.onErrorContainer else GlanceTheme.colors.onPrimaryContainer
    Box(
        modifier = GlanceModifier
            .background(bg)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

@Composable
private fun ParcelWidgetRow(item: ParcelWidgetItem, urgency: ParcelItemUrgency) {
    val bg = when (urgency) {
        ParcelItemUrgency.OVERDUE -> GlanceTheme.colors.errorContainer
        ParcelItemUrgency.SOON -> GlanceTheme.colors.primaryContainer
        ParcelItemUrgency.NORMAL -> GlanceTheme.colors.secondaryContainer
    }
    val fg = when (urgency) {
        ParcelItemUrgency.OVERDUE -> GlanceTheme.colors.onErrorContainer
        ParcelItemUrgency.SOON -> GlanceTheme.colors.onPrimaryContainer
        ParcelItemUrgency.NORMAL -> GlanceTheme.colors.onSecondaryContainer
    }
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(bg)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.pickupCode,
            style = TextStyle(color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Spacer(GlanceModifier.width(UjsSpacing.sm))
        val meta = listOf(item.stationName, item.courier, item.shelfOrLocker)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { "待取包裹" }
        Text(
            text = meta,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        if (urgency != ParcelItemUrgency.NORMAL) {
            Spacer(GlanceModifier.width(UjsSpacing.xs))
            Text(
                text = if (urgency == ParcelItemUrgency.OVERDUE) "滞留" else "48h+",
                style = TextStyle(
                    color = if (urgency == ParcelItemUrgency.OVERDUE) GlanceTheme.colors.error else GlanceTheme.colors.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ParcelWidgetInTransitRow(item: ParcelWidgetItem) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.transitStatusLabel.ifBlank { "在途" },
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Spacer(GlanceModifier.width(UjsSpacing.sm))
        val meta = listOfNotNull(
            item.courier.takeIf { it.isNotBlank() },
            item.pickupCode.takeIf { it.isNotBlank() }?.let { "尾号 $it" },
        ).joinToString(" · ").ifBlank { "物流追踪中" }
        Text(
            text = meta,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
    }
}
