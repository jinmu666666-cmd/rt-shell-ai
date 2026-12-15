package com.rtshell.aiworkbench.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class PermissionCategory {
    ESSENTIAL,
    OPTIONAL
}

enum class PermissionId(
    val title: String,
    val desc: String,
    val category: PermissionCategory
) {
    ROOT_SU(
        "Root 超级用户",
        "通过 su 执行终端、脚本、chmod 777 与读屏操控",
        PermissionCategory.ESSENTIAL
    ),
    OVERLAY(
        "悬浮窗权限",
        "用于悬浮控制台与屏幕操控暂停/继续胶囊",
        PermissionCategory.ESSENTIAL
    ),
    STORAGE(
        "所有文件访问",
        "读写工作区、外部脚本、日志与本地 GGUF 模型",
        PermissionCategory.ESSENTIAL
    ),
    NOTIFICATIONS(
        "通知权限",
        "后台脚本服务与屏幕操控状态常驻通知",
        PermissionCategory.ESSENTIAL
    ),
    BATTERY_OPT(
        "忽略电池优化",
        "防止后台代理 127.0.0.1 与长时脚本被系统休眠",
        PermissionCategory.ESSENTIAL
    ),
    USAGE_STATS(
        "使用情况访问",
        "辅助诊断应用前后台切换与资源占用",
        PermissionCategory.OPTIONAL
    ),
    WRITE_SETTINGS(
        "修改系统设置",
        "自动化调节屏幕亮度、休眠超时等系统参数",
        PermissionCategory.OPTIONAL
    ),
    INSTALL_PACKAGES(
        "安装未知应用",
        "辅助安装测试构建 APK 包",
        PermissionCategory.OPTIONAL
    ),
    MEDIA(
        "媒体文件读取",
        "读取相册截图、录屏与音频调试素材",
        PermissionCategory.OPTIONAL
    ),
    CAMERA(
        "相机权限",
        "扩展视觉调试与硬件测试脚本",
        PermissionCategory.OPTIONAL
    ),
    MIC(
        "麦克风权限",
        "扩展音频采集与语音指令调试",
        PermissionCategory.OPTIONAL
    ),
    LOCATION(
        "位置权限",
        "扩展定位与 Wi-Fi 扫描调试能力",
        PermissionCategory.OPTIONAL
    ),
    BLUETOOTH(
        "蓝牙权限",
        "扩展蓝牙外设与周边连接调试",
        PermissionCategory.OPTIONAL
    )
}

data class PermissionItemStatus(
    val id: PermissionId,
    val title: String,
    val desc: String,
    val category: PermissionCategory,
    val granted: Boolean
)

object PermissionManager {

    fun checkAll(context: Context, rootGranted: Boolean?): List<PermissionItemStatus> {
        return PermissionId.entries.map { id ->
            PermissionItemStatus(
                id = id,
                title = id.title,
                desc = id.desc,
                category = id.category,
                granted = isGranted(context, id, rootGranted)
            )
        }
    }

    fun isGranted(context: Context, id: PermissionId, rootGranted: Boolean?): Boolean {
        return when (id) {
            PermissionId.ROOT_SU -> rootGranted == true
            PermissionId.OVERLAY -> {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
            }
            PermissionId.STORAGE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Environment.isExternalStorageManager()
                } else {
                    hasRuntime(context, Manifest.permission.READ_EXTERNAL_STORAGE) &&
                        hasRuntime(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
            PermissionId.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasRuntime(context, Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    true
                }
            }
            PermissionId.BATTERY_OPT -> {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
            PermissionId.USAGE_STATS -> hasUsageStats(context)
            PermissionId.WRITE_SETTINGS -> Settings.System.canWrite(context)
            PermissionId.INSTALL_PACKAGES -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.packageManager.canRequestPackageInstalls()
                } else {
                    true
                }
            }
            PermissionId.MEDIA -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasRuntime(context, Manifest.permission.READ_MEDIA_IMAGES)
                } else {
                    hasRuntime(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }
            PermissionId.CAMERA -> hasRuntime(context, Manifest.permission.CAMERA)
            PermissionId.MIC -> hasRuntime(context, Manifest.permission.RECORD_AUDIO)
            PermissionId.LOCATION -> hasRuntime(context, Manifest.permission.ACCESS_FINE_LOCATION)
            PermissionId.BLUETOOTH -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    hasRuntime(context, Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    true
                }
            }
        }
    }

    fun runtimePermissionsFor(id: PermissionId): Array<String> {
        return when (id) {
            PermissionId.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                } else emptyArray()
            }
            PermissionId.STORAGE -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                } else emptyArray()
            }
            PermissionId.MEDIA -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    arrayOf(
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO,
                        Manifest.permission.READ_MEDIA_AUDIO
                    )
                } else {
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }
            PermissionId.CAMERA -> arrayOf(Manifest.permission.CAMERA)
            PermissionId.MIC -> arrayOf(Manifest.permission.RECORD_AUDIO)
            PermissionId.LOCATION -> arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            PermissionId.BLUETOOTH -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN
                    )
                } else emptyArray()
            }
            else -> emptyArray()
        }
    }

    @SuppressLint("BatteryLife")
    fun buildSettingsIntent(context: Context, id: PermissionId): Intent? {
        val pkgUri = Uri.parse("package:${context.packageName}")
        return when (id) {
            PermissionId.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
            PermissionId.STORAGE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
                } else null
            }
            PermissionId.BATTERY_OPT -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
            PermissionId.USAGE_STATS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            PermissionId.WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri)
            PermissionId.INSTALL_PACKAGES -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
                } else null
            }
            else -> null
        }
    }

    private fun hasRuntime(context: Context, perm: String): Boolean {
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun hasUsageStats(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
