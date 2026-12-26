package com.kim.myhealth

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ExportResult(
    val dir: String,
    val counts: Map<String, Int>,
    val errors: List<String>,
    val elapsedMs: Long,
)

object Exporter {

    suspend fun export(
        context: Context,
        client: HealthConnectClient,
        granted: Set<String>,
        start: Instant,
        end: Instant,
        subDir: String,
        onProgress: (String) -> Unit,
    ): ExportResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val base = File(context.getExternalFilesDir(null), "exports/$subDir")
        if (base.exists()) base.listFiles()?.forEach { if (it.isFile) it.delete() }
        base.mkdirs()

        val counts = LinkedHashMap<String, Int>()
        val errors = mutableListOf<String>()

        for (spec in SUPPORTED_TYPES) {
            val permission = HealthPermission.getReadPermission(spec.type) ?: continue
            if (permission !in granted) continue
            withContext(Dispatchers.Main) { onProgress("读取 ${spec.label}…") }
            runCatching {
                val records = HealthConnectRepository.readAll(client, spec.type, start, end)
                val name = spec.type.java.simpleName
                val file = File(base, "$name.jsonl")
                file.bufferedWriter(Charsets.UTF_8).use { w ->
                    records.forEach { rec -> w.write(recordToJson(rec).toString()); w.newLine() }
                }
                counts[name] = records.size
            }.onFailure { e ->
                errors.add("${spec.label}: ${e.javaClass.simpleName} ${e.message ?: ""}")
            }
        }

        val manifest = JSONObject().apply {
            put("app", context.packageName)
            put("exportedAt", Instant.now().toString())
            put("start", start.toString())
            put("end", end.toString())
            put("counts", JSONObject().apply { counts.forEach { (k, v) -> put(k, v) } })
            put("errors", org.json.JSONArray().apply { errors.forEach { put(it) } })
        }
        File(base, "_manifest.json").writeText(manifest.toString(2), Charsets.UTF_8)

        ExportResult(
            dir = base.absolutePath,
            counts = counts,
            errors = errors,
            elapsedMs = System.currentTimeMillis() - t0,
        )
    }
}
