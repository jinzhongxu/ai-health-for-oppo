package com.kim.myhealth

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 米家 S400 体成分本地直存：把云端测量记录合并写入完整 21 项 JSONL（不再写入 Health Connect），
 * 并通知 HealthHistory 合并进内存体成分列表，供今日页 / 体成分页 / 事实包直接读取。
 * 提供两种模式：全量 [sync]（首次 / 手动）与增量 [syncIncremental]（今日页自动刷新时顺带调用）。
 */
object MiScaleSync {

    data class SyncReport(
        val count: Int,
        val profileName: String,
        val profileId: String,
        val latest: MiCloudClient.Measurement?,
        val exportPath: String,
    )

    /** 增量同步结果：新增条数、合并后本地总条数、最新一条测量。 */
    data class IncrementalResult(
        val added: Int,
        val total: Int,
        val profileName: String,
        val profileId: String,
        val latest: MiCloudClient.Measurement?,
        val exportPath: String,
    )

    private fun exportFile(context: Context): File {
        val dir = File(context.getExternalFilesDir(null), "exports/mi_scale")
        dir.mkdirs()
        return File(dir, "body_composition.jsonl")
    }

    private fun toExportJson(m: MiCloudClient.Measurement): JSONObject = JSONObject().apply {
        put("measuredAt", m.instant.toString())
        put("timestampMs", m.timestampMs)
        put("device", m.model)
        put("did", m.did)
        put("profileId", m.profileId)
        put("profileName", m.profileName)
        put("weightKg", m.weightKg)
        put("bmi", m.bmi)
        put("bodyFatPct", m.bodyFatPct)
        put("fatMassKg", m.fatMassKg)
        put("muscleMassKg", m.muscleMassKg)
        put("musclePct", m.musclePct)
        put("skeletalMuscleKg", m.skeletalMuscleKg)
        put("bodyWaterPct", m.bodyWaterPct)
        put("bodyWaterKg", m.bodyWaterKg)
        put("boneMassKg", m.boneMassKg)
        put("boneMassPct", m.boneMassPct)
        put("proteinPct", m.proteinPct)
        put("proteinMassKg", m.proteinMassKg)
        put("visceralFat", m.visceralFat)
        put("bmrKcal", m.bmrKcal)
        put("metabolicAge", m.metabolicAge)
        put("bodyScore", m.bodyScore)
        put("fatFreeMassKg", m.fatFreeMassKg)
        put("impedanceOhm", m.impedanceOhm)
        put("impedanceLowOhm", m.impedanceLowOhm)
        put("heartRateBpm", m.heartRateBpm)
    }

    /** 合并写入本地 JSONL：以 timestampMs 为键，新测量覆盖旧值，按时间升序落盘，返回总条数。 */
    private fun mergeExport(context: Context, newRows: List<MiCloudClient.Measurement>): Int {
        val file = exportFile(context)
        val merged = sortedMapOf<Long, JSONObject>()
        if (file.exists()) {
            runCatching {
                file.forEachLine { line ->
                    if (line.isBlank()) return@forEachLine
                    val o = JSONObject(line)
                    val ts = o.optLong("timestampMs", 0L)
                    if (ts > 0L) merged[ts] = o
                }
            }
        }
        newRows.forEach { merged[it.timestampMs] = toExportJson(it) }
        file.bufferedWriter(Charsets.UTF_8).use { w ->
            merged.values.forEach { o ->
                w.write(o.toString()); w.newLine()
            }
        }
        return merged.size
    }

    /** 从已有导出文件恢复增量游标（老版本升级后首次运行免去一次全量下载）。 */
    private fun readExportCursor(context: Context): Pair<String, Long>? {
        val file = exportFile(context)
        if (!file.exists()) return null
        var bestTs = 0L
        var bestProfile = ""
        runCatching {
            file.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val o = JSONObject(line)
                val ts = o.optLong("timestampMs", 0L)
                if (ts > bestTs) {
                    bestTs = ts
                    bestProfile = o.optString("profileId", "")
                }
            }
        }
        return if (bestTs > 0L && bestProfile.isNotBlank()) bestProfile to bestTs else null
    }

    suspend fun sync(
        context: Context,
        cred: MiCloudClient.Credential,
        profileId: String? = null,
        onProgress: (String) -> Unit = {},
    ): SyncReport {
        onProgress("发现体脂秤设备…")
        val device = MiCloudClient.discoverDevice(cred)
        onProgress("读取 ${device.name}（${device.model}）云端历史…")
        val all = MiCloudClient.fetchHistory(cred, device)
        if (all.isEmpty()) throw MiCloudClient.MiException("云端没有找到体脂秤测量记录")

        // 选择测量次数最多的档案作为本人档案（避免串家庭成员）
        val chosen = profileId ?: all.groupBy { it.profileId }
            .maxByOrNull { it.value.size }?.key
            ?: throw MiCloudClient.MiException("未识别到测量档案")
        val rows = all.filter { it.profileId == chosen }
        if (rows.isEmpty()) throw MiCloudClient.MiException("所选档案没有测量记录")
        val name = rows.last().profileName

        onProgress("本地保存完整 21 项体成分（${rows.size} 条）…")
        mergeExport(context, rows)
        val exportPath = exportFile(context).absolutePath
        LocalStore.saveMiSyncState(context, chosen, rows.maxOf { it.timestampMs })
        HealthHistory.mergeLiveBody(context)
        return SyncReport(rows.size, name, chosen, rows.last(), exportPath)
    }

    /**
     * 增量同步：只拉取比上次已保存记录更新的测量，合并写入本地 JSONL。
     * 没有游标时先尝试从已有导出文件恢复，仍无则回退为全量 [sync]。
     * 没有新测量时不改导出，返回 added = 0。
     */
    suspend fun syncIncremental(
        context: Context,
        cred: MiCloudClient.Credential,
        onProgress: (String) -> Unit = {},
    ): IncrementalResult {
        var (profileId, lastTs) = LocalStore.miSyncState(context)
        if (profileId.isBlank() || lastTs <= 0L) {
            val boot = readExportCursor(context)
            if (boot != null) {
                profileId = boot.first
                lastTs = boot.second
                LocalStore.saveMiSyncState(context, profileId, lastTs)
            }
        }
        if (profileId.isBlank() || lastTs <= 0L) {
            val full = sync(context, cred, onProgress = onProgress)
            return IncrementalResult(full.count, full.count, full.profileName, full.profileId, full.latest, full.exportPath)
        }

        onProgress("检查体脂秤新数据…")
        val device = MiCloudClient.discoverDevice(cred)
        val fetched = MiCloudClient.fetchHistory(cred, device, sinceMs = lastTs)
        val rows = fetched.filter { it.profileId == profileId }.sortedBy { it.timestampMs }
        val exportPath = exportFile(context).absolutePath
        if (rows.isEmpty()) {
            return IncrementalResult(0, 0, "", profileId, null, exportPath)
        }

        onProgress("本地保存新增体成分（${rows.size} 条）…")
        val total = mergeExport(context, rows)
        LocalStore.saveMiSyncState(context, profileId, rows.maxOf { it.timestampMs })
        HealthHistory.mergeLiveBody(context)
        return IncrementalResult(rows.size, total, rows.last().profileName, profileId, rows.last(), exportPath)
    }
}
