package com.rtshell.aiworkbench

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.rtshell.aiworkbench.ui.FloatingConsoleService
import com.rtshell.aiworkbench.ui.PermissionCategory
import com.rtshell.aiworkbench.ui.PermissionId
import com.rtshell.aiworkbench.ui.PermissionManager
import com.rtshell.aiworkbench.ui.WorkbenchViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: WorkbenchViewModel by viewModels()
    private var launchConsoleAfterOverlayGrant = false

    private val runtimePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshPermissions()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshPermissions()
        val shouldOpenConsole = launchConsoleAfterOverlayGrant
        launchConsoleAfterOverlayGrant = false
        if (FloatingConsoleService.hasOverlayPermission(this)) {
            if (shouldOpenConsole) {
                FloatingConsoleService.start(this)
            }
            viewModel.showToast("悬浮窗权限已授权")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.refreshPermissions()

        setContent {
            WorkbenchApp(
                viewModel = viewModel,
                onRequestOverlayPermission = { requestOverlayPermission(openConsoleOnGrant = true) },
                onRequestPermission = { id -> requestPermission(id) },
                onRequestAllMissingEssential = { requestNextMissingEssential() }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    private fun requestNextMissingEssential() {
        val missing = viewModel.permissionItems.value
            .firstOrNull { it.category == PermissionCategory.ESSENTIAL && !it.granted }
        if (missing != null) {
            requestPermission(missing.id)
        } else {
            viewModel.showToast("所有必要权限已授予")
        }
    }

    private fun requestPermission(id: PermissionId) {
        when (id) {
            PermissionId.ROOT_SU -> viewModel.requestRootPermission(silentIfDenied = false)
            PermissionId.OVERLAY -> requestOverlayPermission(openConsoleOnGrant = false)
            else -> {
                val settingsIntent = PermissionManager.buildSettingsIntent(this, id)
                if (settingsIntent != null) {
                    runCatching { settingsLauncher.launch(settingsIntent) }
                        .onFailure {
                            viewModel.showToast("无法打开系统设置页，请手动前往设置授权")
                        }
                    return
                }
                val perms = PermissionManager.runtimePermissionsFor(id)
                if (perms.isNotEmpty()) {
                    runtimePermissionsLauncher.launch(perms)
                }
            }
        }
    }

    private fun requestOverlayPermission(openConsoleOnGrant: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            launchConsoleAfterOverlayGrant = openConsoleOnGrant
            val pkgIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { overlayPermissionLauncher.launch(pkgIntent) }
                .onFailure {
                    runCatching {
                        overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    }.onFailure {
                        runCatching {
                            val appDetails = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName")
                            )
                            overlayPermissionLauncher.launch(appDetails)
                        }.onFailure {
                            viewModel.showToast("无法打开悬浮窗设置页，请手动前往系统设置授权")
                        }
                    }
                }
        } else if (openConsoleOnGrant) {
            FloatingConsoleService.start(this)
        }
    }
}
