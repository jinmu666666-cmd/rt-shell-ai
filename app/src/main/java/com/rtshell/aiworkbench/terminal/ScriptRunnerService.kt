package com.rtshell.aiworkbench.terminal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class ScriptRunnerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var executor: ShellExecutor? = null
    private var watchJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SCRIPT -> {
                executor?.stopCurrent()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RUN_SCRIPT -> {
                val scriptPath = intent.getStringExtra(EXTRA_SCRIPT_PATH).orEmpty()
                val scriptTitle = intent.getStringExtra(EXTRA_SCRIPT_TITLE).orEmpty().ifBlank {
                    File(scriptPath).name.ifBlank { "Script" }
                }
                val workDirPath = intent.getStringExtra(EXTRA_WORK_DIR).orEmpty().ifBlank {
                    filesDir.absolutePath
                }
                val shellModeName = intent.getStringExtra(EXTRA_SHELL_MODE)
                val shellMode = shellModeName?.let {
                    runCatching { ShellMode.valueOf(it) }.getOrNull()
                } ?: ShellMode.ROOT_SU

                @Suppress("UNCHECKED_CAST")
                val params = (intent.getSerializableExtra(EXTRA_PARAMS) as? HashMap<String, String>) ?: emptyMap()
                @Suppress("UNCHECKED_CAST")
                val envOverrides = (intent.getSerializableExtra(EXTRA_ENV) as? HashMap<String, String>) ?: emptyMap()

                val notif = buildNotification("正在运行: $scriptTitle", ongoing = true)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    } else {
                        startForeground(NOTIFICATION_ID, notif)
                    }
                }

                val workDir = File(workDirPath)
                val runner = executor ?: ShellExecutor(workDir).also { executor = it }
                runner.setShellMode(shellMode)
                runner.runScript(File(scriptPath), params, envOverrides)

                watchJob?.cancel()
                watchJob = serviceScope.launch {
                    runner.isRunning.first { running -> !running }
                    val code = runner.lastExitCode.value ?: 0
                    val manager = getSystemService(NotificationManager::class.java)
                    manager?.notify(
                        COMPLETION_NOTIFICATION_ID,
                        buildNotification("$scriptTitle 已结束 (退出码: $code)", ongoing = false)
                    )
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watchJob?.cancel()
        executor?.stopCurrent()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "脚本后台执行",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于后台运行 Shell 脚本的通知通道"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, ongoing: Boolean): Notification {
        val stopIntent = Intent(this, ScriptRunnerService::class.java).apply {
            action = ACTION_STOP_SCRIPT
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder.setContentTitle("AI游戏脚本")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(ongoing)

        if (ongoing) {
            val action = Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                "停止",
                stopPendingIntent
            ).build()
            builder.addAction(action)
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL_ID = "rt_shell_runner_channel"
        const val NOTIFICATION_ID = 1001
        const val COMPLETION_NOTIFICATION_ID = 1002

        const val ACTION_RUN_SCRIPT = "com.rtshell.aiworkbench.action.RUN_SCRIPT"
        const val ACTION_STOP_SCRIPT = "com.rtshell.aiworkbench.action.STOP_SCRIPT"

        const val EXTRA_SCRIPT_PATH = "extra_script_path"
        const val EXTRA_SCRIPT_TITLE = "extra_script_title"
        const val EXTRA_WORK_DIR = "extra_work_dir"
        const val EXTRA_SHELL_MODE = "extra_shell_mode"
        const val EXTRA_PARAMS = "extra_params"
        const val EXTRA_ENV = "extra_env"

        fun startScript(
            context: Context,
            scriptFile: File,
            title: String,
            workDir: File,
            paramValues: Map<String, String> = emptyMap(),
            envOverrides: Map<String, String> = emptyMap(),
            shellMode: ShellMode = ShellMode.ROOT_SU
        ) {
            val intent = Intent(context, ScriptRunnerService::class.java).apply {
                action = ACTION_RUN_SCRIPT
                putExtra(EXTRA_SCRIPT_PATH, scriptFile.absolutePath)
                putExtra(EXTRA_SCRIPT_TITLE, title)
                putExtra(EXTRA_WORK_DIR, workDir.absolutePath)
                putExtra(EXTRA_SHELL_MODE, shellMode.name)
                putExtra(EXTRA_PARAMS, HashMap(paramValues))
                putExtra(EXTRA_ENV, HashMap(envOverrides))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScriptRunnerService::class.java).apply {
                action = ACTION_STOP_SCRIPT
            }
            context.startService(intent)
        }
    }
}
