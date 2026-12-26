package com.kim.myhealth

import android.content.Context
import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil
import kotlin.math.round

/**
 * 运动逐点详情：按需从 OPPO 云端下载单次运动的加密详情文件，本地解密缓存，并整理为 AI 可读的摘要。
 *
 * 链路（只在用户/AI 明确查询某次运动时执行，不随日常同步批量下载）：
 *  1. `queryFileSportRecordData` 取概要 + `preSign`（含 ocsUrl / 文件密钥密文 / 文件 MD5），
 *     请求里的 `encryptKeyEnc` 由本次随机一次性口令 RSA 加密得到；
 *  2. 用该一次性口令解开 `preSign.encryptKeyEnc` 得到文件密钥；
 *  3. 下载加密文件 → 校验 MD5 → AES-GCM 解密 → 若为 gzip 则解压 → protobuf 解析逐点曲线与分段；
 *  4. 原始 protobuf 缓存到 `files/sport/details/<version>.pb`，后续查询直接读缓存。
 *
 * 仅读取本人账号数据；未配置 OPPO 云端构建常量或未导入凭证时，优雅返回不可用，不影响概要分析。
 */
object SportDetails {
    private const val TAG = "MyHealthSport"
    private const val MAX_CURVE_POINTS = 90
    private const val MAX_GPS_POINTS = 60
    private const val MIN_PACE_SEC = 120
    private const val MAX_PACE_SEC = 3600
    private const val SPLIT_DIST_M = 1000.0
    private const val MIN_SPLIT_TOTAL_M = 1000.0
    private const val MIN_TAIL_SPLIT_M = 50.0

    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    data class Outcome(
        val ok: Boolean,
        val payload: JSONObject? = null,
        val message: String? = null,
        val cached: Boolean = false,
    )

    // ---------- 给 UI 的强类型详情（第一期：核心指标 + 曲线 + 每公里分段 + 轨迹） ----------

    data class UiOutcome(
        val ok: Boolean,
        val data: DetailUi? = null,
        val message: String? = null,
        val cached: Boolean = false,
    )

    data class DetailUi(
        val version: Long,
        val sport: String,
        val sportMode: Int,
        val startTs: Long,
        val device: String?,
        val cached: Boolean,
        val durationSec: Double,
        val distanceM: Double,
        val caloriesKcal: Double?,
        val steps: Int?,
        val avgHr: Double?,
        val maxHr: Int?,
        val avgPaceSecPerKm: Double?,
        val bestPaceSecPerKm: Double?,
        val avgCadence: Double?,
        val maxCadence: Int?,
        val avgStrideCm: Double?,
        val climbM: Double?,
        val descentM: Double?,
        val avgStanceMs: Double?,
        val avgVerticalOscCm: Double?,
        val avgLeftBalancePct: Double?,
        val avgVerticalRatioPct: Double?,
        val avgPowerW: Double?,
        val maxElevationM: Double?,
        val hasRunningForm: Boolean,
        val curves: DetailCurves,
        val splits: List<DetailSplit>,
        val route: DetailRoute?,
    )

    data class DetailCurves(
        val resolutionSec: Int,
        val spanSec: Double,
        val hr: List<Double?>?,
        val pace: List<Double?>?,
        val cadence: List<Double?>?,
        val elevation: List<Double?>?,
    )

    data class DetailSplit(
        val index: Int,
        val distanceM: Double,
        val durationSec: Double,
        val paceSecPerKm: Double?,
        val avgHr: Double?,
        val maxHr: Int?,
        val avgCadence: Double?,
        val avgStride: Double?,
        val climbM: Double?,
        val descentM: Double?,
    )

    data class GeoPoint(val lat: Double, val lon: Double)

    data class DetailRoute(
        val points: List<GeoPoint>,
        val start: GeoPoint,
        val end: GeoPoint,
        val kmMarkers: List<GeoPoint>,
        val gpsPoints: Int,
    )

    // ---------- 本地缓存 ----------

    private fun dir(context: Context): File = File(context.filesDir, "sport/details")

    private fun file(context: Context, version: Long): File = File(dir(context), "$version.pb")

    fun isCached(context: Context, version: Long): Boolean = file(context, version).isFile

    fun clear(context: Context) {
        runCatching { dir(context).deleteRecursively() }
    }

    private fun save(context: Context, version: Long, bytes: ByteArray) {
        runCatching {
            val f = file(context, version)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) {
                f.writeBytes(bytes)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "save detail failed: ${it.message}") }
    }

    // ---------- 查询入口（AI 工具 / 详情页） ----------

    private sealed class Obtain {
        data class Ok(val parsed: Parsed, val cached: Boolean) : Obtain()
        data class Fail(val message: String) : Obtain()
    }

    private fun obtain(
        context: Context,
        record: SportRecords.SportRecord,
        onStep: ((LoadStep) -> Unit)? = null,
    ): Obtain {
        val cached = file(context, record.version)
        if (cached.isFile) {
            val parsed = runCatching { parse(cached.readBytes()) }.getOrNull()
            if (parsed != null) return Obtain.Ok(parsed, true)
            runCatching { cached.delete() }
            Log.w(TAG, "cached detail unreadable, refetch version=${record.version}")
        }

        if (!OppoCloudClient.isConfigured) {
            return Obtain.Fail("当前构建未配置 OPPO 云端直连（缺少 OPPO_* 构建常量），无法下载逐点详情；只能基于运动概要分析。")
        }
        val cred = OppoCloudClient.loadOrImportCredential(context)
            ?: return Obtain.Fail("尚未导入 OPPO 云端凭证，无法下载逐点详情；请在「设置 → 数据源与授权 → OPPO 健康云端」粘贴或导入凭证后重试。")
        if (OppoCloudClient.isExpired(cred)) {
            return Obtain.Fail("OPPO 云端凭证已过期，请重新获取并导入后再试。")
        }

        val result = runCatching { fetchAndParse(context, cred, record.version, onStep) }
        val parsed = result.getOrNull()
        if (parsed == null) {
            val err = result.exceptionOrNull()
            Log.w(TAG, "fetch detail version=${record.version} failed: ${err?.javaClass?.simpleName}: ${err?.message}")
            val reason = when (val m = err?.message) {
                null -> "未知错误"
                else -> m.take(140)
            }
            return Obtain.Fail("下载或解析逐点详情失败（$reason）；请稍后重试，或先基于概要分析。")
        }
        return Obtain.Ok(parsed, false)
    }

    /**
     * 返回某次运动的逐点详情（优先本地缓存，否则按需下载）。
     * 永不抛异常；失败时 [Outcome.ok] = false 且 [Outcome.message] 说明原因。
     */
    fun loadOrFetch(context: Context, record: SportRecords.SportRecord): Outcome {
        return when (val o = obtain(context, record)) {
            is Obtain.Ok -> Outcome(true, buildPayload(record, o.parsed, o.cached), cached = o.cached)
            is Obtain.Fail -> Outcome(false, message = o.message)
        }
    }

    /** 详情页下载阶段（缓存命中时不会回调任何阶段，直接返回）。 */
    enum class LoadStep { DOWNLOADING, DECRYPTING, PARSING, DONE }

    /**
     * 详情页入口：返回强类型 UI 数据；失败原因同 [loadOrFetch]。
     * [onStep] 可选：云端下载/解密/解析前后回调阶段，供加载页展示进度；缓存命中时不回调。
     */
    fun loadUi(context: Context, record: SportRecords.SportRecord, onStep: ((LoadStep) -> Unit)? = null): UiOutcome {
        return when (val o = obtain(context, record, onStep)) {
            is Obtain.Ok -> {
                onStep?.invoke(LoadStep.DONE)
                UiOutcome(true, buildUi(record, o.parsed, o.cached), cached = o.cached)
            }
            is Obtain.Fail -> UiOutcome(false, message = o.message, cached = false)
        }
    }

    private fun fetchAndParse(
        context: Context,
        cred: OppoCloudClient.Credential,
        version: Long,
        onStep: ((LoadStep) -> Unit)?,
    ): Parsed {
        val key = OppoCloudClient.newSyncKey()
        val item = OppoCloudClient.fetchSportRecordMeta(cred, version, key.encryptKeyEnc)
            ?: throw IllegalStateException("云端未返回该运动记录")
        val preSign = item.optJSONObject("preSign")
            ?: runCatching { JSONObject(item.optString("preSign")) }.getOrNull()
            ?: throw IllegalStateException("云端未返回详情签名信息")
        val wrappedFileKey = preSign.optString("encryptKeyEnc")
        val url = preSign.optString("ocsUrl")
        val expectMd5 = preSign.optString("fileMd5")
        if (wrappedFileKey.isBlank() || url.isBlank()) throw IllegalStateException("详情签名信息不完整")

        val fileKey = unwrapFileKey(key.localPw, wrappedFileKey)
        onStep?.invoke(LoadStep.DOWNLOADING)
        val blob = download(url)
        if (expectMd5.isNotBlank()) {
            val got = Base64.encodeToString(MessageDigest.getInstance("MD5").digest(blob), Base64.NO_WRAP)
            if (got != expectMd5) throw IllegalStateException("详情文件校验失败")
        }
        onStep?.invoke(LoadStep.DECRYPTING)
        val plain = gcmDecrypt(fileKey, blob)
        val pb = if (plain.size >= 2 && plain[0] == 0x1f.toByte() && plain[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(plain)).use { it.readBytes() }
        } else {
            plain
        }
        onStep?.invoke(LoadStep.PARSING)
        val parsed = parse(pb)
        if (parsed.detail.ts.isEmpty()) throw IllegalStateException("详情文件没有逐点数据")
        save(context, version, pb)
        return parsed
    }

    private fun unwrapFileKey(localPw: String, wrappedB64: String): ByteArray {
        val raw = Base64.decode(wrappedB64, Base64.DEFAULT)
        val dec = gcmDecrypt(localPw.toByteArray(Charsets.UTF_8), raw)
        val keyB64 = String(dec, Charsets.UTF_8).trim()
        val key = Base64.decode(keyB64, Base64.DEFAULT)
        if (key.size != 32) throw IllegalStateException("文件密钥长度异常")
        return key
    }

    private fun gcmDecrypt(key: ByteArray, data: ByteArray): ByteArray {
        if (data.size <= 16) throw IllegalStateException("加密数据过短")
        val iv = data.copyOfRange(0, 16)
        val ct = data.copyOfRange(16, data.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    private fun download(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("下载失败 HTTP ${resp.code}")
            return resp.body?.bytes() ?: throw IllegalStateException("下载内容为空")
        }
    }

    // ---------- UI 数据组装 ----------

    private fun buildUi(record: SportRecords.SportRecord, p: Parsed, cached: Boolean): DetailUi {
        val d = p.detail
        val n = d.ts.size
        val spanSec = if (n >= 2) ((d.ts.last() - d.ts.first()).coerceAtLeast(0L)) / 1000.0 else 0.0
        val durationSec = if (record.durationMs > 0L) record.durationMs / 1000.0 else spanSec

        val hrVals = d.hr.filter { it > 0 }
        val paceVals = d.pace.filter { it in MIN_PACE_SEC..MAX_PACE_SEC }
        val cadVals = d.cadence.filter { it > 0 }
        val strideVals = d.stride.filter { it > 0 }
        val stanceVals = d.stanceMs.filter { it > 0 }
        val oscVals = d.verticalOscRaw.filter { it > 0 }.map { it / 10.0 }
        val balVals = d.balanceRaw.filter { it > 0 }.map { it / 10.0 }
        val ratioVals = d.verticalRatioRaw.filter { it > 0 }.map { it / 10.0 }
        val powerVals = d.power.filter { it > 0 }

        val totalDistM: Double = if ((record.distanceM ?: 0.0) > 0.0) record.distanceM!! else (d.distance.maxOrNull()?.toDouble() ?: 0.0)
        var climb = 0.0
        var descent = 0.0
        if (d.elevation.any { it != 0 }) {
            for (i in 1 until d.elevation.size) {
                val de = (d.elevation[i] - d.elevation[i - 1]) / 10.0
                if (de > 0) climb += de else descent -= de
            }
        }
        val metaClimb = record.climbM?.takeIf { it > 0.0 }
        val maxElev = if (d.elevation.any { it != 0 }) d.elevation.maxOrNull()?.let { it / 10.0 } else null
        val hasForm = oscVals.isNotEmpty() && stanceVals.isNotEmpty()

        return DetailUi(
            version = record.version,
            sport = record.sportName,
            sportMode = record.sportMode,
            startTs = record.startTs,
            device = WatchModels.label(record.deviceType),
            cached = cached,
            durationSec = durationSec,
            distanceM = totalDistM,
            caloriesKcal = record.caloriesKcal,
            steps = record.steps?.toInt()?.takeIf { it > 0 },
            avgHr = record.avgHr ?: hrVals.takeIf { it.isNotEmpty() }?.average(),
            maxHr = record.maxHr?.toInt() ?: hrVals.maxOrNull(),
            avgPaceSecPerKm = record.avgPaceSec?.takeIf { it > 0.0 }
                ?: if (totalDistM > 100 && spanSec > 0) spanSec / (totalDistM / 1000.0) else null,
            bestPaceSecPerKm = record.bestPaceSec?.takeIf { it > 0.0 } ?: paceVals.minOrNull()?.toDouble(),
            avgCadence = record.avgStepRate?.takeIf { it > 0.0 } ?: cadVals.takeIf { it.isNotEmpty() }?.average(),
            maxCadence = cadVals.maxOrNull(),
            avgStrideCm = strideVals.takeIf { it.isNotEmpty() }?.average(),
            climbM = metaClimb ?: climb.takeIf { it > 0.0 },
            descentM = descent.takeIf { it > 0.0 },
            avgStanceMs = stanceVals.takeIf { it.isNotEmpty() }?.average(),
            avgVerticalOscCm = oscVals.takeIf { it.isNotEmpty() }?.average(),
            avgLeftBalancePct = balVals.takeIf { it.isNotEmpty() }?.average(),
            avgVerticalRatioPct = ratioVals.takeIf { it.isNotEmpty() }?.average(),
            avgPowerW = powerVals.takeIf { it.isNotEmpty() }?.average(),
            maxElevationM = maxElev,
            hasRunningForm = hasForm,
            curves = buildUiCurves(d, spanSec),
            splits = computeSplits(d),
            route = buildUiRoute(p.gps, d),
        )
    }

    private fun buildUiCurves(d: DetailRaw, spanSec: Double): DetailCurves {
        val n = d.ts.size
        val bucketSec = niceBucket(ceil(spanSec / MAX_CURVE_POINTS).toInt().coerceAtLeast(1))
        val nb = (ceil(spanSec / bucketSec).toInt() + 1).coerceAtLeast(1)
        val first = d.ts.firstOrNull() ?: 0L
        val hasHr = d.hr.any { it > 0 }
        val hasPace = d.pace.any { it in MIN_PACE_SEC..MAX_PACE_SEC }
        val hasCad = d.cadence.any { it > 0 }
        val hasElev = d.elevation.any { it != 0 }

        val hr = if (hasHr) arrayOfNulls<Double>(nb) else null
        val pace = if (hasPace) arrayOfNulls<Double>(nb) else null
        val cadence = if (hasCad) arrayOfNulls<Double>(nb) else null
        val elevation = if (hasElev) arrayOfNulls<Double>(nb) else null
        val hrSum = DoubleArray(nb); val hrCnt = IntArray(nb)
        val paceSum = DoubleArray(nb); val paceCnt = IntArray(nb)
        val cadSum = DoubleArray(nb); val cadCnt = IntArray(nb)
        val elevSum = DoubleArray(nb); val elevCnt = IntArray(nb)

        for (i in 0 until n) {
            val b = (((d.ts[i] - first) / 1000) / bucketSec).toInt().coerceIn(0, nb - 1)
            val h = d.hr.getOrElse(i) { 0 }
            if (h > 0) { hrSum[b] += h; hrCnt[b]++ }
            val pc = d.pace.getOrElse(i) { 0 }
            if (pc in MIN_PACE_SEC..MAX_PACE_SEC) { paceSum[b] += pc; paceCnt[b]++ }
            val c = d.cadence.getOrElse(i) { 0 }
            if (c > 0) { cadSum[b] += c; cadCnt[b]++ }
            if (hasElev) {
                val e = d.elevation.getOrElse(i) { 0 }
                if (e != 0) { elevSum[b] += e / 10.0; elevCnt[b]++ }
            }
        }
        for (b in 0 until nb) {
            if (hr != null && hrCnt[b] > 0) hr[b] = hrSum[b] / hrCnt[b]
            if (pace != null && paceCnt[b] > 0) pace[b] = paceSum[b] / paceCnt[b]
            if (cadence != null && cadCnt[b] > 0) cadence[b] = cadSum[b] / cadCnt[b]
            if (elevation != null && elevCnt[b] > 0) elevation[b] = elevSum[b] / elevCnt[b]
        }
        return DetailCurves(
            resolutionSec = bucketSec,
            spanSec = spanSec,
            hr = hr?.toList(),
            pace = pace?.toList(),
            cadence = cadence?.toList(),
            elevation = elevation?.toList(),
        )
    }

    /** 1Hz 累计距离跨越每个 1000m 边界的时间（ms，线性插值）。 */
    private fun kmCrossingTimes(d: DetailRaw): List<Double> {
        val n = d.ts.size
        if (n < 2) return emptyList()
        val dist = DoubleArray(n) { d.distance.getOrElse(it) { 0 }.toDouble().coerceAtLeast(0.0) }
        if ((dist.maxOrNull() ?: 0.0) < SPLIT_DIST_M) return emptyList()
        val out = ArrayList<Double>()
        var next = SPLIT_DIST_M
        for (i in 1 until n) {
            while (dist[i] >= next) {
                val d0 = dist[i - 1]
                val d1 = dist[i]
                val frac = if (d1 > d0) ((next - d0) / (d1 - d0)).coerceIn(0.0, 1.0) else 1.0
                out.add(d.ts[i - 1] + frac * (d.ts[i] - d.ts[i - 1]))
                next += SPLIT_DIST_M
            }
        }
        return out
    }

    private fun buildUiRoute(g: GpsRaw?, d: DetailRaw): DetailRoute? {
        if (g == null || g.ts.isEmpty()) return null
        val valid = g.ts.indices.filter { g.lat(it) != 0 && g.lon(it) != 0 }
        if (valid.size < 2) return null
        val step = ceil(valid.size / 900.0).toInt().coerceAtLeast(1)
        val points = ArrayList<GeoPoint>()
        var i = 0
        while (i < valid.size) {
            val k = valid[i]
            points.add(GeoPoint(g.lat(k) / 1_000_000.0, g.lon(k) / 1_000_000.0))
            i += step
        }
        val lastK = valid.last()
        val lastPt = GeoPoint(g.lat(lastK) / 1_000_000.0, g.lon(lastK) / 1_000_000.0)
        if (points.last() != lastPt) points.add(lastPt)

        val markers = ArrayList<GeoPoint>()
        for (t in kmCrossingTimes(d)) {
            // 在 GPS 时间序列里找最近点（跳过无效坐标）
            var lo = 0
            var hi = valid.size - 1
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (g.ts[valid[mid]] < t) lo = mid + 1 else hi = mid
            }
            var best = valid[lo]
            var bestDelta = kotlin.math.abs(g.ts[best] - t)
            if (lo > 0) {
                val prev = valid[lo - 1]
                val delta = kotlin.math.abs(g.ts[prev] - t)
                if (delta < bestDelta) { best = prev; bestDelta = delta }
            }
            markers.add(GeoPoint(g.lat(best) / 1_000_000.0, g.lon(best) / 1_000_000.0))
        }
        return DetailRoute(
            points = points,
            start = points.first(),
            end = points.last(),
            kmMarkers = markers,
            gpsPoints = valid.size,
        )
    }

    // ---------- 输出给 AI 的 JSON ----------

    private fun buildPayload(record: SportRecords.SportRecord, p: Parsed, cached: Boolean): JSONObject {
        val d = p.detail
        val ts = d.ts
        val firstTs = ts.first()
        val lastTs = ts.last()
        val durationSec = ((lastTs - firstTs).coerceAtLeast(0L)) / 1000.0

        val hrVals = d.hr.filter { it > 0 }
        val paceVals = d.pace.filter { it in MIN_PACE_SEC..MAX_PACE_SEC }
        val cadVals = d.cadence.filter { it > 0 }
        val strideVals = d.stride.filter { it > 0 }
        val stanceVals = d.stanceMs.filter { it > 0 }
        val oscVals = d.verticalOscRaw.filter { it > 0 }.map { it / 10.0 }
        val balVals = d.balanceRaw.filter { it > 0 }.map { it / 10.0 }
        val ratioVals = d.verticalRatioRaw.filter { it > 0 }.map { it / 10.0 }
        val powerVals = d.power.filter { it > 0 }
        val elevM = d.elevation.map { it / 10.0 }
        val totalDistM = d.distance.maxOrNull()?.toDouble()?.takeIf { it > 0 } ?: 0.0
        val hasElev = d.elevation.any { it != 0 }
        var climbM = 0.0
        var descentM = 0.0
        if (hasElev) {
            for (i in 1 until d.elevation.size) {
                val de = (d.elevation[i] - d.elevation[i - 1]) / 10.0
                if (de > 0) climbM += de else descentM -= de
            }
        }
        val splits = splitsJson(computeSplits(d))

        val fieldsAvailable = JSONArray()
        if (hrVals.isNotEmpty()) fieldsAvailable.put("heartRate")
        if (paceVals.isNotEmpty()) fieldsAvailable.put("pace")
        if (cadVals.isNotEmpty()) fieldsAvailable.put("cadence")
        if (hasElev) fieldsAvailable.put("elevation")
        if (totalDistM > 0) fieldsAvailable.put("distance")
        if (strideVals.isNotEmpty()) fieldsAvailable.put("stride")
        if (stanceVals.isNotEmpty()) fieldsAvailable.put("stanceTime")
        if (oscVals.isNotEmpty()) fieldsAvailable.put("verticalOscillation")
        if (balVals.isNotEmpty()) fieldsAvailable.put("stanceBalance")
        if (ratioVals.isNotEmpty()) fieldsAvailable.put("verticalRatio")
        if (powerVals.isNotEmpty()) fieldsAvailable.put("runningPower")
        if (splits.length() > 0) fieldsAvailable.put("splits")
        if (p.gps?.ts?.isNotEmpty() == true) fieldsAvailable.put("gps")

        val summary = JSONObject()
            .put("duration_sec", round1(durationSec))
            .put("point_count", d.ts.size)
            .put("gps_point_count", p.gps?.ts?.size ?: 0)
            .put("fields_available", fieldsAvailable)
            .put("total_distance_m", round1(totalDistM))
        if (hasElev) {
            summary.put("total_climb_m", round1(climbM))
            summary.put("total_descent_m", round1(descentM))
        }
        summary.putNum("avg_hr_bpm", hrVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("max_hr_bpm", hrVals.maxOrNull()?.toDouble())
        summary.putNum("avg_pace_sec_per_km", if (totalDistM > 100 && durationSec > 0) durationSec / (totalDistM / 1000.0) else null)
        summary.putNum("best_pace_sec_per_km", paceVals.minOrNull()?.toDouble())
        summary.putNum("avg_cadence_spm", cadVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("max_cadence_spm", cadVals.maxOrNull()?.toDouble())
        summary.putNum("avg_stride_cm", strideVals.takeIf { it.isNotEmpty() }?.average())
        if (hasElev) {
            summary.putNum("elevation_min_m", elevM.minOrNull())
            summary.putNum("elevation_max_m", elevM.maxOrNull())
        }
        summary.putNum("avg_stance_ms", stanceVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("avg_vertical_osc_cm", oscVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("avg_balance_pct", balVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("avg_vertical_ratio_pct", ratioVals.takeIf { it.isNotEmpty() }?.average())
        summary.putNum("avg_running_power_w", powerVals.takeIf { it.isNotEmpty() }?.average())

        val curves = buildCurves(p)
        val splitScheme = if (splits.length() > 0) "km_derived" else "none"

        val data = JSONObject()
            .put("version", record.version)
            .put("sport", record.sportName)
            .put("sport_mode", record.sportMode)
            .put("start_time", Instant.ofEpochMilli(record.startTs).atZone(BEIJING).format(TIME_FMT))
            .put("device", WatchModels.label(record.deviceType) ?: JSONObject.NULL)
            .put("detail_source", if (cached) "local_cache" else "cloud_download")
            .put("summary", summary)
            .put("curves", curves)
            .put("splits", splits)
            .put("split_scheme", splitScheme)
        p.gps?.let { g ->
            buildGps(g, firstTs)?.let { data.put("gps", it) }
        }
        return data
    }

    private fun buildCurves(p: Parsed): JSONObject {
        val d = p.detail
        val ts = d.ts
        val first = ts.first()
        val durationSec = ((ts.last() - first).coerceAtLeast(1L)) / 1000.0
        val bucketSec = niceBucket(ceil(durationSec / MAX_CURVE_POINTS).toInt().coerceAtLeast(1))
        val nb = (ceil(durationSec / bucketSec).toInt() + 1).coerceAtLeast(1)

        val hasHr = d.hr.any { it > 0 }
        val hasPace = d.pace.any { it in MIN_PACE_SEC..MAX_PACE_SEC }
        val hasCad = d.cadence.any { it > 0 }
        val hasElev = d.elevation.any { it != 0 }
        val hasDist = d.distance.any { it > 0 }
        val hasStride = d.stride.any { it > 0 }
        val hasStance = d.stanceMs.any { it > 0 }
        val hasOsc = d.verticalOscRaw.any { it > 0 }
        val hasBal = d.balanceRaw.any { it > 0 }
        val hasRatio = d.verticalRatioRaw.any { it > 0 }
        val hasPower = d.power.any { it > 0 }

        class Agg {
            val sums = DoubleArray(nb)
            val counts = IntArray(nb)
            fun add(b: Int, v: Double) {
                sums[b] += v
                counts[b]++
            }
            fun addAvg(b: Int, v: Int) {
                if (v > 0) add(b, v.toDouble())
            }
            fun avg(b: Int): Double? = if (counts[b] > 0) sums[b] / counts[b] else null
        }

        val hr = Agg(); val pace = Agg(); val cad = Agg(); val elev = Agg()
        val stride = Agg(); val stance = Agg(); val osc = Agg(); val bal = Agg(); val ratio = Agg(); val power = Agg()
        val dist = DoubleArray(nb) { Double.NaN }
        val bucketHas = BooleanArray(nb)

        val n = ts.size
        for (i in 0 until n) {
            val b = (((ts[i] - first) / 1000) / bucketSec).toInt().coerceIn(0, nb - 1)
            bucketHas[b] = true
            if (hasHr) hr.addAvg(b, at(d.hr, i))
            if (hasPace) {
                val v = at(d.pace, i)
                if (v in MIN_PACE_SEC..MAX_PACE_SEC) pace.add(b, v.toDouble())
            }
            if (hasCad) cad.addAvg(b, at(d.cadence, i))
            if (hasElev) elev.add(b, at(d.elevation, i) / 10.0)
            if (hasDist) {
                val v = at(d.distance, i)
                if (v >= 0) dist[b] = v.toDouble()
            }
            if (hasStride) stride.addAvg(b, at(d.stride, i))
            if (hasStance) stance.addAvg(b, at(d.stanceMs, i))
            if (hasOsc) osc.addAvg(b, at(d.verticalOscRaw, i))
            if (hasBal) bal.addAvg(b, at(d.balanceRaw, i))
            if (hasRatio) ratio.addAvg(b, at(d.verticalRatioRaw, i))
            if (hasPower) power.addAvg(b, at(d.power, i))
        }

        val fields = ArrayList<String>()
        val getters = ArrayList<(Int) -> Double?>()
        fields.add("t_s"); getters.add { b -> (b * bucketSec).toDouble() }
        if (hasHr) { fields.add("hr_bpm"); getters.add { b -> hr.avg(b)?.let { round1(it) } } }
        if (hasPace) { fields.add("pace_s_per_km"); getters.add { b -> pace.avg(b)?.let { round1(it) } } }
        if (hasCad) { fields.add("cadence_spm"); getters.add { b -> cad.avg(b)?.let { round1(it) } } }
        if (hasElev) { fields.add("elev_m"); getters.add { b -> elev.avg(b)?.let { round1(it) } } }
        if (hasDist) { fields.add("dist_m"); getters.add { b -> if (dist[b].isNaN()) null else round1(dist[b]) } }
        if (hasStride) { fields.add("stride_cm"); getters.add { b -> stride.avg(b)?.let { round1(it) } } }
        if (hasStance) { fields.add("stance_ms"); getters.add { b -> stance.avg(b)?.let { round1(it) } } }
        if (hasOsc) { fields.add("vertical_osc_cm"); getters.add { b -> osc.avg(b)?.let { round1(it / 10.0) } } }
        if (hasBal) { fields.add("balance_pct"); getters.add { b -> bal.avg(b)?.let { round1(it / 10.0) } } }
        if (hasRatio) { fields.add("vertical_ratio_pct"); getters.add { b -> ratio.avg(b)?.let { round1(it / 10.0) } } }
        if (hasPower) { fields.add("power_w"); getters.add { b -> power.avg(b)?.let { round1(it) } } }

        val points = JSONArray()
        for (b in 0 until nb) {
            if (!bucketHas[b]) continue
            val row = JSONArray()
            getters.forEach { g ->
                val v = g(b)
                if (v == null || v.isNaN() || v.isInfinite()) row.put(JSONObject.NULL) else row.put(v)
            }
            points.put(row)
        }
        return JSONObject()
            .put("resolution_sec", bucketSec)
            .put("fields", JSONArray(fields))
            .put("points", points)
    }

    /**
     * 由 1Hz 累计距离切出每公里分段（含最后不足 1 公里的尾段）。
     * 不使用原生 SegmentData：实测它只覆盖整段运动的一部分（5.2 km 跑步仅含 1.7 km 摘要），
     * 直接展示会误导；因此统一按逐点距离自行切分，分段均值/最大值均取自逐点样本。
     */
    private fun computeSplits(d: DetailRaw): List<DetailSplit> {
        val out = ArrayList<DetailSplit>()
        val n = d.ts.size
        if (n < 2) return out
        val dist = DoubleArray(n) { i -> d.distance.getOrElse(i) { 0 }.toDouble().coerceAtLeast(0.0) }
        val totalDist = dist.maxOrNull() ?: 0.0
        if (totalDist < MIN_SPLIT_TOTAL_M) return out

        // 距离跨越每个 1000m 边界的时间（线性插值）
        val boundaries = kmCrossingTimes(d)
        val useElev = d.elevation.any { it != 0 }
        var cursor = 0
        var startTs = d.ts[0].toDouble()
        var startDist = 0.0

        fun emit(endTs: Double, endDist: Double, index: Int) {
            val durMs = (endTs - startTs).coerceAtLeast(0.0)
            val durSec = durMs / 1000.0
            val lenM = (endDist - startDist).coerceAtLeast(0.0)
            if (durSec <= 0 || lenM <= 0) return
            var sumHr = 0.0; var cntHr = 0; var maxHr = 0
            var sumCad = 0.0; var cntCad = 0
            var sumStride = 0.0; var cntStride = 0
            var climb = 0.0; var descent = 0.0
            var k = cursor
            // 样本归属：ts[k] ∈ (startTs, endTs]，首段包含起始点
            while (k < n && (d.ts[k] <= endTs + 1.0 || (index == 1 && k == 0))) {
                val hr = d.hr.getOrElse(k) { 0 }
                if (hr > 0) { sumHr += hr; cntHr++; if (hr > maxHr) maxHr = hr }
                val cad = d.cadence.getOrElse(k) { 0 }
                if (cad > 0) { sumCad += cad; cntCad++ }
                val stride = d.stride.getOrElse(k) { 0 }
                if (stride > 0) { sumStride += stride; cntStride++ }
                if (useElev && k > 0) {
                    val de = (d.elevation[k] - d.elevation[k - 1]) / 10.0
                    if (de > 0) climb += de else descent -= de
                }
                k++
            }
            cursor = k.coerceAtMost(n)
            out.add(
                DetailSplit(
                    index = index,
                    distanceM = lenM,
                    durationSec = durSec,
                    paceSecPerKm = if (lenM > 0) durSec / (lenM / 1000.0) else null,
                    avgHr = if (cntHr > 0) sumHr / cntHr else null,
                    maxHr = if (cntHr > 0) maxHr else null,
                    avgCadence = if (cntCad > 0) sumCad / cntCad else null,
                    avgStride = if (cntStride > 0) sumStride / cntStride else null,
                    climbM = if (useElev) climb else null,
                    descentM = if (useElev) descent else null,
                ),
            )
        }

        var idx = 1
        for (bt in boundaries) {
            val endDist = SPLIT_DIST_M * idx
            emit(bt, endDist, idx)
            startTs = bt
            startDist = endDist
            idx++
        }
        // 尾段（不足 1km）：至少 50m 才保留
        if (totalDist - startDist >= MIN_TAIL_SPLIT_M) {
            emit(d.ts.last().toDouble(), totalDist, idx)
        }
        return out
    }

    private fun splitsJson(splits: List<DetailSplit>): JSONArray {
        val arr = JSONArray()
        splits.forEach { s ->
            val o = JSONObject()
                .put("index", s.index)
                .put("duration_sec", round1(s.durationSec))
                .put("distance_m", round1(s.distanceM))
            o.putNum("pace_sec_per_km", s.paceSecPerKm)
            o.putNum("avg_hr_bpm", s.avgHr)
            o.putNum("max_hr_bpm", s.maxHr?.toDouble())
            o.putNum("avg_cadence_spm", s.avgCadence)
            o.putNum("avg_stride_cm", s.avgStride)
            if (s.climbM != null) o.put("climb_m", round1(s.climbM))
            if (s.descentM != null) o.put("descent_m", round1(s.descentM))
            arr.put(o)
        }
        return arr
    }

    private fun buildGps(g: GpsRaw, workoutStartTs: Long): JSONObject? {
        if (g.ts.isEmpty()) return null
        val idx = g.ts.indices.filter { g.lat(it) != 0 && g.lon(it) != 0 }
        if (idx.isEmpty()) return null
        val step = ceil(idx.size / MAX_GPS_POINTS.toDouble()).toInt().coerceAtLeast(1)
        val hasSpeed = idx.any { g.speed(it) > 0f }
        val fields = ArrayList<String>().apply {
            add("t_s"); add("lat"); add("lon")
            if (hasSpeed) add("speed_mps")
        }
        val pts = JSONArray()
        var i = 0
        while (i < idx.size) {
            val k = idx[i]
            val row = JSONArray()
            row.put(round1((g.ts[k] - workoutStartTs) / 1000.0))
            row.put(round(g.lat(k) / 1_000_000.0 * 1_000_000.0) / 1_000_000.0)
            row.put(round(g.lon(k) / 1_000_000.0 * 1_000_000.0) / 1_000_000.0)
            if (hasSpeed) row.put(round(g.speed(k) * 10.0) / 10.0)
            pts.put(row)
            i += step
        }
        return JSONObject()
            .put("point_count", idx.size)
            .put("sampled_count", pts.length())
            .put("fields", JSONArray(fields))
            .put("points", pts)
    }

    // ---------- protobuf 解析（只读所需字段） ----------

    private data class DetailRaw(
        val ts: List<Long>,
        val state: List<Int>,
        val pace: List<Int>,
        val hr: List<Int>,
        val cadence: List<Int>,
        val elevation: List<Int>,
        val distance: List<Int>,
        val stride: List<Int>,
        val stanceMs: List<Int>,
        val verticalOscRaw: List<Int>,
        val balanceRaw: List<Int>,
        val verticalRatioRaw: List<Int>,
        val power: List<Int>,
    )

    private class GpsRaw(
        val ts: List<Long>,
        val latitude: List<Int>,
        val longitude: List<Int>,
        val speed: List<Float>,
    ) {
        fun lat(i: Int): Int = if (i < latitude.size) latitude[i] else 0
        fun lon(i: Int): Int = if (i < longitude.size) longitude[i] else 0
        fun speed(i: Int): Float = if (i < speed.size) speed[i] else 0f
    }

    private data class Parsed(
        val detail: DetailRaw,
        val gps: GpsRaw?,
    )

    private fun parse(pb: ByteArray): Parsed {
        val top = ProtoReader(pb)
        var detailBytes: ByteArray? = null
        var gpsBytes: ByteArray? = null
        while (!top.eof()) {
            val tag = top.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                3 -> gpsBytes = if (wire == 2) top.readBytes() else run { top.skip(wire); null }
                4 -> detailBytes = if (wire == 2) top.readBytes() else run { top.skip(wire); null }
                else -> top.skip(wire)
            }
        }
        val detail = parseDetail(detailBytes ?: throw IllegalStateException("缺少逐点数据"))
        val gps = gpsBytes?.let { parseGps(it) }
        return Parsed(detail, gps)
    }

    private fun parseDetail(b: ByteArray): DetailRaw {
        val r = ProtoReader(b)
        val ts = ArrayList<Long>()
        val state = ArrayList<Int>()
        val pace = ArrayList<Int>()
        val hr = ArrayList<Int>()
        val cadence = ArrayList<Int>()
        val elevation = ArrayList<Int>()
        val distance = ArrayList<Int>()
        val stride = ArrayList<Int>()
        val stance = ArrayList<Int>()
        val osc = ArrayList<Int>()
        val balance = ArrayList<Int>()
        val ratio = ArrayList<Int>()
        val power = ArrayList<Int>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> r.readLongs(ts, wire)
                2 -> r.readInts(state, wire)
                3 -> r.readInts(pace, wire)
                4 -> r.readInts(hr, wire)
                5 -> r.readInts(cadence, wire)
                6 -> r.readInts(elevation, wire)
                7 -> r.readInts(distance, wire)
                8 -> r.readInts(stride, wire)
                9 -> r.readInts(stance, wire)
                10 -> r.readInts(osc, wire)
                11 -> r.readInts(balance, wire)
                12 -> r.readInts(ratio, wire)
                13 -> r.readInts(power, wire)
                else -> r.skip(wire)
            }
        }
        return DetailRaw(ts, state, pace, hr, cadence, elevation, distance, stride, stance, osc, balance, ratio, power)
    }

    private fun parseGps(b: ByteArray): GpsRaw {
        val r = ProtoReader(b)
        val ts = ArrayList<Long>()
        val lat = ArrayList<Int>()
        val lon = ArrayList<Int>()
        val speed = ArrayList<Float>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> r.readLongs(ts, wire)
                2 -> r.readInts(lat, wire)
                3 -> r.readInts(lon, wire)
                5 -> r.readFloats(speed, wire)
                else -> r.skip(wire)
            }
        }
        return GpsRaw(ts, lat, lon, speed)
    }

    private fun at(list: List<Int>, i: Int): Int = if (i < list.size) list[i] else 0

    private class ProtoReader(private val b: ByteArray) {
        private var pos = 0
        fun eof(): Boolean = pos >= b.size
        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                if (pos >= b.size) throw IllegalArgumentException("truncated varint")
                val c = b[pos++].toInt() and 0xFF
                result = result or ((c and 0x7F).toLong() shl shift)
                if (c and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IllegalArgumentException("varint too long")
            }
        }
        fun readTag(): Int = readVarint().toInt()
        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            if (len < 0 || pos + len > b.size) throw IllegalArgumentException("bad length")
            val out = b.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
        fun readFixed32(): Int {
            if (pos + 4 > b.size) throw IllegalArgumentException("truncated fixed32")
            val v = (b[pos].toInt() and 0xFF) or
                ((b[pos + 1].toInt() and 0xFF) shl 8) or
                ((b[pos + 2].toInt() and 0xFF) shl 16) or
                ((b[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> {
                    val len = readVarint().toInt()
                    if (len < 0 || pos + len > b.size) throw IllegalArgumentException("bad skip length")
                    pos += len
                }
                5 -> pos += 4
                else -> throw IllegalArgumentException("unsupported wire $wire")
            }
        }
        fun readInts(out: MutableList<Int>, wire: Int) {
            when (wire) {
                0 -> out.add(readVarint().toInt())
                2 -> {
                    val sub = ProtoReader(readBytes())
                    while (!sub.eof()) out.add(sub.readVarint().toInt())
                }
                else -> skip(wire)
            }
        }
        fun readLongs(out: MutableList<Long>, wire: Int) {
            when (wire) {
                0 -> out.add(readVarint())
                2 -> {
                    val sub = ProtoReader(readBytes())
                    while (!sub.eof()) out.add(sub.readVarint())
                }
                else -> skip(wire)
            }
        }
        fun readFloats(out: MutableList<Float>, wire: Int) {
            when (wire) {
                5 -> out.add(Float.fromBits(readFixed32()))
                2 -> {
                    val sub = readBytes()
                    if (sub.size % 4 != 0) return
                    var i = 0
                    while (i < sub.size) {
                        val bits = (sub[i].toInt() and 0xFF) or
                            ((sub[i + 1].toInt() and 0xFF) shl 8) or
                            ((sub[i + 2].toInt() and 0xFF) shl 16) or
                            ((sub[i + 3].toInt() and 0xFF) shl 24)
                        out.add(Float.fromBits(bits))
                        i += 4
                    }
                }
                else -> skip(wire)
            }
        }
    }

    // ---------- 小工具 ----------

    private fun niceBucket(sec: Int): Int {
        val choices = intArrayOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300, 600)
        return choices.firstOrNull { it >= sec } ?: 600
    }

    private fun round1(v: Double): Double = round(v * 10.0) / 10.0

    private fun JSONObject.putNum(key: String, v: Double?) {
        put(key, if (v == null || v.isNaN() || v.isInfinite()) JSONObject.NULL else round1(v))
    }
}
