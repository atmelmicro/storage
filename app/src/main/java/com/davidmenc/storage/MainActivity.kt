package com.davidmenc.storage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.davidmenc.storage.api.InventoryBackendClient
import com.davidmenc.storage.ui.BackendSettingsDialog
import com.davidmenc.storage.ui.DataMatrixScannerScreen
import com.davidmenc.storage.ui.ScannerScreen
import com.davidmenc.storage.ui.theme.StorageTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            StorageTheme {
                StorageApp()
            }
        }
    }
}

private enum class ScannerTab(
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int,
) {
    C_CODE(R.string.tab_c_code, R.drawable.ic_label_scan),
    DATA_MATRIX(R.string.tab_data_matrix, R.drawable.ic_data_matrix),
}

@Composable
private fun StorageApp() {
    val context = LocalContext.current
    var activeTab by rememberSaveable { mutableStateOf(ScannerTab.C_CODE) }
    var recentCCodes by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var recentParts by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var backendUrl by remember { mutableStateOf(InventoryBackendClient.getBaseUrl(context)) }
    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                ScannerTab.entries.forEach { tab ->
                    val label = stringResource(tab.labelRes)
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = {
                            Icon(
                                painter = painterResource(tab.iconRes),
                                contentDescription = label,
                            )
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        val screenModifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding())
        when (activeTab) {
            ScannerTab.C_CODE -> ScannerScreen(
                backendUrl = backendUrl,
                onOpenSettings = { showSettingsDialog = true },
                recentCodes = recentCCodes,
                onCodeScanned = { code ->
                    recentCCodes = (listOf(code) + recentCCodes.filterNot { it == code }).take(10)
                },
                modifier = screenModifier,
            )

            ScannerTab.DATA_MATRIX -> DataMatrixScannerScreen(
                backendUrl = backendUrl,
                onOpenSettings = { showSettingsDialog = true },
                recentParts = recentParts,
                onPartScanned = { part ->
                    recentParts = (listOf(part) + recentParts.filterNot { it == part }).take(10)
                },
                modifier = screenModifier,
            )
        }
    }

    if (showSettingsDialog) {
        BackendSettingsDialog(
            currentUrl = backendUrl,
            onDismiss = { showSettingsDialog = false },
            onSaveUrl = { raw ->
                backendUrl = InventoryBackendClient.setBaseUrl(context, raw)
                showSettingsDialog = false
            },
        )
    }
}
