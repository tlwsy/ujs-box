package com.ujsbox.app.ui.quzhi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.ble.BleAdvertisement
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState
import kotlinx.coroutines.delay

private val MacIdentifierRegex = Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")

@Composable
internal fun QuzhiIdlePane(
    state: WaterSessionUiState.Idle,
    accountState: QuzhiAccountState,
    bleScanResults: List<BleAdvertisement>,
    showManualTools: Boolean,
    onToggleManualTools: () -> Unit,
    macInput: String,
    onMacInputChange: (String) -> Unit,
    permissionDeniedNote: String?,
    onOpenLogin: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onRequestBleScan: () -> Unit,
    onEvent: (WaterSessionUiEvent) -> Unit,
) {
    // Suppress duplicate taps before the shared controller publishes Starting.
    var startingDevice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(startingDevice) {
        if (startingDevice != null) {
            delay(QUZHI_WATER_TAP_GUARD_MS)
            startingDevice = null
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "quzhi-account-card") {
            QuzhiAccountCard(
                accountState = accountState,
                onOpenLogin = onOpenLogin,
                onRefreshAccount = { onEvent(WaterSessionUiEvent.RefreshAccount) },
                onSignOut = { onEvent(WaterSessionUiEvent.SignOut) },
            )
        }

        if (state.devices.isNotEmpty()) {
            items(state.devices, key = { it.deviceId }) { device ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = device.deviceId,
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onEvent(WaterSessionUiEvent.RemoveSavedDevice(device.deviceId)) },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = UjsTouchTarget.minimum,
                                    minHeight = UjsTouchTarget.minimum,
                                ),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.cd_delete_device),
                                )
                            }
                        }
                        Button(
                            enabled = startingDevice == null,
                            onClick = {
                                if (startingDevice == null) {
                                    startingDevice = device.deviceId
                                    onEvent(WaterSessionUiEvent.Start(device.deviceId))
                                }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = UjsTouchTarget.waterPrimary),
                        ) {
                            Text(if (startingDevice == device.deviceId) "正在启动…" else "开启出水")
                        }
                    }
                }
            }
        }

        item(key = "quzhi-scanner-card") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    if (state.devices.isEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text(
                                text = "扫码开启饮水",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "对准饮水机机身二维码，绑定后即可一键出水。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = onOpenQrScanner,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = UjsTouchTarget.waterPrimary),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_qr_code_scanner),
                                    contentDescription = stringResource(R.string.cd_scan_qr),
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                                Text("扫码绑定饮水机")
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = onOpenQrScanner,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_qr_code_scanner),
                                    contentDescription = stringResource(R.string.cd_scan_qr),
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                                Text("扫码绑定饮水机")
                            }
                        }
                    }

                    TextButton(
                        onClick = onToggleManualTools,
                        modifier = Modifier
                            .align(Alignment.End)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (showManualTools) "收起其他绑定方式" else "手动输入 MAC 或蓝牙检索")
                    }

                    if (showManualTools) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = macInput,
                                onValueChange = onMacInputChange,
                                label = { Text("设备 MAC") },
                                placeholder = { Text("如 C0:12:34:56:78:9A") },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { onEvent(WaterSessionUiEvent.LookupDeviceByMac(macInput.trim())) },
                                enabled = macInput.isNotBlank(),
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("绑定")
                            }
                        }

                        OutlinedButton(
                            onClick = onRequestBleScan,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_bluetooth),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                                Text("扫描附近蓝牙水控（弱网兜底）")
                            }
                        }

                        permissionDeniedNote?.let { note ->
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (bleScanResults.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                text = "已发现附近设备（KLCXKJ-Water）",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            bleScanResults.forEach { adv ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = UjsRadius.cardShape,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(UjsSpacing.md),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                        ) {
                                            Text(
                                                text = adv.name ?: "KLCXKJ-Water",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                text = "${adv.identifier} · ${adv.rssi} dBm",
                                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (MacIdentifierRegex.matches(adv.identifier)) {
                                            TextButton(
                                                onClick = { onMacInputChange(adv.identifier) },
                                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                            ) {
                                                Text("填入 MAC")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
