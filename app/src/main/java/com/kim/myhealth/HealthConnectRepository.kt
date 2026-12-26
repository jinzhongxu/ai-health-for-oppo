package com.kim.myhealth

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

data class DataTypeSpec(
    val label: String,
    val type: KClass<out Record>,
)

/** OPPO 健康同步到 Health Connect 的 21 项 + 常见补充类型，全部只读。 */
val SUPPORTED_TYPES: List<DataTypeSpec> = listOf(
    DataTypeSpec("步数", StepsRecord::class),
    DataTypeSpec("距离", DistanceRecord::class),
    DataTypeSpec("爬楼层数", FloorsClimbedRecord::class),
    DataTypeSpec("爬升高度", ElevationGainedRecord::class),
    DataTypeSpec("速度", SpeedRecord::class),
    DataTypeSpec("功率", PowerRecord::class),
    DataTypeSpec("活动消耗", ActiveCaloriesBurnedRecord::class),
    DataTypeSpec("总消耗", TotalCaloriesBurnedRecord::class),
    DataTypeSpec("基础代谢", BasalMetabolicRateRecord::class),
    DataTypeSpec("心率", HeartRateRecord::class),
    DataTypeSpec("静息心率", RestingHeartRateRecord::class),
    DataTypeSpec("心率变异性(HRV)", HeartRateVariabilityRmssdRecord::class),
    DataTypeSpec("血氧饱和度", OxygenSaturationRecord::class),
    DataTypeSpec("呼吸频率", RespiratoryRateRecord::class),
    DataTypeSpec("睡眠(含分期)", SleepSessionRecord::class),
    DataTypeSpec("运动记录", ExerciseSessionRecord::class),
    DataTypeSpec("身高", HeightRecord::class),
    DataTypeSpec("体重", WeightRecord::class),
    DataTypeSpec("体脂", BodyFatRecord::class),
    DataTypeSpec("血压", BloodPressureRecord::class),
    DataTypeSpec("血糖", BloodGlucoseRecord::class),
    DataTypeSpec("经期流量", MenstruationFlowRecord::class),
    DataTypeSpec("经期", MenstruationPeriodRecord::class),
    DataTypeSpec("最大摄氧量", Vo2MaxRecord::class),
)

const val HISTORY_PERMISSION = "android.permission.health.READ_HEALTH_DATA_HISTORY"

fun readPermissions(): Set<String> =
    SUPPORTED_TYPES.mapNotNull { HealthPermission.getReadPermission(it.type) }.toSet() + HISTORY_PERMISSION

object HealthConnectRepository {

    fun sdkStatus(context: Context): Int = HealthConnectClient.getSdkStatus(context)

    fun client(context: Context): HealthConnectClient = HealthConnectClient.getOrCreate(context)

    fun permissionContract() = PermissionController.createRequestPermissionResultContract()

    suspend fun grantedPermissions(client: HealthConnectClient): Set<String> =
        client.permissionController.getGrantedPermissions()

    /** 分页读取某一类型的全部记录，pageToken 可能返回空串而非 null。 */
    suspend fun <T : Record> readAll(
        client: HealthConnectClient,
        type: KClass<out T>,
        start: Instant,
        end: Instant,
        onPage: (Int) -> Unit = {},
    ): List<T> {
        val result = mutableListOf<T>()
        var token: String? = null
        val filter = TimeRangeFilter.between(start, end)
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = filter,
                    ascendingOrder = true,
                    pageSize = 1000,
                    pageToken = token,
                )
            )
            result.addAll(response.records)
            onPage(response.records.size)
            token = response.pageToken.takeUnless { it.isNullOrEmpty() }
        } while (token != null)
        return result
    }
}

/** 反射序列化任意 Health Connect Record，避免逐类型硬编码字段。 */
fun recordToJson(record: Record): JSONObject {
    val fields = allFields(record.javaClass)
    fun raw(name: String): Any? = fields.firstOrNull { it.name == name }?.let { f ->
        f.isAccessible = true
        f.get(record)
    }

    val obj = JSONObject().apply {
        put("type", record.javaClass.simpleName)
        put("startTime", toJsonValue(raw("startTime") ?: raw("time"), 0))
        raw("endTime")?.let { put("endTime", toJsonValue(it, 0)) }
        put("sourcePackage", (raw("metadata") as? Metadata)?.dataOrigin?.packageName)
        put("data", toJsonValue(
            fields.filter { it.name !in setOf("startTime", "endTime", "time", "metadata") }
                .associate { f ->
                    f.isAccessible = true
                    f.name to f.get(record)
                },
            0,
        ))
    }
    return obj
}

private fun allFields(clazz: Class<*>): List<Field> {
    val seen = LinkedHashMap<String, Field>()
    generateSequence(clazz) { it.superclass }.forEach { c ->
        c.declaredFields.forEach { f ->
            if (!f.isSynthetic && !Modifier.isStatic(f.modifiers) && !f.name.startsWith("$$")) {
                seen.putIfAbsent(f.name, f)
            }
        }
    }
    return seen.values.toList()
}

private fun toJsonValue(value: Any?, depth: Int): Any? {
    if (value == null) return null
    if (depth > 5) return value.toString()
    return when (value) {
        is Instant, is ZoneOffset -> value.toString()
        is Enum<*> -> value.name
        is Number, is Boolean, is String -> value
        is Collection<*> -> JSONArray().apply {
            value.forEach { put(toJsonValue(it, depth + 1)) }
        }
        is Map<*, *> -> JSONObject().apply {
            value.entries.forEach { (k, v) -> put(k.toString(), toJsonValue(v, depth + 1)) }
        }
        is Metadata -> JSONObject().apply {
            put("dataOrigin", value.dataOrigin.packageName)
            put("recordingMethod", value.recordingMethod)
            value.device?.let { d ->
                put("device", JSONObject().apply {
                    put("type", d.type)
                    put("model", d.model)
                    put("manufacturer", d.manufacturer)
                })
            }
        }
        else -> {
            val cls = value.javaClass
            val unitGetters = cls.methods.filter {
                it.parameterCount == 0 && it.name.startsWith("in") &&
                    Number::class.java.isAssignableFrom(it.returnType)
            }
            if (unitGetters.isNotEmpty()) {
                JSONObject().apply {
                    unitGetters.forEach { m -> runCatching { put(m.name, m.invoke(value)) } }
                }
            } else {
                val fields = allFields(cls)
                if (fields.isEmpty()) value.toString()
                else JSONObject().apply {
                    fields.forEach { f ->
                        runCatching {
                            f.isAccessible = true
                            put(f.name, toJsonValue(f.get(value), depth + 1))
                        }
                    }
                }
            }
        }
    }
}
