package com.ujsbox.app.ui.academic.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.UjsAcademicCalendar
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.timetable.*

enum class AcademicEcosystemTab {
    CALENDAR,
    SHARE,
    COMPARE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AcademicEcosystemSheet(
    content: AcademicUiState.Content,
    initialTab: AcademicEcosystemTab,
    onImportFriend: (shareCode: String, nicknameOverride: String?) -> Unit,
    onRenameFriend: (id: String, nickname: String) -> Unit,
    onRemoveFriend: (id: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var activeTab by rememberSaveable { mutableStateOf(initialTab) }

    val termConfig = remember(content.selectedTerm, content.calendarState, content.effectiveHolidaySwaps) {
        val cal = content.calendarState ?: return@remember null
        TermCalendarConfig(
            termKey = UjsAcademicCalendar.termKeyFor(content.selectedTerm),
            firstMondayIso = cal.firstMondayIso,
            totalWeeks = cal.totalWeeks,
            source = cal.source,
            holidaySwaps = content.effectiveHolidaySwaps,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "日历同步与空课分享",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val tabs = listOf(
                    AcademicEcosystemTab.CALENDAR to "日历同步",
                    AcademicEcosystemTab.SHARE to "分享课表",
                    AcademicEcosystemTab.COMPARE to "共同空课",
                )
                tabs.forEachIndexed { index, (tab, label) ->
                    SegmentedButton(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (termConfig == null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "校历信息尚未就绪，请先刷新教务数据或校准本学期开学日期。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.lg),
                    )
                }
            } else {
                when (activeTab) {
                    AcademicEcosystemTab.CALENDAR -> CalendarExportPane(
                        content = content,
                        termConfig = termConfig,
                    )

                    AcademicEcosystemTab.SHARE -> ShareCodePane(
                        content = content,
                        termConfig = termConfig,
                    )

                    AcademicEcosystemTab.COMPARE -> FreeSlotComparePane(
                        content = content,
                        termConfig = termConfig,
                        onImportFriend = onImportFriend,
                        onRenameFriend = onRenameFriend,
                        onRemoveFriend = onRemoveFriend,
                    )
                }
            }
        }
    }
}
