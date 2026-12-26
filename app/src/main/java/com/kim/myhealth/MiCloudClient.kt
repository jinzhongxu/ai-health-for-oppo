package com.kim.myhealth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 米家体重秤 / 体脂秤云端只读客户端。
 * 协议参考开源实现：SmartScaleConnect / ha-xiaomi-scale-cloud / xiaomi-s400 (MIT)。
 * 仅访问用户主动扫码授权后本人账号下的测量记录；不上传、不写米家云。
 * 设备不写死型号：列出账号下所有秤类设备，由用户选择并记忆；体重秤与 BIA 体脂秤都可接入。
 */
object MiCloudClient {
    private const val PREFIX = "&&&START&&&"
    private const val HISTORY_PATH = "/eco/common/scale/getUserDataByPage"
    private const val UA = "APP/com.xiaomi.mihome APPV/11.9.705"
    /** 仅用于排序：已知支持 BIA 体成分的型号优先展示，不作为接入白名单。 */
    private val BIA_HINT_MODELS = setOf("yunmai.scales.ms103", "yunmai.scales.ms104", "yunmai.scales.ms107")
    /** 设备列表 / 通用查询使用的 MIoT 请求型号头（不代表账号下必须有该型号）。 */
    private const val GENERIC_MODEL_HEADER = "yunmai.scales.ms103"

    private val noCookieClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val cookieClient = OkHttpClient.Builder()
        .cookieJar(NoOpCookieJar())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    /** 简化的内存 CookieJar，仅用于 serviceLogin -> sts 的重定向链路 */
    private class NoOpCookieJar : CookieJar {
        private val store = mutableListOf<Cookie>()
        override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<Cookie>) {
            synchronized(store) {
                cookies.forEach { c -> store.removeAll { it.name == c.name && it.domain == c.domain }; store.add(c) }
            }
        }
        override fun loadForRequest(url: okhttp3.HttpUrl): List<Cookie> = synchronized(store) {
            store.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
        }
        fun clear() = synchronized(store) { store.clear() }
        fun all(): List<Cookie> = synchronized(store) { store.toList() }
    }

    data class Credential(val userId: String, val passToken: String)
    data class QrSession(
        val qrUrl: String,
        val loginUrl: String,
        val pollUrl: String,
        val expiresAtMs: Long,
        val bitmap: Bitmap,
    )
    data class DeviceInfo(val did: String, val model: String, val name: String) {
        /** 展示名：优先米家 App 里给设备起的名字，没有则退回型号。 */
        val label: String get() = name.ifBlank { model }

        fun toJson(): String = JSONObject().apply {
            put("did", did)
            put("model", model)
            put("name", name)
        }.toString()

        companion object {
            fun fromJson(raw: String?): DeviceInfo? {
                if (raw.isNullOrBlank()) return null
                return runCatching {
                    val o = JSONObject(raw)
                    val did = o.optString("did")
                    val model = o.optString("model")
                    if (did.isBlank() || model.isBlank()) null
                    else DeviceInfo(did, model, o.optString("name", model))
                }.getOrNull()
            }
        }
    }

    data class Measurement(
        val did: String,
        val model: String,
        val timestampMs: Long,
        val profileId: String,
        val profileName: String,
        val weightKg: Double?,
        val bmi: Double?,
        val bodyFatPct: Double?,
        val fatMassKg: Double?,
        val muscleMassKg: Double?,
        val musclePct: Double?,
        val skeletalMuscleKg: Double?,
        val bodyWaterPct: Double?,
        val bodyWaterKg: Double?,
        val boneMassKg: Double?,
        val boneMassPct: Double?,
        val proteinPct: Double?,
        val proteinMassKg: Double?,
        val visceralFat: Double?,
        val bmrKcal: Double?,
        val metabolicAge: Double?,
        val bodyScore: Double?,
        val fatFreeMassKg: Double?,
        val impedanceOhm: Double?,
        val impedanceLowOhm: Double?,
        val heartRateBpm: Double?,
        /** 设备在米家 App 中的名字（可能为空）；用于导出与页面展示。 */
        val deviceName: String = "",
    ) {
        val instant: Instant get() = Instant.ofEpochMilli(timestampMs)
    }

    class MiException(message: String) : Exception(message)

    // ---------- 凭据存储（Android Keystore 加密） ----------

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        "mi_cloud_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun loadCredential(context: Context): Credential? {
        val p = prefs(context)
        val uid = p.getString("userId", null) ?: return null
        val token = p.getString("passToken", null) ?: return null
        return Credential(uid, token)
    }

    fun saveCredential(context: Context, cred: Credential) {
        // 换了账号或重新授权时清掉已选设备，重新从该账号的设备列表里选择
        prefs(context).edit()
            .putString("userId", cred.userId)
            .putString("passToken", cred.passToken)
            .remove("device")
            .apply()
    }

    fun clearCredential(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /** 上次选定的米家秤设备（随账号凭据一起加密保存；清除授权时一并删除）。 */
    fun loadSelectedDevice(context: Context): DeviceInfo? = runCatching {
        DeviceInfo.fromJson(prefs(context).getString("device", null))
    }.getOrNull()

    fun saveSelectedDevice(context: Context, device: DeviceInfo) {
        prefs(context).edit().putString("device", device.toJson()).apply()
    }

    fun clearSelectedDevice(context: Context) {
        prefs(context).edit().remove("device").apply()
    }

    // ---------- 扫码登录 ----------

    fun createQrSession(): QrSession {
        val url = okhttp3.HttpUrl.Builder()
            .scheme("https").host("account.xiaomi.com").encodedPath("/longPolling/loginUrl")
            .addQueryParameter("_qrsize", "480")
            .addQueryParameter("qs", "%3Fsid%3Dxiaomiio%26_json%3Dtrue")
            .addQueryParameter("callback", "https://sts.api.io.mi.com/sts")
            .addQueryParameter("_hasLogo", "false")
            .addQueryParameter("sid", "xiaomiio")
            .addQueryParameter("serviceParam", "")
            .addQueryParameter("_locale", "zh_CN")
            .addQueryParameter("_dc", System.currentTimeMillis().toString())
            .build()
        val json = getJson(noCookieClient, url.toString())
        val qrUrl = requireHttps(json, "qr")
        val loginUrl = requireHttps(json, "loginUrl")
        val pollUrl = requireHttps(json, "lp")
        val timeout = json.optDouble("timeout", 0.0)
        if (timeout <= 0 || timeout > 3600) throw MiException("二维码超时参数异常")
        return QrSession(
            qrUrl = qrUrl,
            loginUrl = loginUrl,
            pollUrl = pollUrl,
            expiresAtMs = System.currentTimeMillis() + (timeout * 1000).toLong(),
            bitmap = downloadQrBitmap(qrUrl),
        )
    }

    /** 服务端 qr 字段本身就是登录二维码 PNG 图片地址，直接下载展示；不可把 URL 文本再编码成码 */
    private fun downloadQrBitmap(qrUrl: String): Bitmap {
        noCookieClient.newCall(Request.Builder().url(qrUrl).get().build()).execute().use { resp ->
            if (resp.code != 200) throw MiException("获取二维码图片失败 HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: throw MiException("二维码图片为空")
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw MiException("二维码图片解析失败")
        }
    }

    /** 返回 null 表示尚未扫码确认；非 null 为登录凭据 */
    fun pollQr(session: QrSession): Credential? {
        if (System.currentTimeMillis() >= session.expiresAtMs) throw MiException("二维码已过期，请重新获取")
        val resp = try {
            noCookieClient.newCall(
                Request.Builder().url(session.pollUrl).get().build(),
            ).execute()
        } catch (_: java.io.IOException) {
            // 长轮询期间偶发连接中断/超时属正常，交给上层延时重试
            return null
        }
        val json = resp.use { r: Response ->
            if (r.code == 401 || r.code == 403) throw MiException("授权被拒绝")
            if (r.code != 200) throw MiException("轮询失败 HTTP ${r.code}")
            parseJson(r.body?.string() ?: "")
        }
        val code = json.optInt("code", 0)
        if (code == 70016 || code == 70017) throw MiException("二维码已失效，请重新获取")
        val uid = json.opt("userId")?.toString()
        val token = json.optString("passToken", json.optString("pass_token"))
        if (uid.isNullOrBlank() || !uid.all(Char::isDigit) || token.isBlank()) return null
        if (token.any { it.code < 33 || it.code > 126 || it == ';' }) throw MiException("凭据格式异常")
        return Credential(uid, token)
    }

    private fun requireHttps(json: JSONObject, key: String): String {
        val value = json.optString(key)
        val u = runCatching { value.toHttpUrl() }.getOrNull()
            ?: throw MiException("服务端返回的地址异常")
        val host = u.host
        if (u.scheme != "https" || u.port != 443 ||
            !(host == "xiaomi.com" || host == "mi.com" || host.endsWith(".xiaomi.com") || host.endsWith(".mi.com"))
        ) throw MiException("服务端返回的地址不在小米域内")
        return value
    }

    fun bitmapToPng(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    // ---------- 小米云服务会话（RC4 + SHA1 签名） ----------

    private class Session(val ssecurity: ByteArray, val userId: String, val serviceToken: String)
    private var cachedSession: Pair<Credential, Session>? = null

    private fun getSession(cred: Credential): Session {
        cachedSession?.let { (c, s) -> if (c == cred) return s }
        val jar = cookieClient.cookieJar as NoOpCookieJar
        repeat(3) { attempt ->
            jar.clear()
            val r1 = cookieClient.newCall(
                Request.Builder()
                    .url("https://account.xiaomi.com/pass/serviceLogin?_json=true&sid=xiaomiio")
                    .header("Cookie", "userId=${cred.userId}; passToken=${cred.passToken}")
                    .header("User-Agent", UA)
                    .get().build(),
            ).execute()
            val j1 = r1.use { parseJson(it.body?.string() ?: "") }
            val loc = requireHttps(j1, "location")
            val sec = Base64.getDecoder().decode(j1.optString("ssecurity"))
            if (sec.size !in 5..256) throw MiException("ssecurity 长度异常")
            val uid = j1.optString("userId", cred.userId)

            val r2: Response = cookieClient.newCall(
                Request.Builder()
                    .url(loc)
                    .header("User-Agent", UA)
                    .header("Cookie", "userId=${cred.userId}; passToken=${cred.passToken}")
                    .get().build(),
            ).execute()
            val stsCode = r2.code
            val retryAfter = r2.header("Retry-After")
            val stsBody = r2.use { it.body?.string() ?: "" }
            // 米家 sts 域下发的 serviceToken 常限定在 sts.api.io.mi.com，
            // 不能再按 api.io.mi.com 过滤 domain，直接从会话 Cookie 中取
            val token = jar.all().firstOrNull { it.name == "serviceToken" }?.value
            if (token != null) {
                val s = Session(sec, uid, token)
                cachedSession = cred to s
                return s
            }
            if (stsCode == 429 && attempt < 1) {
                val waitSec = runCatching {
                    JSONObject(stsBody).optJSONObject("result")?.optInt("wait_second") ?: 30
                }.getOrDefault(30).coerceIn(5, 120)
                Thread.sleep((waitSec + 2) * 1000L)
                return@repeat
            }
            val u = loc.toHttpUrl()
            throw MiException("未取得 serviceToken（sts HTTP $stsCode，Retry-After=$retryAfter，${u.host}${u.encodedPath}，body=${stsBody.take(160)}）")
        }
        throw MiException("未取得 serviceToken：小米接口限流，请稍后重试")
    }

    private class Service(private val cred: Credential, val model: String) {
        private val ssecurity: ByteArray
        private val userId: String
        private val serviceToken: String

        init {
            val s = getSession(cred)
            ssecurity = s.ssecurity
            userId = s.userId
            serviceToken = s.serviceToken
        }

        fun call(path: String, data: Map<String, Any>): JSONObject {
            val nonce = ByteArray(12)
            java.security.SecureRandom().nextBytes(nonce)
            val minute = (System.currentTimeMillis() / 60000L).toInt()
            nonce[8] = (minute ushr 24).toByte()
            nonce[9] = (minute ushr 16).toByte()
            nonce[10] = (minute ushr 8).toByte()
            nonce[11] = minute.toByte()
            val signed = sha256(ssecurity + nonce)
            val signedB64 = b64(signed)

            fun signature(form: Map<String, String>): String {
                val parts = mutableListOf("POST", path)
                form.forEach { (k, v) -> parts.add("$k=$v") }
                parts.add(signedB64)
                return b64(sha1(parts.joinToString("&").toByteArray(Charsets.UTF_8)))
            }

            val form = LinkedHashMap<String, String>()
            form["data"] = JSONObject(data).toString()
            form["rc4_hash__"] = signature(form)
            val enc = LinkedHashMap<String, String>()
            form.forEach { (k, v) -> enc[k] = b64(rc4(signed, v.toByteArray(Charsets.UTF_8))) }
            enc["signature"] = signature(enc)
            enc["_nonce"] = b64(nonce)

            val body = enc.entries.joinToString("&") { (k, v) ->
                "$k=${java.net.URLEncoder.encode(v, "UTF-8")}"
            }
            val base = "https://api.io.mi.com/app"
            val req = Request.Builder()
                .url(base + path)
                .header("Cookie", "userId=$userId; serviceToken=$serviceToken; yetAnotherServiceToken=$serviceToken")
                .header("User-Agent", UA)
                .header("MIOT-REQUEST-MODEL", model)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            val resp: Response = noCookieClient.newCall(req).execute()
            val text = try {
                if (resp.code in listOf(401, 403)) throw MiException("授权已失效，请重新扫码")
                if (resp.code != 200) throw MiException("云端请求失败 HTTP ${resp.code}")
                resp.body?.string() ?: ""
            } finally {
                resp.close()
            }
            val plain = text.trimStart()
            val json = if (plain.startsWith("{") || plain.startsWith(PREFIX)) {
                parseJson(plain)
            } else {
                val decoded = String(rc4(signed, Base64.getDecoder().decode(plain.trim())), Charsets.UTF_8)
                parseJson(decoded)
            }
            val code = json.optInt("code", -1)
            if (code in setOf(-3, -6, 401, 403)) throw MiException("授权已失效，请重新扫码")
            if (code != 0) throw MiException("云端返回错误码 $code")
            return json
        }
    }

    private fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)
    private fun sha1(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(input)
    private fun b64(input: ByteArray): String = Base64.getEncoder().encodeToString(input)

    /** RC4，丢弃前 1024 字节密钥流（与米家云协议一致） */
    private fun rc4(key: ByteArray, input: ByteArray): ByteArray {
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0..255) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xff)) and 0xff
            val t = s[i]; s[i] = s[j]; s[j] = t
        }
        var i = 0; j = 0
        fun nextByte(): Int {
            i = (i + 1) and 0xff
            j = (j + s[i]) and 0xff
            val t = s[i]; s[i] = s[j]; s[j] = t
            return s[(s[i] + s[j]) and 0xff]
        }
        repeat(1024) { nextByte() }
        return ByteArray(input.size) { idx -> (input[idx].toInt() xor nextByte()).toByte() }
    }

    private fun parseJson(text: String): JSONObject =
        runCatching { JSONObject(text.removePrefix(PREFIX)) }
            .getOrElse { throw MiException("解析响应失败(${it.javaClass.simpleName}): ${it.message ?: "空"}") }

    private fun getJson(client: OkHttpClient, url: String): JSONObject {
        val resp: Response = try {
            client.newCall(Request.Builder().url(url).get().build()).execute()
        } catch (e: Exception) {
            throw MiException("网络请求失败(${e.javaClass.simpleName}): ${e.message ?: "空"}")
        }
        return resp.use { r ->
            if (r.code != 200) throw MiException("登录请求失败 HTTP ${r.code}")
            parseJson(r.body?.string() ?: "")
        }
    }

    // ---------- 设备与测量历史 ----------

    /**
     * 列出账号下所有可作为体重/体成分来源的「秤」设备，不做型号白名单限制。
     * 命中：型号含 scale / yunmai.*，或设备名含 秤 / 体重 / 体脂 / scale / weight。
     * 排序：已知 BIA 体脂秤优先，其余按名称；返回空列表表示账号下没有秤类设备。
     */
    fun discoverScaleDevices(cred: Credential): List<DeviceInfo> {
        val service = Service(cred, GENERIC_MODEL_HEADER)
        val res = service.call("/home/device_list", mapOf("getVirtualModel" to false, "getHuamiDevices" to 1))
        val list = res.optJSONObject("result")?.optJSONArray("list")
            ?: throw MiException("读取米家设备列表失败（result.list 为空）")
        val candidates = mutableListOf<DeviceInfo>()
        for (i in 0 until list.length()) {
            val d = list.optJSONObject(i) ?: continue
            val model = d.optString("model")
            val did = d.optString("did")
            val name = d.optString("name", model)
            if (did.isBlank() || model.isBlank()) continue
            if (looksLikeScale(model, name)) {
                candidates.add(DeviceInfo(did, model, name.ifBlank { model }))
            }
        }
        return candidates.distinctBy { it.did }.sortedWith(
            compareByDescending<DeviceInfo> { it.model in BIA_HINT_MODELS }
                .thenBy { it.label }
                .thenBy { it.did },
        )
    }

    private fun looksLikeScale(model: String, name: String): Boolean {
        val m = model.lowercase()
        val n = name.lowercase()
        return m.contains("scale") || m.startsWith("yunmai.") || m.contains("weigh") ||
            n.contains("秤") || n.contains("体重") || n.contains("体脂") ||
            n.contains("scale") || n.contains("weight")
    }

    /** 兼容旧调用：无候选时抛出带提示的异常，多台时返回第一台（仅非交互场景使用）。 */
    fun discoverDevice(cred: Credential): DeviceInfo =
        discoverScaleDevices(cred).firstOrNull()
            ?: throw MiException("账号下未发现米家体重秤/体脂秤，请先在米家 App 绑定设备")

    /**
     * 拉取云端测量历史（按时间升序）。
     * [sinceMs] 非空时为增量模式：只返回比它更新的测量，翻到更早记录即停止翻页，避免每次刷新都扫全量。
     */
    fun fetchHistory(
        cred: Credential,
        dev: DeviceInfo,
        maxPages: Int = 50,
        sinceMs: Long? = null,
    ): List<Measurement> {
        val service = Service(cred, dev.model)
        val seen = mutableSetOf<String>()
        val result = mutableListOf<Measurement>()
        var before = System.currentTimeMillis()
        for (page in 0 until maxPages) {
            val res = service.call(
                HISTORY_PATH,
                mapOf(
                    "uid" to cred.userId, "endTime" to 1, "beginTime" to before,
                    "model" to dev.model, "did" to 0, "accountId" to 0,
                ),
            )
            val rows = res.optJSONArray("result") ?: throw MiException("历史记录格式异常")
            val timestamps = mutableListOf<Long>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val key = row.toString()
                if (!seen.add(key)) continue
                val ts = optDouble(row, "createTime")?.toLong() ?: continue
                val ms = if (ts < 10_000_000_000L) ts * 1000 else ts
                timestamps.add(ms)
                if (dev.did.isNotBlank() && row.optString("did").isNotBlank() &&
                    row.optString("did") != dev.did
                ) continue
                val body = runCatching { JSONObject(row.optString("data")) }.getOrNull() ?: continue
                val comp = if (body.has("bodyResData")) {
                    runCatching { JSONObject(body.optString("bodyResData")) }.getOrDefault(JSONObject())
                } else body
                val weight = optDouble(body, "weight") ?: continue
                if (weight <= 0) continue
                val user = body.optJSONObject("user") ?: JSONObject()
                val account = user.opt("accountId")?.toString()?.takeIf { it.isNotBlank() && it != "0" }
                val profileId = account?.let { "account:$it" }
                    ?: user.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "0" }
                    ?: "unknown"
                val profileName = user.optString("name", "用户")

                result.add(
                    Measurement(
                        did = row.optString("did", dev.did),
                        model = row.optString("model", dev.model),
                        timestampMs = ms,
                        profileId = profileId,
                        profileName = profileName,
                        weightKg = weight,
                        bmi = optDouble(body, "bmi"),
                        bodyFatPct = optDouble(comp, "bfp"),
                        fatMassKg = optDouble(comp, "bfm"),
                        muscleMassKg = optDouble(comp, "slm"),
                        musclePct = optDouble(comp, "slp"),
                        skeletalMuscleKg = optDouble(comp, "smm"),
                        bodyWaterPct = optDouble(comp, "bwp"),
                        bodyWaterKg = optDouble(comp, "bwm"),
                        boneMassKg = optDouble(comp, "bmc"),
                        boneMassPct = optDouble(comp, "bmcp"),
                        proteinPct = optDouble(comp, "pp"),
                        proteinMassKg = optDouble(comp, "pm"),
                        visceralFat = optDouble(comp, "vfl"),
                        bmrKcal = optDouble(comp, "bmr"),
                        metabolicAge = optDouble(comp, "ma"),
                        bodyScore = optDouble(comp, "sbc"),
                        fatFreeMassKg = optDouble(comp, "ffm"),
                        impedanceOhm = optDouble(body, "bodyRes"),
                        impedanceLowOhm = optDouble(body, "bodyRes2"),
                        heartRateBpm = optDouble(body, "heartRate")?.takeIf { it > 0 },
                        deviceName = dev.name,
                    ),
                )
            }
            if (rows.length() < 20) break
            val oldest = timestamps.minOrNull() ?: break
            // 增量模式：这一页已覆盖到已知游标，更早的历史不用再翻
            if (sinceMs != null && oldest <= sinceMs) break
            if (oldest >= before) break
            before = oldest - 1
        }
        val all = result.distinctBy { it.timestampMs }.sortedBy { it.timestampMs }
        return if (sinceMs != null) all.filter { it.timestampMs > sinceMs } else all
    }

    private fun optDouble(json: JSONObject, key: String): Double? {
        val v = json.opt(key) ?: return null
        if (v === JSONObject.NULL || v is Boolean) return null
        return runCatching {
            val d = v.toString().toDouble()
            if (d.isFinite() && d != 0.0) d else null
        }.getOrNull()
    }

    fun stableRecordId(prefix: String, m: Measurement): String =
        UUID.nameUUIDFromBytes("miscale:$prefix:${m.did}:${m.timestampMs}".toByteArray(Charsets.UTF_8)).toString()

    fun localZoneOffset() = ZoneId.systemDefault().rules.getOffset(Instant.now())
}
