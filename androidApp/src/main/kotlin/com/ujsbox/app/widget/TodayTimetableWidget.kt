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
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.academic.TimetableWidgetSnapshot
import com.ujsbox.feature.academic.WidgetCourseItem
import com.ujsbox.feature.academic.WidgetWeekMiniItem
import java.time.Instant
import java.time.ZoneId

class TodayTimetableWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayTimetableWidget()
}

private enum class WidgetDisplayMode {
    ONGOING,
    UPCOMING,
    TOMORROW_PREVIEW,
    ALL_FINISHED,
    NO_CLASS_TODAY,
    STALE_NEED_SYNC,
}

private data class ResolvedWidgetModel(
    val mode: WidgetDisplayMode,
    val statusBadge: String,
    val headerSubtitle: String,
    val holidayBadge: String?,
    val focusItem: WidgetCourseItem?,
    val listItems: List<WidgetCourseItem>,
    val remainingCount: Int,
    val weekCompactItems: List<WidgetWeekMiniItem>,
    val highlightWeekday: Int,
)

class TodayTimetableWidget : GlanceAppWidget() {
    companion object {
        private val COMPACT_SIZE = DpSize(120.dp, 110.dp)
        private val WIDE_SIZE = DpSize(250.dp, 110.dp)
        private val EXPANDED_SIZE = DpSize(250.dp, 240.dp)
        private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, WIDE_SIZE, EXPANDED_SIZE),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = TimetableWidgetStore.readSnapshot(context)
        val nowSec = System.currentTimeMillis() / 1000L
        val openAction = openAcademicAction(context)
        provideContent {
            GlanceTheme {
                val size = LocalSize.current
                if (snapshot == null) {
                    EmptyTimetableWidget(openAction)
                } else {
                    val model = resolveModel(snapshot, nowSec)
                    when {
                        size.width < 220.dp -> CompactTimetableWidget(model, openAction)
                        size.height < 210.dp -> WideTimetableWidget(model, openAction)
                        else -> ExpandedTimetableWidget(model, openAction)
                    }
                }
            }
        }
    }

    private fun openAcademicAction(context: Context): Action {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("ujsbox://academic"), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return actionStartActivity(intent)
    }

    private fun resolveModel(snapshot: TimetableWidgetSnapshot, nowSec: Long): ResolvedWidgetModel {
        val shanghaiNow = Instant.ofEpochSecond(nowSec).atZone(SHANGHAI_ZONE)
        val currentDateIso = shanghaiNow.toLocalDate().toString()
        val currentWeekday = shanghaiNow.dayOfWeek.value
        val currentHour = shanghaiNow.hour

        val (effectiveToday, effectiveTomorrow, holidayBadge, isStale) = when (currentDateIso) {
            snapshot.todayDateIso -> Quad(
                snapshot.todayItems,
                snapshot.tomorrowPreviewItems,
                snapshot.todayHolidayBadge,
                false,
            )
            snapshot.tomorrowDateIso -> Quad(
                snapshot.tomorrowPreviewItems,
                emptyList(),
                snapshot.tomorrowHolidayBadge,
                false,
            )
            else -> Quad(emptyList(), emptyList(), null, true)
        }

        if (isStale) {
            return ResolvedWidgetModel(
                mode = WidgetDisplayMode.STALE_NEED_SYNC,
                statusBadge = "轻触刷新",
                headerSubtitle = snapshot.weekStatusLabel,
                holidayBadge = null,
                focusItem = null,
                listItems = emptyList(),
                remainingCount = 0,
                weekCompactItems = snapshot.weekCompactItems,
                highlightWeekday = currentWeekday,
            )
        }

        val activeToday = effectiveToday.filterNot { it.isCancelled }
        val activeTomorrow = effectiveTomorrow.filterNot { it.isCancelled }
        val ongoing = activeToday.firstOrNull { nowSec in it.startEpochSeconds..it.endEpochSeconds }
        val upcoming = activeToday.filter { it.startEpochSeconds > nowSec }
        val remaining = buildList {
            if (ongoing != null) add(ongoing)
            addAll(upcoming)
        }

        if (ongoing != null) {
            return ResolvedWidgetModel(
                mode = WidgetDisplayMode.ONGOING,
                statusBadge = "正在上课",
                headerSubtitle = "${snapshot.weekStatusLabel} · 今日剩 ${remaining.size} 节",
                holidayBadge = holidayBadge,
                focusItem = ongoing,
                listItems = remaining,
                remainingCount = remaining.size,
                weekCompactItems = snapshot.weekCompactItems,
                highlightWeekday = currentWeekday,
            )
        }

        if (upcoming.isNotEmpty()) {
            return ResolvedWidgetModel(
                mode = WidgetDisplayMode.UPCOMING,
                statusBadge = "下节课程",
                headerSubtitle = "${snapshot.weekStatusLabel} · 今日剩 ${upcoming.size} 节",
                holidayBadge = holidayBadge,
                focusItem = upcoming.first(),
                listItems = upcoming,
                remainingCount = upcoming.size,
                weekCompactItems = snapshot.weekCompactItems,
                highlightWeekday = currentWeekday,
            )
        }

        // All classes today have ended (or evening on a free day): auto-preview tomorrow if classes exist.
        val shouldPreviewTomorrow = activeTomorrow.isNotEmpty() &&
            (activeToday.isNotEmpty() || currentHour >= 18)
        if (shouldPreviewTomorrow) {
            return ResolvedWidgetModel(
                mode = WidgetDisplayMode.TOMORROW_PREVIEW,
                statusBadge = "明日预告",
                headerSubtitle = "${snapshot.weekStatusLabel} · 明日 ${activeTomorrow.size} 节",
                holidayBadge = snapshot.tomorrowHolidayBadge,
                focusItem = activeTomorrow.first(),
                listItems = activeTomorrow,
                remainingCount = activeTomorrow.size,
                weekCompactItems = snapshot.weekCompactItems,
                highlightWeekday = currentWeekday,
            )
        }

        if (activeToday.isNotEmpty()) {
            return ResolvedWidgetModel(
                mode = WidgetDisplayMode.ALL_FINISHED,
                statusBadge = "今日已结课",
                headerSubtitle = "${snapshot.weekStatusLabel} · 共 ${activeToday.size} 节",
                holidayBadge = holidayBadge,
                focusItem = null,
                listItems = emptyList(),
                remainingCount = 0,
                weekCompactItems = snapshot.weekCompactItems,
                highlightWeekday = currentWeekday,
            )
        }

        return ResolvedWidgetModel(
            mode = WidgetDisplayMode.NO_CLASS_TODAY,
            statusBadge = "今日无课",
            headerSubtitle = snapshot.weekStatusLabel,
            holidayBadge = holidayBadge,
            focusItem = null,
            listItems = emptyList(),
            remainingCount = 0,
            weekCompactItems = snapshot.weekCompactItems,
            highlightWeekday = currentWeekday,
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun EmptyTimetableWidget(openAction: Action) {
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
            text = "UJS Box 课表",
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(GlanceModifier.height(UjsSpacing.xs))
        Text(
            text = "打开应用同步课表后，抬手即可查看今日错峰教室与明日早八预告。",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
            ),
            maxLines = 3,
        )
    }
}

@Composable
private fun CompactTimetableWidget(model: ResolvedWidgetModel, openAction: Action) {
    val focus = model.focusItem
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
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(
                text = model.statusBadge,
                highlighted = model.mode == WidgetDisplayMode.ONGOING,
            )
            Spacer(GlanceModifier.defaultWeight())
            model.holidayBadge?.let { badge ->
                Text(
                    text = badge,
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(GlanceModifier.height(UjsSpacing.sm))

        if (focus != null) {
            Text(
                text = focus.displayTitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 2,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = buildString {
                    append(focus.startText)
                    append("-")
                    append(focus.endText)
                    focus.staggerBadge?.let { append(" · ").append(it) }
                },
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = focus.room.ifBlank { "地点待定" },
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
                maxLines = 1,
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                text = model.headerSubtitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        } else {
            Spacer(GlanceModifier.defaultWeight())
            Text(
                text = when (model.mode) {
                    WidgetDisplayMode.STALE_NEED_SYNC -> "轻触打开 UJS Box 同步今日课表"
                    WidgetDisplayMode.ALL_FINISHED -> "今日课程已全部结束，好好休息"
                    else -> "今日无课，享受自由时间"
                },
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
                maxLines = 3,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = model.headerSubtitle,
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WideTimetableWidget(model: ResolvedWidgetModel, openAction: Action) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(
                text = model.statusBadge,
                highlighted = model.mode == WidgetDisplayMode.ONGOING,
            )
            Spacer(GlanceModifier.width(UjsSpacing.sm))
            Text(
                text = model.headerSubtitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            model.holidayBadge?.let { badge ->
                Spacer(GlanceModifier.width(UjsSpacing.xs))
                Text(
                    text = badge,
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(GlanceModifier.height(UjsSpacing.sm))

        if (model.listItems.isEmpty()) {
            Box(
                modifier = GlanceModifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = when (model.mode) {
                        WidgetDisplayMode.STALE_NEED_SYNC -> "课表快照已跨天，轻触打开应用更新今日排课。"
                        WidgetDisplayMode.ALL_FINISHED -> "今日课程已全部结束，明日暂无早课。"
                        else -> "今日无课，可轻触查看整周排课。"
                    },
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 13.sp,
                    ),
                    maxLines = 2,
                )
            }
        } else {
            val visibleItems = model.listItems.take(2)
            visibleItems.forEachIndexed { index, item ->
                if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                WidgetCourseRow(
                    item = item,
                    isPrimaryHighlight = index == 0 && model.mode == WidgetDisplayMode.ONGOING,
                    showTransition = index == 0,
                )
            }
            val overflow = model.listItems.size - visibleItems.size
            if (overflow > 0) {
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = "还有 $overflow 节课程 · 轻触查看全部",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ExpandedTimetableWidget(model: ResolvedWidgetModel, openAction: Action) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(
                text = model.statusBadge,
                highlighted = model.mode == WidgetDisplayMode.ONGOING,
            )
            Spacer(GlanceModifier.width(UjsSpacing.sm))
            Text(
                text = model.headerSubtitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            model.holidayBadge?.let { badge ->
                Spacer(GlanceModifier.width(UjsSpacing.xs))
                Text(
                    text = badge,
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(GlanceModifier.height(UjsSpacing.sm))

        if (model.listItems.isEmpty()) {
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = when (model.mode) {
                        WidgetDisplayMode.STALE_NEED_SYNC -> "课表快照已跨天，轻触打开 UJS Box 刷新今日日程。"
                        WidgetDisplayMode.ALL_FINISHED -> "今日课程已全部结束，好好休息。"
                        else -> "今日无课，下方可速览本周每日课量。"
                    },
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 13.sp,
                    ),
                    maxLines = 3,
                )
            }
        } else {
            Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                val visibleItems = model.listItems.take(4)
                visibleItems.forEachIndexed { index, item ->
                    if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                    WidgetCourseRow(
                        item = item,
                        isPrimaryHighlight = index == 0 && model.mode == WidgetDisplayMode.ONGOING,
                        showTransition = index == 0,
                    )
                }
                val overflow = model.listItems.size - visibleItems.size
                if (overflow > 0) {
                    Spacer(GlanceModifier.height(UjsSpacing.xs))
                    Text(
                        text = "其余 $overflow 节课程 · 轻触展开完整课表",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 11.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(GlanceModifier.height(UjsSpacing.sm))
        WeekOverviewStrip(
            weekItems = model.weekCompactItems,
            highlightWeekday = model.highlightWeekday,
        )
    }
}

@Composable
private fun StatusPill(text: String, highlighted: Boolean) {
    val bg = if (highlighted) GlanceTheme.colors.primary else GlanceTheme.colors.primaryContainer
    val fg = if (highlighted) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onPrimaryContainer
    Box(
        modifier = GlanceModifier
            .background(bg)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun WidgetCourseRow(
    item: WidgetCourseItem,
    isPrimaryHighlight: Boolean,
    showTransition: Boolean,
) {
    val container = if (isPrimaryHighlight) {
        GlanceTheme.colors.primaryContainer
    } else {
        GlanceTheme.colors.secondaryContainer
    }
    val primaryText = if (isPrimaryHighlight) {
        GlanceTheme.colors.onPrimaryContainer
    } else {
        GlanceTheme.colors.onSecondaryContainer
    }

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(container)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = GlanceModifier.width(UjsTouchTarget.minimum),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = item.startText,
                style = TextStyle(
                    color = primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Text(
                text = item.staggerBadge ?: item.endText,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 10.sp,
                ),
                maxLines = 1,
            )
        }
        Spacer(GlanceModifier.width(UjsSpacing.sm))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = item.displayTitle,
                style = TextStyle(
                    color = primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            val subtitle = buildString {
                append(item.room.ifBlank { "地点待定" })
                if (showTransition && !item.transitionHintLabel.isNullOrBlank()) {
                    append(" · ").append(item.transitionHintLabel)
                }
            }
            Text(
                text = subtitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WeekOverviewStrip(
    weekItems: List<WidgetWeekMiniItem>,
    highlightWeekday: Int,
) {
    val countsByDay = weekItems.groupingBy { it.weekday }.eachCount()
    val hasWeekend = (countsByDay[6] ?: 0) > 0 || (countsByDay[7] ?: 0) > 0 || highlightWeekday >= 6
    val days = if (hasWeekend) (1..7) else (1..5)
    val labels = arrayOf("", "一", "二", "三", "四", "五", "六", "日")

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        days.forEach { day ->
            val count = countsByDay[day] ?: 0
            val isToday = day == highlightWeekday
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = labels[day],
                    style = TextStyle(
                        color = if (isToday) GlanceTheme.colors.primary else GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = if (count > 0) "${count}节" else "—",
                    style = TextStyle(
                        color = if (count > 0) GlanceTheme.colors.onSurface else GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = if (isToday || count > 0) FontWeight.Bold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}
