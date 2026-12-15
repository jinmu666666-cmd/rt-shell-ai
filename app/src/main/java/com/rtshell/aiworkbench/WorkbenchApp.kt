package com.rtshell.aiworkbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.ui.AiTaskHubScreen
import com.rtshell.aiworkbench.ui.ApiConfigScreen
import com.rtshell.aiworkbench.ui.PermissionCategory
import com.rtshell.aiworkbench.ui.PermissionId
import com.rtshell.aiworkbench.ui.PermissionItemStatus
import com.rtshell.aiworkbench.ui.TerminalAndScriptsScreen
import com.rtshell.aiworkbench.ui.WorkbenchViewModel
import com.rtshell.aiworkbench.ui.theme.RtShellAiTheme
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

private data class NavTab(
    val label: String,
    val icon: ImageVector
)

private val WORKBENCH_TABS = listOf(
    NavTab("AI 任务", Icons.Default.AutoAwesome),
    NavTab("终端 & SH", Icons.Default.Terminal),
    NavTab("API & 权限", Icons.Default.Settings)
)

@Composable
fun WorkbenchApp(
    viewModel: WorkbenchViewModel,
    onRequestOverlayPermission: () -> Unit,
    onRequestPermission: (PermissionId) -> Unit,
    onRequestAllMissingEssential: () -> Unit
) {
    RtShellAiTheme {
        val selectedTab by viewModel.selectedTab.collectAsState()
        val toastMessage by viewModel.toastMessage.collectAsState()
        val permissionItems by viewModel.permissionItems.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }

        var wizardDismissed by rememberSaveable { mutableStateOf(false) }
        val essentialItems = remember(permissionItems) {
            permissionItems.filter { it.category == PermissionCategory.ESSENTIAL }
        }
        val missingEssential = remember(essentialItems) {
            essentialItems.any { !it.granted }
        }

        LaunchedEffect(toastMessage) {
            val msg = toastMessage
            if (!msg.isNullOrBlank()) {
                snackbarHostState.showSnackbar(msg)
                viewModel.clearToast()
            }
        }

        Scaffold(
            containerColor = WorkbenchColors.Background,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = WorkbenchColors.SurfaceHighlight,
                        contentColor = WorkbenchColors.TextPrimary,
                        actionColor = WorkbenchColors.Emerald,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, WorkbenchColors.Border, RoundedCornerShape(10.dp))
                    )
                }
            },
            bottomBar = {
                NavigationBar(
                    containerColor = WorkbenchColors.Surface,
                    contentColor = WorkbenchColors.TextPrimary
                ) {
                    WORKBENCH_TABS.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { viewModel.selectTab(index) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = WorkbenchColors.Emerald,
                                selectedTextColor = WorkbenchColors.Emerald,
                                indicatorColor = WorkbenchColors.EmeraldDim.copy(alpha = 0.45f),
                                unselectedIconColor = WorkbenchColors.TextSecondary,
                                unselectedTextColor = WorkbenchColors.TextSecondary
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> AiTaskHubScreen(
                        viewModel = viewModel,
                        onRequestOverlayPermission = onRequestOverlayPermission
                    )
                    1 -> TerminalAndScriptsScreen(
                        viewModel = viewModel,
                        onRequestOverlayPermission = onRequestOverlayPermission
                    )
                    2 -> ApiConfigScreen(
                        viewModel = viewModel,
                        onRequestPermission = onRequestPermission
                    )
                }
            }
        }

        if (missingEssential && !wizardDismissed) {
            EssentialPermissionsWizardDialog(
                items = essentialItems,
                onGrantItem = onRequestPermission,
                onRequestAll = onRequestAllMissingEssential,
                onDismiss = { wizardDismissed = true }
            )
        }
    }
}

@Composable
private fun EssentialPermissionsWizardDialog(
    items: List<PermissionItemStatus>,
    onGrantItem: (PermissionId) -> Unit,
    onRequestAll: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WorkbenchColors.Surface,
        title = {
            Column {
                Text("必要权限授权向导", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "为确保 AI游戏脚本 的 Root 终端、悬浮胶囊、脚本与本地代理稳定运行，请授予以下 5 项必要权限。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WorkbenchColors.TextSecondary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(WorkbenchColors.Background)
                            .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(item.desc, style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.TextMuted)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        if (item.granted) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(WorkbenchColors.EmeraldDim.copy(alpha = 0.6f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("已授予", style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.Emerald)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onGrantItem(item.id) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("授予", style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.Amber)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onRequestAll,
                colors = ButtonDefaults.buttonColors(
                    containerColor = WorkbenchColors.Emerald,
                    contentColor = WorkbenchColors.Background
                )
            ) {
                Text("一键依次申请")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("稍后处理")
            }
        }
    )
}
