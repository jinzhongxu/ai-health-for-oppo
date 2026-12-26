package com.kim.myhealth

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 运动记录本地库：只保存 OPPO 健康云端下发的 `metaData` 概要（项目/时长/距离/消耗/心率/配速…），
 * 不含 GPS 轨迹与逐点心率（那些在加密的 `.pbce` 详情文件里，按需才下载）。
 *
 * 增量结构与官方 `SyncOneTimeSport` 对齐：
 *  - `cursor`：已成功处理版本的最大 modifiedTime（下次版本查询的 modifiedTime 下界，严格大于）；
 *  - `pending`：已发现但尚未拉取成功的版本号，下次同步优先重试（失败/中断都不丢版本）；
 *  - `records`：已保存记录（含已删除过的版本号语义由 cursor 覆盖，不重复拉）。
 *
 * 落盘 files/sport/records.json（原子写），`stored` 是 Compose 状态，同步过程中每 5 条刷新一次界面。
 */
object SportRecords {
    private const val TAG = "MyHealthSport"

    data class SportRecord(
        val version: Long,
        val sportName: String,
        val sportMode: Int,
        val startTs: Long,
        val endTs: Long,
        val durationMs: Long,
        val distanceM: Double?,
        val caloriesKcal: Double?,
        val avgHr: Double?,
        val maxHr: Double?,
        val avgPaceSec: Double?,
        val bestPaceSec: Double?,
        val avgStepRate: Double?,
        val steps: Double?,
        val climbM: Double?,
        val deviceType: String,
    )

    data class Stored(
        val cursor: Long = 0L,
        val pending: List<Long> = emptyList(),
        val records: Map<Long, SportRecord> = emptyMap(),
    ) {
        val count: Int get() = records.size
    }

    var stored by mutableStateOf(Stored())
        private set
    private var loadedFor: String? = null

    /** 全部记录，开始时间倒序（最新在前）。 */
    val all: List<SportRecord>
        get() = stored.records.values.sortedByDescending { it.startTs }
    val count: Int get() = stored.records.size
    val latest: SportRecord? get() = all.firstOrNull()

    private fun file(context: Context) = File(context.filesDir, "sport/records.json")

    /** 读取本地库（同一 filesDir 只读一次，除非被 clear）；损坏文件按空库处理，不崩溃。 */
    fun load(context: Context) {
        val key = context.filesDir.absolutePath
        if (loadedFor == key) return
        loadedFor = key
        val f = file(context)
        if (!f.exists()) {
            stored = Stored()
            return
        }
        stored = runCatching { parse(f.readText()) }
            .onFailure { Log.w(TAG, "load failed: ${it.message}") }
            .getOrDefault(Stored())
    }

    /** 整体写回文件并更新 Compose 状态。调用方按官方节奏每处理 5 条 / 结束 / 异常时调用一次。 */
    fun save(context: Context, s: Stored) {
        stored = s
        runCatching {
            val f = file(context)
            f.parentFile?.mkdirs()
            val text = encode(s)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.writeText(text)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "save failed: ${it.message}") }
    }

    /** 清除凭证 / 更换账号时调用，避免串号。 */
    fun clear(context: Context) {
        runCatching { file(context).delete() }
        stored = Stored()
        loadedFor = null
    }

    private fun encode(s: Stored): String {
        val root = JSONObject().put("version", 1).put("cursor", s.cursor)
        root.put("pending", JSONArray().apply { s.pending.forEach { put(it) } })
        val recs = JSONObject()
        s.records.forEach { (v, r) ->
            recs.put(
                v.toString(),
                JSONObject().apply {
                    put("version", r.version)
                    put("sportName", r.sportName)
                    put("sportMode", r.sportMode)
                    put("startTs", r.startTs)
                    put("endTs", r.endTs)
                    put("durationMs", r.durationMs)
                    r.distanceM?.let { put("distanceM", it) }
                    r.caloriesKcal?.let { put("caloriesKcal", it) }
                    r.avgHr?.let { put("avgHr", it) }
                    r.maxHr?.let { put("maxHr", it) }
                    r.avgPaceSec?.let { put("avgPaceSec", it) }
                    r.bestPaceSec?.let { put("bestPaceSec", it) }
                    r.avgStepRate?.let { put("avgStepRate", it) }
                    r.steps?.let { put("steps", it) }
                    r.climbM?.let { put("climbM", it) }
                    put("deviceType", r.deviceType)
                },
            )
        }
        root.put("records", recs)
        return root.toString()
    }

    private fun parse(text: String): Stored {
        val root = JSONObject(text)
        val pending = mutableListOf<Long>()
        root.optJSONArray("pending")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optLong(i, 0L)
                if (v > 0L) pending.add(v)
            }
        }
        val recs = LinkedHashMap<Long, SportRecord>()
        root.optJSONObject("records")?.let { obj ->
            obj.keys().forEach { k ->
                val o = obj.optJSONObject(k) ?: return@forEach
                val version = o.optLong("version", k.toLongOrNull() ?: 0L)
                if (version <= 0L) return@forEach
                recs[version] = SportRecord(
                    version = version,
                    sportName = o.optString("sportName", "运动").ifBlank { "运动" },
                    sportMode = o.optInt("sportMode", 0),
                    startTs = o.optLong("startTs", 0L),
                    endTs = o.optLong("endTs", 0L),
                    durationMs = o.optLong("durationMs", 0L),
                    distanceM = o.optDoubleOrNull("distanceM"),
                    caloriesKcal = o.optDoubleOrNull("caloriesKcal"),
                    avgHr = o.optDoubleOrNull("avgHr"),
                    maxHr = o.optDoubleOrNull("maxHr"),
                    avgPaceSec = o.optDoubleOrNull("avgPaceSec"),
                    bestPaceSec = o.optDoubleOrNull("bestPaceSec"),
                    avgStepRate = o.optDoubleOrNull("avgStepRate"),
                    steps = o.optDoubleOrNull("steps"),
                    climbM = o.optDoubleOrNull("climbM"),
                    deviceType = o.optString("deviceType", ""),
                )
            }
        }
        return Stored(root.optLong("cursor", 0L), pending.distinct(), recs)
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (!has(key) || isNull(key)) null else opt(key)?.toString()?.toDoubleOrNull()
}
