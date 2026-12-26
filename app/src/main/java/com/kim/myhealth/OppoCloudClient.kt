package com.kim.myhealth

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * OPPO 健康云端只读客户端（仅读取本人账号数据）。
 *
 * 说明：
 *  - 请求签名：HmacSHA256(httpSecret, canonical)；httpSecret 由本地构建配置中的常量派生。
 *  - 请求所需的应用标识与密钥不随开源仓库分发：需在 `local.properties` 或环境变量中自行配置
 *    `OPPO_*`（见 `local.properties.example`），未配置时同步会返回 NOT_CONFIGURED。
 *  - 只读取本人账号下的健康数据，不上传、不修改云端任何内容。
 *  - 该接口并非 OPPO 官方公开 API，使用前请自行评估第三方服务条款与账号风险。
 *
 * 凭证（token / token_auth_id / ssoid）使用 Android Keystore 加密保存在本设备，
 * 由用户自行获取凭证后导入（设置页粘贴，或放到 import/oppo_cloud_auth.json）。
 */
object OppoCloudClient {
    private const val TAG = "MyHealthOppo"
    private const val HOST = "https://sport.health.heytapmobi.com/sporthealth/"
    private const val APP_PACKAGE = "com.heytap.health"
    private const val APP_VERSION = "6093700"
    private const val VERSION_NAME = "6.9.37_a7d98c1_260920"
    private const val DELTA = 0x9E3779B9.toInt()

    /** 本地构建是否提供了 OPPO 云端同步所需的全部协议常量。 */
    val isConfigured: Boolean
        get() = listOf(
            BuildConfig.OPPO_APP_ID,
            BuildConfig.OPPO_APP_KEY_VERSION,
            BuildConfig.OPPO_DYN,
            BuildConfig.OPPO_STAT,
            BuildConfig.OPPO_ENC,
            BuildConfig.OPPO_SPORT_RSA_PUB,
        ).all { it.isNotBlank() }

    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
    private val JSON_MEDIA = "application/json; charset=UTF-8".toMediaType()
    private val random = SecureRandom()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    class OppoCloudException(val code: String?, message: String) : Exception(message)

    data class Credential(
        val token: String,
        val tokenAuthId: String,
        val ssoid: String,
        val expMs: Long = 0L,
    )

    // ---------- 凭据存储（Android Keystore 加密） ----------

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        "oppo_cloud_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun loadCredential(context: Context): Credential? = runCatching {
        val p = prefs(context)
        val token = p.getString("token", null) ?: return null
        val tid = p.getString("token_auth_id", null) ?: return null
        val ssoid = p.getString("ssoid", null) ?: return null
        if (token.isBlank() || tid.isBlank() || ssoid.isBlank()) return null
        Credential(token, tid, ssoid, p.getLong("exp_ms", 0L))
    }.getOrNull()

    fun saveCredential(context: Context, cred: Credential) {
        prefs(context).edit()
            .putString("token", cred.token)
            .putString("token_auth_id", cred.tokenAuthId)
            .putString("ssoid", cred.ssoid)
            .putLong("exp_ms", cred.expMs)
            .apply()
    }

    fun clearCredential(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun isExpired(cred: Credential, now: Long = System.currentTimeMillis()): Boolean =
        cred.expMs > 0L && cred.expMs < now

    /** 解析 auth.json / 粘贴文本：至少包含 token、token_auth_id、ssoid 三个字段。 */
    fun parseCredential(text: String): Credential? = runCatching {
        val o = JSONObject(text.trim())
        fun field(name: String): String {
            if (!o.has(name) || o.isNull(name)) return ""
            return o.opt(name)?.toString()?.trim().orEmpty()
        }
        val token = field("token")
        val tid = field("token_auth_id")
        val ssoid = field("ssoid")
        if (token.isBlank() || tid.isBlank() || ssoid.isBlank()) return null
        val exp = o.opt("access_token_exp")?.toString()?.toLongOrNull() ?: 0L
        Credential(token, tid, ssoid, exp)
    }.getOrNull()

    private fun importFile(context: Context) =
        File(context.getExternalFilesDir(null), "import/oppo_cloud_auth.json")

    /**
     * 读取 import/oppo_cloud_auth.json（电脑端 `adb push` 放置）：成功则写入加密存储并删除该文件。
     * 随后返回当前生效凭证（优先刚导入的）。
     */
    fun loadOrImportCredential(context: Context): Credential? {
        val file = importFile(context)
        if (file.exists()) {
            val parsed = runCatching { parseCredential(file.readText()) }.getOrNull()
            if (parsed != null) {
                saveCredential(context, parsed)
                runCatching { file.delete() }
                Log.d(TAG, "imported credential from file")
                return parsed
            } else {
                Log.w(TAG, "import file invalid; ignored")
            }
        }
        return loadCredential(context)
    }

    // ---------- 签名 ----------

    private fun toWords(b: ByteArray, includeLen: Boolean): IntArray {
        val n = (b.size + 3) / 4
        val v = IntArray(if (includeLen) n + 1 else n)
        if (includeLen) v[n] = b.size
        for (i in b.indices) {
            v[i ushr 2] = v[i ushr 2] or ((b[i].toInt() and 0xFF) shl ((i and 3) shl 3))
        }
        return v
    }

    private fun fromWords(v: IntArray, hasLen: Boolean): ByteArray {
        val ln = if (hasLen) v[v.size - 1] else v.size * 4
        val n = if (hasLen) v.size - 1 else v.size
        val outLen = minOf(ln, n * 4)
        return ByteArray(outLen) { i -> ((v[i ushr 2] ushr ((i and 3) shl 3)) and 0xFF).toByte() }
    }

    private fun mx(sum: Int, y: Int, z: Int, p: Int, e: Int, k: IntArray): Int =
        ((sum xor y) + (k[(p and 3) xor e] xor z)) xor
            (((z ushr 5) xor (y shl 2)) + ((y ushr 3) xor (z shl 4)))

    private fun xxteaDecrypt(data: ByteArray, key: ByteArray): ByteArray {
        // 密文本身含长度字（加密时 include_length=True），解密时数据数组不再追加长度槽
        val v = toWords(data, false)
        val k = toWords(key.copyOf(16), false)
        val n = v.size - 1
        var sum = (52 / (n + 1) + 6) * DELTA
        while (sum != 0) {
            val e = (sum ushr 2) and 3
            var p = n
            var y = v[0]
            while (p > 0) {
                val z = v[p - 1]
                y = v[p] - mx(sum, y, z, p, e, k)
                v[p] = y
                p--
            }
            y = v[0] - mx(sum, y, v[n], 0, e, k)
            v[0] = y
            sum -= DELTA
        }
        return fromWords(v, true)
    }

    private val httpSecret: ByteArray by lazy {
        // 按较短长度交错拼接 DYN/STAT，取前 16 字节做 XXTEA 密钥
        val dyn = BuildConfig.OPPO_DYN
        val stat = BuildConfig.OPPO_STAT
        val sb = StringBuilder()
        for (i in 0 until minOf(dyn.length, stat.length)) {
            sb.append(dyn[i]).append(stat[i])
        }
        val key = sb.toString().toByteArray(Charsets.UTF_8)
        xxteaDecrypt(Base64.decode(BuildConfig.OPPO_ENC, Base64.DEFAULT), key)
    }

    private fun sign(headers: Map<String, String>, body: String): String {
        val m = sortedMapOf<String, String>()
        m.putAll(headers)
        m["os-type"] = "1"
        m["lang"] = "zh-CN"
        m["risk-sign"] = "2"
        var canonical = m.entries.joinToString("&") { "${it.key}=${it.value}" }
        if (body.isNotEmpty()) {
            canonical += body.replace(" ", "").replace("\n", "").replace("\r", "")
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(httpSecret, "HmacSHA256"))
        return Base64.encodeToString(mac.doFinal(canonical.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun nonce(): String {
        val b = ByteArray(16)
        random.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    // ---------- 请求 ----------

    fun post(path: String, body: JSONObject, cred: Credential): JSONObject {
        if (!isConfigured) {
            throw OppoCloudException("NOT_CONFIGURED", "此构建未配置 OPPO 云端同步（需在 local.properties 或环境变量中设置 OPPO_*，见 local.properties.example）")
        }
        val bodyStr = body.toString()
        val nonce = nonce()
        val ts = System.currentTimeMillis().toString()
        val signed = linkedMapOf(
            "appid" to BuildConfig.OPPO_APP_ID,
            "app-package" to APP_PACKAGE,
            "nonce" to nonce,
            "timestamp" to ts,
            "token" to cred.token,
            "token-auth-id" to cred.tokenAuthId,
            "app-version" to APP_VERSION,
        )
        val sig = sign(signed, bodyStr)
        val req = Request.Builder()
            .url(HOST + path)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("User-Agent", "okhttp/4.9.3.7")
            .header("app-key-version", BuildConfig.OPPO_APP_KEY_VERSION)
            .header("app-package", APP_PACKAGE)
            .header("appid", BuildConfig.OPPO_APP_ID)
            .header("app-version", APP_VERSION)
            .header("versionName", VERSION_NAME)
            .header("lang", "zh-CN")
            .header("os-type", "1")
            .header("risk-sign", "2")
            .header("t-route-tag", "")
            .header("nonce", nonce)
            .header("timestamp", ts)
            .header("token", cred.token)
            .header("token-auth-id", cred.tokenAuthId)
            .header("signature", sig)
            .post(bodyStr.toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OppoCloudException(resp.code.toString(), "HTTP ${resp.code}")
            }
            return runCatching { JSONObject(text) }
                .getOrElse { throw OppoCloudException(null, "响应不是 JSON") }
        }
    }

    private fun errorCode(resp: JSONObject): Int =
        resp.opt("errorCode")?.toString()?.toIntOrNull() ?: -1

    private fun errorMessage(resp: JSONObject): String =
        (resp.opt("message") ?: resp.opt("errorMsg") ?: "").toString()

    private fun checkOk(resp: JSONObject, what: String) {
        val code = errorCode(resp)
        if (code != 0) {
            val msg = errorMessage(resp)
            throw OppoCloudException(code.toString(), "$what 失败（errorCode=$code${if (msg.isNotBlank()) "，$msg" else ""}）")
        }
    }

    // ---------- 响应解析辅助 ----------

    private fun records(body: Any?): List<JSONObject> {
        if (body == null || body == JSONObject.NULL) return emptyList()
        if (body is JSONArray) {
            return (0 until body.length()).mapNotNull { body.optJSONObject(it) }
        }
        if (body is JSONObject) {
            for (key in listOf("dataList", "recordList", "resultList", "detailList", "list")) {
                val arr = body.optJSONArray(key)
                if (arr != null) return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            }
            return if (body.length() > 0) listOf(body) else emptyList()
        }
        return emptyList()
    }

    /** 服务端 hasMore 有时返回整数 1/0，Android 的 optBoolean 只认布尔值，这里兼容多种形态。 */
    private fun morePages(body: Any?): Boolean {
        val o = body as? JSONObject ?: return false
        return when (val v = o.opt("hasMore")) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v == "1" || v.equals("true", ignoreCase = true)
            else -> false
        }
    }

    private fun versionValues(body: Any?): List<Long> {
        val out = mutableListOf<Long>()
        fun add(v: Any?) {
            if (v == null || v == JSONObject.NULL) return
            v.toString().toLongOrNull()?.let { out.add(it) }
        }
        when (body) {
            is JSONArray -> for (i in 0 until body.length()) add(body.opt(i))
            is JSONObject -> {
                val l1 = body.optJSONArray("modifiedTimestampList")
                val l2 = body.optJSONArray("modifiedTime")
                when {
                    l1 != null -> for (i in 0 until l1.length()) add(l1.opt(i))
                    l2 != null -> for (i in 0 until l2.length()) add(l2.opt(i))
                    else -> records(body).forEach { row ->
                        val v = if (row.has("modifiedTimestamp") && !row.isNull("modifiedTimestamp")) row.opt("modifiedTimestamp")
                        else row.opt("modifiedTime")
                        add(v)
                    }
                }
            }
        }
        return out
    }

    /** 记录归属日期（北京时间 yyyy-MM-dd）。 */
    fun payloadDate(item: JSONObject): String? {
        for (key in listOf("date", "dataCreatedTimestamp", "startTimestamp", "measurementTime", "timestamp", "modifiedTimestamp", "modifiedTime")) {
            if (!item.has(key) || item.isNull(key)) continue
            val raw = item.opt(key)
            if (key == "date") {
                val s = raw?.toString()?.trim() ?: continue
                if (s.length == 8 && s.all { it.isDigit() }) return "${s.substring(0, 4)}-${s.substring(4, 6)}-${s.substring(6, 8)}"
                if (s.length == 10 && s[4] == '-') return s
            }
            var ts = raw?.toString()?.toLongOrNull() ?: continue
            if (ts <= 0) continue
            if (ts < 100_000_000_000L) ts *= 1000
            return Instant.ofEpochMilli(ts).atZone(BEIJING).toLocalDate().toString()
        }
        return null
    }

    // ---------- 版本接口通用逻辑 ----------

    /** 单次增量拉取结果：items 为本次新增/被修改的原始记录；cursor 为已处理到的最大版本时间戳（null=无新版本）。 */
    data class Fetched(val items: List<JSONObject>, val cursor: Long?)

    /** 统计接口单次查询允许的时间跨度上限约 120 天（365 天报 23103），这里统一按 30 天分块。 */
    private const val STAT_CHUNK_MS = 30L * 24 * 60 * 60 * 1000

    /**
     * 拉取版本号列表：modifiedTimestamp/field 为「严格大于」下界（实测 since=max 返回空），
     * 因此可把上次同步到的最大版本作为游标，实现真正的增量。
     */
    private fun fetchVersions(
        path: String,
        cred: Credential,
        queryFlag: Int?,
        since: Long,
        field: String = "modifiedTimestamp",
    ): List<Long> {
        val values = mutableListOf<Long>()
        var cursor = since
        for (round in 0 until 100) {
            val req = JSONObject().put(field, cursor)
            if (queryFlag != null) req.put("queryFlag", queryFlag)
            val resp = post(path, req, cred)
            checkOk(resp, path)
            val body = resp.opt("body")
            val page = versionValues(body)
            if (page.isEmpty()) break
            values.addAll(page)
            val next = page.max()
            if (next <= cursor || !morePages(body)) break
            cursor = next
        }
        return values.sorted().distinct()
    }

    private fun fetchStatRange(
        endpoint: String,
        cred: Credential,
        startTs: Long,
        endTs: Long,
        out: MutableList<JSONObject>,
    ) {
        var start = startTs
        for (round in 0 until 100) {
            val req = JSONObject()
                .put("queryFlag", 0)
                .put("startModifiedTimestamp", start)
                .put("endModifiedTimestamp", endTs)
            val resp = post(endpoint, req, cred)
            checkOk(resp, endpoint)
            val body = resp.opt("body")
            val page = records(body)
            out.addAll(page)
            if (!morePages(body) || page.isEmpty()) break
            val pageVersions = page.mapNotNull { row ->
                val v = if (row.has("modifiedTimestamp") && !row.isNull("modifiedTimestamp")) row.opt("modifiedTimestamp")
                else row.opt("modifiedTime")
                v?.toString()?.toLongOrNull()
            }
            if (pageVersions.isEmpty()) break
            val nextStart = pageVersions.max() + 1
            if (nextStart <= start || nextStart >= endTs) break
            start = nextStart
        }
    }

    private fun fetchVersionedStats(versionPath: String, endpoint: String, cred: Credential, since: Long): Fetched {
        val versions = fetchVersions(versionPath, cred, 0, since)
        if (versions.isEmpty()) return Fetched(emptyList(), null)
        val items = mutableListOf<JSONObject>()
        // 服务端 endModifiedTimestamp 是开区间上界（start == end 时返回空），必须 +1 才能覆盖最新版本
        val end = versions.max() + 1
        var chunkStart = versions.min()
        while (chunkStart < end) {
            val chunkEnd = minOf(chunkStart + STAT_CHUNK_MS, end)
            fetchStatRange(endpoint, cred, chunkStart, chunkEnd, items)
            chunkStart = chunkEnd
        }
        return Fetched(items, end - 1)
    }

    private fun fetchVersionedSingle(
        versionPath: String,
        endpoint: String,
        cred: Credential,
        since: Long,
        detailField: String = "modifiedTimestamp",
        detailQueryFlag: Int? = null,
        detailFilter: ((Long) -> Boolean)? = null,
    ): Fetched {
        val versions = fetchVersions(versionPath, cred, 0, since)
        if (versions.isEmpty()) return Fetched(emptyList(), null)
        val items = mutableListOf<JSONObject>()
        for (ts in versions) {
            if (detailFilter != null && !detailFilter(ts)) continue
            val req = JSONObject().put(detailField, ts)
            if (detailQueryFlag != null) req.put("queryFlag", detailQueryFlag)
            var resp = runCatching { post(endpoint, req, cred) }.getOrNull()
            if (resp == null || errorCode(resp) != 0) {
                // 单条失败重试一次；仍失败则跳过，不阻塞后续版本和游标推进
                resp = runCatching { post(endpoint, req, cred) }.getOrNull()
            }
            if (resp == null || errorCode(resp) != 0) {
                Log.w(TAG, "detail failed $endpoint ts=$ts code=${resp?.let { errorCode(it) }}")
                continue
            }
            items.addAll(records(resp.opt("body")))
        }
        return Fetched(items, versions.max())
    }

    // ---------- 各指标拉取（均为游标增量：只返回 modified > since 的记录） ----------

    fun fetchStepsStat(cred: Credential, since: Long): Fetched = fetchVersionedStats(
        "v2/c2s/sport/steps/queryStepsStatVersionList",
        "v1/c2s/sport/steps/pullStatVersionPageData", cred, since,
    )

    fun fetchSleep(cred: Credential, since: Long): Fetched {
        val versions = fetchVersions("v3/c2s/health/sleep/querySleepDayStatVersion", cred, 0, since)
        if (versions.isEmpty()) return Fetched(emptyList(), null)
        val items = mutableListOf<JSONObject>()
        for (ts in versions) {
            val resp = runCatching {
                post(
                    "v5/c2s/health/sleep/querySleepDayStatData",
                    JSONObject().put("queryFlag", 1).put("modifiedTimestamp", ts), cred,
                )
            }.getOrNull()
            if (resp != null && errorCode(resp) == 0) items.addAll(records(resp.opt("body")))
            else Log.w(TAG, "sleep detail ts=$ts failed")
        }
        return Fetched(items, versions.max())
    }

    fun fetchSleepStat(cred: Credential, since: Long): Fetched = fetchVersionedStats(
        "v3/c2s/health/sleep/querySleepStatVersionList",
        "v5/c2s/health/sleep/pullStatVersionPageData", cred, since,
    )

    fun fetchSleepIndex(cred: Credential, since: Long): Fetched = fetchVersionedSingle(
        "v3/c2s/health/sleep/querySleepIndexStatVersion",
        "v5/c2s/health/sleep/querySleepIndexStatData", cred, since,
    )

    fun fetchSleepHrStat(cred: Credential, since: Long): Fetched = fetchVersionedSingle(
        "v3/c2s/health/sleep/querySleepHeartRateStatVersion",
        "v1/c2s/health/sleep/querySleepHeartRateStatData", cred, since,
    )

    fun fetchHeartRateStat(cred: Credential, since: Long): Fetched = fetchVersionedStats(
        "v3/c2s/health/heartRate/queryHeartRateStatVersionList",
        "v5/c2s/health/heartRate/pullStatVersionPageData", cred, since,
    )

    fun fetchBloodOxygenStat(cred: Credential, since: Long): Fetched = fetchVersionedStats(
        "v3/c2s/health/bloodOxygen/queryBloodOxygenStatVersionList",
        "v5/c2s/health/bloodOxygen/pullStatVersionPageData", cred, since,
    )

    fun fetchPhysicalMentalStat(cred: Credential, since: Long): Fetched = fetchVersionedStats(
        "v4/c2s/health/physical/mental/queryPhysicalMentalHealthStatVersionList",
        "v5/c2s/health/physical/mental/pullStatVersionPageData", cred, since,
    )

    /**
     * 身心状态明细（30 分钟采样）。仅用于睡眠 HRV 的兜底值，历史补齐时可只拉最近几天的明细
     * （[recentSinceTs] 不为空时跳过更早的版本，但游标仍推进到最新，避免下次重复拉历史）。
     */
    fun fetchPhysicalMentalDetail(cred: Credential, since: Long, recentSinceTs: Long? = null): Fetched =
        fetchVersionedSingle(
            "v4/c2s/health/physical/mental/queryPhysicalMentalHealthDetailVersion",
            "v5/c2s/health/physical/mental/queryPhysicalMentalHealthDetailData",
            cred, since, detailQueryFlag = 1,
            detailFilter = if (recentSinceTs != null) { ts -> ts >= recentSinceTs } else null,
        )

    fun fetchWristTemperature(cred: Credential, since: Long): Fetched {
        val versions = fetchVersions("v4/c2s/health/wrist/temperature/queryWristTemperatureStatVersion", cred, 0, since)
        if (versions.isEmpty()) return Fetched(emptyList(), null)
        val items = mutableListOf<JSONObject>()
        // 同样按开区间上界处理：+1 才能包含最新版本
        val end = versions.max() + 1
        var chunkStart = versions.min()
        while (chunkStart < end) {
            val chunkEnd = minOf(chunkStart + STAT_CHUNK_MS, end)
            val resp = post(
                "v5/c2s/health/wrist/temperature/pullStatVersionPageData",
                JSONObject().put("startModifiedTimestamp", chunkStart).put("endModifiedTimestamp", chunkEnd), cred,
            )
            checkOk(resp, "wrist temperature")
            val arr = (resp.opt("body") as? JSONObject)?.optJSONArray("dataList")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items.add(it) }
            chunkStart = chunkEnd
        }
        return Fetched(items, end - 1)
    }

    fun fetchBreathRate(cred: Credential, since: Long): Fetched = fetchVersionedSingle(
        "v3/c2s/health/breathRate/queryBreathRateDetailVersion",
        "v5/c2s/health/breathRate/queryBreathRateDetailData", cred, since,
    )

    fun fetchSnoreStat(cred: Credential, since: Long): Fetched = fetchVersionedSingle(
        "v2/c2s/health/snore/querySnoreStatVersion",
        "v5/c2s/health/snore/querySnoreStatData", cred, since,
    )

    /**
     * 手机使用统计：服务端忽略 date 参数，固定返回最近 30 天的记录，
     * 因此每次同步只请求 queryFlag 0/1 各一次（不再按天循环）。
     */
    fun fetchAppUsage(cred: Credential): List<JSONObject> {
        val dateInt = java.time.LocalDate.now(BEIJING).format(DateTimeFormatter.BASIC_ISO_DATE).toInt()
        val items = mutableListOf<JSONObject>()
        for (flag in listOf(0, 1)) {
            val resp = runCatching {
                post("v5/c2s/health/pullAppUsageStatPageList", JSONObject().put("date", dateInt).put("queryFlag", flag), cred)
            }.getOrNull()
            if (resp != null && errorCode(resp) == 0) items.addAll(records(resp.opt("body")))
        }
        return items
    }

    fun fetchSportStat(cred: Credential, since: Long): Fetched {
        val versions = fetchVersions("v3/c2s/sport/data/querySportStatVersion", cred, 0, since, field = "modifiedTime")
        if (versions.isEmpty()) return Fetched(emptyList(), null)
        val items = mutableListOf<JSONObject>()
        for (ts in versions) {
            val resp = runCatching {
                post("v3/c2s/sport/data/querySportStatData", JSONObject().put("modifiedTime", ts), cred)
            }.getOrNull()
            if (resp != null && errorCode(resp) == 0) items.addAll(records(resp.opt("body")))
            else Log.w(TAG, "sport stat ts=$ts failed")
        }
        return Fetched(items, versions.max())
    }

    // ---------- 运动记录列表（只拉版本列表与逐版本概要，不下载详情文件） ----------

    /** 一次性同步口令及其 RSA 密文：两者必须成对使用（详情文件的密钥用它解开）。 */
    data class SyncKey(val localPw: String, val encryptKeyEnc: String)

    /**
     * 生成一次同步用的一次性口令并加密：localPW = UUID 去横线（32 位 hex），
     * encryptKeyEnc = Base64(RSA/ECB/PKCS1(UTF8(Base64(localPW))))。
     * 公钥来自本地构建配置 `OPPO_SPORT_RSA_PUB`（仅加密一次性随机口令，仓库不包含该值）。
     */
    fun newSyncKey(): SyncKey {
        val pubKey = BuildConfig.OPPO_SPORT_RSA_PUB
        if (pubKey.isBlank()) {
            throw OppoCloudException("NOT_CONFIGURED", "此构建未配置 OPPO_SPORT_RSA_PUB（见 local.properties.example）")
        }
        val localPw = UUID.randomUUID().toString().replace("-", "")
        val pub = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.decode(pubKey, Base64.DEFAULT)))
        val b64Pw = Base64.encodeToString(localPw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pub)
        val encrypted = Base64.encodeToString(cipher.doFinal(b64Pw.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return SyncKey(localPw, encrypted)
    }

    /** 兼容只拉概要的调用方：内部生成随机口令，只返回密文。 */
    fun newEncryptKeyEnc(): String = newSyncKey().encryptKeyEnc

    data class SportVersionPage(val versions: List<Long>, val hasMore: Boolean, val maxVersion: Long)

    /**
     * 运动记录版本列表（分页）：body.modifiedTime 为版本号数组，请求 modifiedTime 为「严格大于」下界；
     * hasMore=1 时由调用方把下界推进到本页最大值继续翻（官方 repeatUntil 同逻辑）。
     */
    fun fetchSportRecordVersionPage(cred: Credential, modifiedTime: Long): SportVersionPage {
        val resp = post(
            "v3/c2s/sport/data/querySportRecordVersion",
            JSONObject().put("modifiedTime", modifiedTime).put("queryFlag", 0),
            cred,
        )
        checkOk(resp, "querySportRecordVersion")
        val body = resp.opt("body")
        val page = versionValues(body)
        return SportVersionPage(page, morePages(body), page.maxOrNull() ?: modifiedTime)
    }

    /**
     * 取单条运动记录的云端概要（body.resultList[0]）：包含 metaData JSON、起止时间、del/display 等。
     * 只读概要，不请求 preSign.ocsUrl，不下载也不解密 .pbce 详情文件。
     */
    fun fetchSportRecordMeta(cred: Credential, modifiedTime: Long, encryptKeyEnc: String): JSONObject? {
        val resp = post(
            "v5/c2s/sport/data/queryFileSportRecordData",
            JSONObject().put("modifiedTime", modifiedTime).put("encryptKeyEnc", encryptKeyEnc),
            cred,
        )
        checkOk(resp, "queryFileSportRecordData")
        return records(resp.opt("body")).firstOrNull()
    }

    /** 把时间戳（毫秒）格式化为北京时间 HH:mm。 */
    fun formatClock(tsMs: Double): String? = runCatching {
        Instant.ofEpochMilli(tsMs.toLong()).atZone(BEIJING).format(TIME_FMT)
    }.getOrNull()
}
