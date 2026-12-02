package com.mailhub.app.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object TimeFmt {

    private val hhmm = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val monthDay = SimpleDateFormat("M月d日", Locale.CHINA)
    private val full = SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA)
    private val compact = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    fun listTime(ts: Long): String {
        if (ts <= 0) return ""
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = ts }
        return when {
            sameDay(now, then) -> hhmm.format(Date(ts))
            now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> monthDay.format(Date(ts))
            else -> SimpleDateFormat("yyyy/MM/dd", Locale.CHINA).format(Date(ts))
        }
    }

    fun fullTime(ts: Long): String = if (ts <= 0) "" else full.format(Date(ts))

    fun compactTime(ts: Long): String = if (ts <= 0) "" else compact.format(Date(ts))

    /** Day bucket used for sticky date dividers in list views. */
    fun dayBucket(ts: Long, now: Long = System.currentTimeMillis()): String {
        if (ts <= 0) return "更早"
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val that = Calendar.getInstance().apply { timeInMillis = ts }
        val diffDays = daysBetween(that, today)
        return when {
            diffDays == 0L -> "今天"
            diffDays == 1L -> "昨天"
            diffDays in 2..6 -> "本周"
            today.get(Calendar.YEAR) == that.get(Calendar.YEAR) -> "今年"
            else -> "更早"
        }
    }

    fun relative(ts: Long): String {
        if (ts <= 0) return "从未"
        val minutes = (System.currentTimeMillis() - ts) / 60000
        return when {
            minutes < 1 -> "刚刚"
            minutes < 60 -> "$minutes 分钟前"
            minutes < 60 * 24 -> "${minutes / 60} 小时前"
            minutes < 60 * 24 * 7 -> "${minutes / (60 * 24)} 天前"
            else -> compact.format(Date(ts))
        }
    }

    fun fileSize(bytes: Long): String {
        if (bytes <= 0) return "未知大小"
        val kb = bytes / 1024.0
        return when {
            kb < 1 -> "$bytes B"
            kb < 1024 -> String.format(Locale.CHINA, "%.0f KB", kb)
            kb < 1024 * 1024 -> String.format(Locale.CHINA, "%.1f MB", kb / 1024)
            else -> String.format(Locale.CHINA, "%.2f GB", kb / 1024 / 1024)
        }
    }

    private fun sameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private fun daysBetween(from: Calendar, to: Calendar): Long {
        val a = from.clone() as Calendar
        val b = to.clone() as Calendar
        a.set(Calendar.HOUR_OF_DAY, 0); a.set(Calendar.MINUTE, 0)
        a.set(Calendar.SECOND, 0); a.set(Calendar.MILLISECOND, 0)
        b.set(Calendar.HOUR_OF_DAY, 0); b.set(Calendar.MINUTE, 0)
        b.set(Calendar.SECOND, 0); b.set(Calendar.MILLISECOND, 0)
        return ((b.timeInMillis - a.timeInMillis) / (24 * 60 * 60 * 1000)).toLong()
    }
}
