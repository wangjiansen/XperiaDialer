package com.wangj.xperiadialer.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log

/**
 * 未接来电的响铃时长。
 *
 * 系统 CallLog **不记录**响铃时长：`CallLog.Calls.DURATION` 只存接通后的通话时长，
 * 未接来电恒为 0（所有列都查过，没有其它相关字段）。所以只能自己在来电时计时：
 * Telecom 回调 RINGING 时记开始时刻、结束时算差值，写进这张表。
 *
 * 关联键：`CallLog` 的 DATE 是这通电话的开始时刻（毫秒），与我们记的 RINGING 起始
 * 时刻理论上只差几十毫秒，但不同 ROM / 时区下可能有误差，查询时用 ±5 秒窗口匹配。
 */
object RingDurationStore {

    private const val TAG = "RingDurationStore"
    private const val DB_NAME = "ring_durations.db"
    private const val DB_VERSION = 1

    /** 匹配窗口：号码相同 + date 落在 [targetMs-WINDOW, targetMs+WINDOW] 内 */
    private const val MATCH_WINDOW_MS = 5_000L

    private class Helper(context: Context) : SQLiteOpenHelper(
        context.applicationContext, DB_NAME, null, DB_VERSION
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE ring (
                    number TEXT NOT NULL,
                    date_millis INTEGER NOT NULL,
                    ring_sec INTEGER NOT NULL,
                    PRIMARY KEY (number, date_millis)
                )
                """.trimIndent()
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // 首版无需迁移
        }
    }

    @Volatile
    private var helper: Helper? = null

    private fun db(context: Context): SQLiteDatabase? =
        runCatching { (helper ?: Helper(context).also { helper = it }).writableDatabase }
            .getOrNull()

    /** 记一条响铃时长。[number] 是归一化后的号码，[dateMillis] 是 RINGING 开始时刻 */
    fun record(context: Context, number: String, dateMillis: Long, ringSec: Long) {
        if (number.isBlank() || dateMillis <= 0 || ringSec < 0) return
        runCatching {
            db(context)?.insertWithOnConflict(
                "ring",
                null,
                ContentValues().apply {
                    put("number", number)
                    put("date_millis", dateMillis)
                    put("ring_sec", ringSec)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }.onFailure { Log.w(TAG, "record failed", it) }
    }

    /** 按号码 + CallLog 的 date 查响铃秒数；没有记录返回 null */
    fun find(context: Context, number: String, dateMillis: Long): Long? {
        if (number.isBlank() || dateMillis <= 0) return null
        return runCatching {
            db(context)?.rawQuery(
                "SELECT ring_sec FROM ring WHERE number = ? AND date_millis BETWEEN ? AND ? LIMIT 1",
                arrayOf(number, (dateMillis - MATCH_WINDOW_MS).toString(), (dateMillis + MATCH_WINDOW_MS).toString())
            )?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else null
            }
        }.getOrNull()
    }
}
