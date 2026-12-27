package com.ujsbox.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.ujsbox.schoolauth.CampusAuthViewModel

@Composable
internal fun DeveloperPanel.Content() {
    val campusAuthViewModel = models.viewModel<CampusAuthViewModel>()
    Text("运行诊断", style = MaterialTheme.typography.titleMedium)
    PanelVisibilitySwitch(developerModeEnabled, onToggleDeveloperMode)
    CampusSessionDiagnosticsCard(campusAuthViewModel)
    CheckSessionButton(campusAuthViewModel)
    CrashReportsCard(crashReporter)
    Text("脱敏运行日志", style = MaterialTheme.typography.titleSmall)
    DiagnosticLogs(models.diagnosticLogStore)
}
