package com.ujsbox.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
internal fun DeveloperPanel.Content() {
    Text("运行诊断", style = MaterialTheme.typography.titleMedium)
    PanelVisibilitySwitch(developerModeEnabled, onToggleDeveloperMode)
    CampusSessionDiagnosticsCard(campusAuthViewModel)
    CheckSessionButton(campusAuthViewModel)
    Text("脱敏运行日志", style = MaterialTheme.typography.titleSmall)
    DiagnosticLogs(diagnosticLogStore)
}
