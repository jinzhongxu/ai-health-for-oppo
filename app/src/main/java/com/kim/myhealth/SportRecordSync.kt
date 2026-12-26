package com.kim.myhealth

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Collections
import java.util.TreeSet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运动记录增量同步：完全对齐 OPPO 健康官方 `SyncOneTimeSport.pullDataByVersion()` 的增量节奏，
 * 只是不下载/不解密 `.pbce` 详情文件，只保存每条记录的 `metaData` 概要。
 *
 *  1. 版本列表：`querySportRecordVersion {modifiedTime: 游标, queryFlag: 0}`，`hasMore=1` 时用本页最大值继续翻；
 *     本地游标 = 已成功处理版本的最大 modifiedTime（严格大于语义，与官方 getLocalMaxVersion 一致）。
 *  2. 待办池：新版本并入持久化的 pending（去重 + 降序，最新在前，与官方 deduplicateAndReverseSort 一致）。
 *  3. 顺序逐条拉取：`queryFileSportRecordData {modifiedTime, encryptKeyEnc}`，一次同步只生成一个 localPW；
 *     每条成功后间隔 50ms（限速，避免触发云端风控）。
 *  4. 成功 → 从 pending 移除并推进游标；失败 → 留在 pending 下次重试；每处理 5 条 / 结束 / 异常落盘一次
 *     （官方 SP_WRITE_BATCH_SIZE=5）。进程中途被杀最多重拉 5 条，幂等无损。
 *  5. 云端删除/隐藏（del=1 或 display=2）→ 从本地列表移除并推进游标（官方 saveDataToDB 同语义）。
 */
object SportRecordSync {
    private const val TAG = "MyHealthSport"
    private const val REQUEST_INTERVAL_MS = 50L
    private const val FLUSH_EVERY = 5
    private const val MAX_VERSION_PAGES = 200

    private val busy = AtomicBoolean(false)

    /** 同步中（Compose 状态，运动卡/列表/设置页共用）。 */
    var syncing by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
        private set

    data class Result(
        val total: Int,
        val fetched: Int,
        val removed: Int,
        val failed: Int,
        val records: Int,
    )

    suspend fun sync(
        context: Context,
        cred: OppoCloudClient.Credential,
        onProgress: (String) -> Unit = {},
    ): Result {
        if (!busy.compareAndSet(false, true)) {
            return Result(0, 0, 0, 0, SportRecords.count)
        }
        syncing = true
        progress = "运动记录：检查版本…"
        try {
            SportRecords.load(context)
            val store = SportRecords.stored
            val pending = TreeSet<Long>(Collections.reverseOrder<Long>()).apply { addAll(store.pending) }
            val records = LinkedHashMap(store.records)
            var cursor = store.cursor

            fun persist() {
                SportRecords.save(
                    context,
                    SportRecords.Stored(
                        cursor = cursor,
                        pending = pending.toList(),
                        records = LinkedHashMap(records),
                    ),
                )
            }

            // 1) 版本列表：从游标（或已有待办）起翻页拉全；每次拿到的版本并入待办池
            var since = cursor
            var rounds = 0
            while (rounds++ < MAX_VERSION_PAGES) {
                val page = OppoCloudClient.fetchSportRecordVersionPage(cred, since)
                if (page.versions.isEmpty()) break
                pending.addAll(page.versions)
                if (!page.hasMore || page.maxVersion <= since) break
                since = page.maxVersion
            }
            persist()

            val total = pending.size
            if (total == 0) {
                return Result(0, 0, 0, 0, records.size)
            }
            // 一次同步共用一个一次性口令（官方构造器里生成一次）
            val encryptKeyEnc = OppoCloudClient.newEncryptKeyEnc()
            var fetched = 0
            var removed = 0
            var failed = 0
            var processed = 0
            var sinceFlush = 0

            for (version in pending.toList()) {
                val item = runCatching {
                    OppoCloudClient.fetchSportRecordMeta(cred, version, encryptKeyEnc)
                }.onFailure {
                    Log.w(TAG, "meta version=$version failed: ${it.javaClass.simpleName}: ${it.message}")
                }.getOrNull()
                if (item == null) {
                    failed++
                } else {
                    val deleted = item.optInt("del", 0) == 1 || item.optInt("display", 0) == 2
                    val rec = if (deleted) null else parseRecord(version, item)
                    if (deleted) {
                        records.remove(version)
                        removed++
                    } else if (rec != null) {
                        records[version] = rec
                        fetched++
                    } else {
                        // 返回成功但既非删除又无有效概要：留待办下次再试
                        failed++
                    }
                    if (deleted || rec != null) {
                        pending.remove(version)
                        val ver = item.optLong("modifiedTime", 0L).takeIf { it > 0L } ?: version
                        cursor = maxOf(cursor, ver)
                    }
                }
                processed++
                sinceFlush++
                val msg = "运动记录 $processed/$total · 成功 $fetched" +
                    (if (removed > 0) " · 删除 $removed" else "") +
                    (if (failed > 0) " · 待重试 $failed" else "")
                progress = msg
                onProgress(msg)
                if (sinceFlush >= FLUSH_EVERY || processed == total) {
                    persist()
                    sinceFlush = 0
                }
                if (processed < total) delay(REQUEST_INTERVAL_MS)
            }
            persist()
            return Result(total, fetched, removed, failed, records.size)
        } finally {
            busy.set(false)
            syncing = false
            progress = ""
        }
    }

    /** 把 queryFileSportRecordData 的单条结果解析为列表概要（metaData 缺失/字段不全时按缺省隐藏，不补 0）。 */
    private fun parseRecord(version: Long, o: JSONObject): SportRecords.SportRecord? {
        val md = runCatching { JSONObject(o.optString("metaData", "")) }.getOrNull() ?: JSONObject()
        fun d(key: String): Double? = md.opt(key)?.toString()?.toDoubleOrNull()
        val start = o.optLong("startTimestamp", 0L).takeIf { it > 0L } ?: d("startTimestamp")?.toLong() ?: 0L
        val end = o.optLong("endTimestamp", 0L).takeIf { it > 0L } ?: d("endTimestamp")?.toLong() ?: 0L
        if (start <= 0L && end <= 0L && md.length() == 0) return null
        // 官方口径：totalTime 毫秒；totalCalories 为卡（÷1000 → kcal）；totalDistance 为米
        val durationMs = d("totalTime")?.takeIf { it > 0.0 } ?: (end - start).coerceAtLeast(0L).toDouble()
        return SportRecords.SportRecord(
            version = version,
            sportName = md.optString("sportName", "").trim().ifBlank { "运动" },
            sportMode = o.optInt("sportMode", 0),
            startTs = start,
            endTs = end,
            durationMs = durationMs.toLong(),
            distanceM = d("totalDistance")?.takeIf { it > 0.0 },
            caloriesKcal = d("totalCalories")?.takeIf { it > 0.0 }?.div(1000.0),
            avgHr = d("avgHeartRate")?.takeIf { it > 0.0 },
            maxHr = d("maxHeartRate")?.takeIf { it > 0.0 },
            avgPaceSec = d("avgPace")?.takeIf { it > 0.0 },
            bestPaceSec = d("bestPace")?.takeIf { it > 0.0 },
            avgStepRate = d("avgStepRate")?.takeIf { it > 0.0 },
            steps = d("totalSteps")?.takeIf { it > 0.0 },
            climbM = d("totalClimb")?.takeIf { it > 0.0 },
            deviceType = o.optString("deviceType", ""),
        )
    }
}
