package com.dmer.neoreaderrecords

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** 人工只读检查；不更改权限、自动设置、调度或任何来源的刷新流程。 */
internal object BackgroundExecutionDiagnostics {
    fun show(activity: Activity) {
        val restricted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted
            } else false
        }.getOrNull()
        val exempt = runCatching {
            (activity.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .isIgnoringBatteryOptimizations(activity.packageName)
        }.getOrNull()
        val exact = runCatching {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                (activity.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        }.getOrNull()
        val message = buildString {
            if (Poke6Refresh.active()) {
                appendLine("Poke6 兼容测试已启用。电池优化已豁免时，即使后台受限也会尝试申请定时，系统仍可能延迟或拦截。")
            }
            appendLine(when (restricted) {
                true -> "后台运行：受限，系统可能拒绝定时或后台任务。"
                false -> "后台运行：未检测到 Android 后台限制。"
                null -> "后台运行：无法读取系统状态。"
            })
            appendLine(when (exempt) {
                true -> "电池优化：已豁免。"
                false -> "电池优化：未豁免，休眠时任务可能延后。"
                null -> "电池优化：无法读取系统状态。"
            })
            appendLine(when (exact) {
                true -> "精确定时能力：系统允许。"
                false -> "精确定时能力：系统未允许。"
                null -> "精确定时能力：无法读取系统状态。"
            })
            appendLine()
            appendLine("如显示受限，请打开应用设置 → 应用的电池用量 → 无限制，然后返回重新检查。文石还需在桌面应用管理中解除冻结，并允许自启动。")
            appendLine()
            appendLine("若系统设置已选无限制，这里仍显示受限，可能存在残留后台限制，请保留诊断结果反馈。")
            appendLine()
            append("本检查不代表定时已注册或一定执行。每日模式只在系统允许时安排，条件不足会提示未安排；请返回查看下次定时。深度休眠、系统冻结或后台限制仍可能阻止执行，联网和读取也需要时间。")
        }
        AutoRefreshLog.i(activity, "Background check restricted=$restricted batteryExempt=$exempt exactAllowed=$exact")
        AlertDialog.Builder(activity)
            .setTitle("后台与定时检查")
            .setMessage(message)
            .setPositiveButton("打开应用设置") { _, _ ->
                runCatching {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}")))
                }.onFailure {
                    AlertDialog.Builder(activity).setMessage("无法打开系统设置，请从桌面长按应用进入管理。").setPositiveButton("知道了", null).show()
                }
            }
            .setNeutralButton("重新检查") { _, _ -> show(activity) }
            .setNegativeButton("关闭", null)
            .show()
    }
}
