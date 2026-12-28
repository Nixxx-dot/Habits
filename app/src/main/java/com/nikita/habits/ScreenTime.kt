package com.nikita.habits

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId

data class AppUsage(val pkg: String, val name: String, val minutes: Long)

object ScreenTime {
    fun hasAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (android.os.Build.VERSION.SDK_INT < 29)
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Минуты экранного времени за последние n дней, от старого к сегодняшнему. Система хранит дневную статистику около недели. */
    fun lastDays(ctx: Context, n: Int = 7): List<Pair<LocalDate, Long>> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        return (n - 1 downTo 0).map { k ->
            val d = today.minusDays(k.toLong())
            val start = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = if (k == 0) System.currentTimeMillis()
            else d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val list = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end).orEmpty()
                .filter { it.packageName != ctx.packageName }
            val byBucket = list.groupBy { it.firstTimeStamp }
            val key = byBucket.keys.minByOrNull { kotlin.math.abs(it - start) }
            val total = if (key == null) 0L else byBucket.getValue(key).sumOf { it.totalTimeInForeground } / 60_000
            d to total
        }
    }

    /** Использование приложений за сегодня, по убыванию. */
    fun today(ctx: Context): List<AppUsage> {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val pm = ctx.packageManager
        return usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, System.currentTimeMillis()).orEmpty()
            .filter { it.totalTimeInForeground > 60_000 && it.packageName != ctx.packageName }
            .groupBy { it.packageName }
            .map { (pkg, list) ->
                val name = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (e: Exception) { pkg }
                AppUsage(pkg, name, list.sumOf { it.totalTimeInForeground } / 60_000)
            }
            .sortedByDescending { it.minutes }
    }
}
