package com.kim.myhealth

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import kotlin.math.absoluteValue
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MyHealthTheme { MyHealthScreen() } }
    }
}

// 今日页刷新指示器的最短展示时长（毫秒）：切回页面自动刷新 / 手动下拉
private const val TODAY_AUTO_REFRESH_MIN_MS = 900L
private const val TODAY_PULL_REFRESH_MIN_MS = 460L
// 今日页刷新时顺带增量同步米家体脂秤：最多等待时长 / 自动刷新（切回今日页）的最小间隔
private const val MI_AUTO_SYNC_WAIT_MS = 5_000L
private const val MI_AUTO_SYNC_MIN_INTERVAL_MS = 15_000L
// OPPO 健康云端增量同步：自动刷新最小间隔（云端约 15 分钟刷新）/ 手动下拉时最多等待时长
private const val OPPO_CLOUD_AUTO_SYNC_MIN_INTERVAL_MS = 10 * 60_000L
private const val OPPO_CLOUD_SYNC_WAIT_MS = 8_000L
// 启动检查「昨天是否已归档」：缺失时强制补拉一次云端，同一问题 30 分钟内不重复触发
private const val ARCHIVE_CHECK_RETRY_MS = 30 * 60_000L
private const val ARCHIVE_CHECK_LOOKBACK_DAYS = 3
private const val ARCHIVE_WAIT_SYNC_MS = 20_000L
// Health Connect 历史自聚合：启动全量回看天数 / 下拉刷新增量天数 / 自动刷新最小间隔
private const val HC_HISTORY_SYNC_DAYS = 90
private const val HC_HISTORY_SYNC_RECENT_DAYS = 3
private const val HC_HISTORY_MIN_INTERVAL_MS = 120_000L
private const val HC_HISTORY_SYNC_WAIT_MS = 5_000L
// 流式回复：事实包构建 + 等待首包最多 60 秒；开始输出后 20 秒无新内容视为连接挂起并中断
private const val FIRST_TOKEN_TIMEOUT_MS = 60_000L
private const val STREAM_IDLE_TIMEOUT_MS = 20_000L

/** Agent 对话事件：Agent 流式事件，或结束时携带最终结果 / 旧模型回退的事实包回复 / 失败原因。 */
private sealed interface ChatEvent {
    data class Agent(val event: AiAgent.Event) : ChatEvent
    data class Finished(
        val result: AiAgent.Result? = null,
        val legacyContent: String? = null,
        val failure: Throwable? = null,
    ) : ChatEvent
}

/** 数据页顶部筛选芯片：等宽紧凑版，保证 6 个标签（含「运动」）完整显示不被截断。 */
@Composable
private fun CompactDataChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surface,
            )
            .border(
                1.dp,
                if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun saveQrToGallery(context: Context, bitmap: Bitmap): String {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "米家授权二维码.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AIHealth")
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw Exception("无法创建相册图片")
    context.contentResolver.openOutputStream(uri)?.use { os ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)
    } ?: throw Exception("无法写入相册图片")
    return uri.toString()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MyHealthScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var sdkStatus by remember { mutableIntStateOf(HealthConnectClient.SDK_UNAVAILABLE) }
    var granted by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<ExportResult?>(null) }
    var error by remember { mutableStateOf("") }
    var days by remember { mutableIntStateOf(90) }

    // 页面切换：0 今日 / 1 数据 / 2 AI 顾问 / 3 设置
    var tab by remember { mutableIntStateOf(0) }
    var dataSubTab by remember { mutableIntStateOf(0) }
    var sportDetailRecord by remember { mutableStateOf<SportRecords.SportRecord?>(null) }
    // 今日页「看今日 / 周报」→ 概览并滚到日报卡（一次性标记，滚完即清）
    var pendingReportScroll by remember { mutableStateOf(false) }
    var settingPage by remember { mutableIntStateOf(SettingPage.HOME) }
    var profile by remember { mutableStateOf(ProfileStore.load(context)) }
    var reportDays by remember { mutableIntStateOf(7) }
    var localRevision by remember { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf("") }
    var todayLive by remember { mutableStateOf<HealthFactBuilder.TodaySnapshot?>(null) }
    var todayRefreshing by remember { mutableStateOf(false) }
    var todayError by remember { mutableStateOf("") }
    // 当前日期戳（yyyy-MM-dd）：跨零点由定时/ON_RESUME 切换，驱动今日页重组、轮播复位与自动刷新
    var dayStamp by remember { mutableStateOf(LocalDate.now().toString()) }
    HealthHistory.load(context)
    SportRecords.load(context)

    // 模型设置状态
    var cfg by remember { mutableStateOf(ModelConfig()) }
    var baseUrlInput by remember { mutableStateOf(ModelConfig.DEFAULT_BASE_URL) }
    var apiKeyInput by remember { mutableStateOf("") }
    var modelInput by remember { mutableStateOf(ModelConfig.DEEPSEEK_FLASH) }
    var tempInput by remember { mutableStateOf("0.3") }
    var keyVisible by remember { mutableStateOf(false) }
    var modelBusy by remember { mutableStateOf(false) }
    var modelStatus by remember { mutableStateOf("") }
    var modelError by remember { mutableStateOf("") }
    var modelOptions by remember {
        mutableStateOf(ModelConfig.PRESET_MODELS.map { DeepSeekClient.ModelInfo(it) })
    }
    var modelsLoaded by remember { mutableStateOf(false) }

    // AI 顾问状态
    var chatInput by remember { mutableStateOf("") }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var chatBusy by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf("") }
    var guardNotice by remember { mutableStateOf("") }
    var factSummary by remember { mutableStateOf("") }
    var showFacts by remember { mutableStateOf(false) }
    var chatHistory by remember { mutableStateOf(LocalStore.chatMessages(context)) }
    var streamingReply by remember { mutableStateOf("") }
    var chatThinking by remember { mutableStateOf(false) }
    var chatStatus by remember { mutableStateOf("") }
    var liveTools by remember { mutableStateOf(emptyList<String>()) }

    // 米家体脂秤状态
    var miCred by remember { mutableStateOf<MiCloudClient.Credential?>(null) }
    var miQr by remember { mutableStateOf<MiCloudClient.QrSession?>(null) }
    var miBusy by remember { mutableStateOf(false) }
    var miProgress by remember { mutableStateOf("") }
    var miError by remember { mutableStateOf("") }
    var showClearMiConfirm by remember { mutableStateOf(false) }
    var miReport by remember { mutableStateOf<MiScaleSync.SyncReport?>(null) }
    // 米家秤设备选择：授权后从账号下所有体重秤/体脂秤中选一台并记住
    var miDevice by remember { mutableStateOf<MiCloudClient.DeviceInfo?>(null) }
    var miDeviceList by remember { mutableStateOf<List<MiCloudClient.DeviceInfo>>(emptyList()) }
    var miDeviceBusy by remember { mutableStateOf(false) }
    var miShowDevicePicker by remember { mutableStateOf(false) }
    // 今日页刷新时后台增量同步米家秤数据（与手动同步互斥）
    var miAutoSyncing by remember { mutableStateOf(false) }
    var lastMiAutoAt by remember { mutableStateOf(0L) }
    // OPPO 健康云端同步状态（方案 A：凭证由电脑端登录生成后导入，App 只读云端）
    var oppoCred by remember { mutableStateOf<OppoCloudClient.Credential?>(null) }
    var oppoBusy by remember { mutableStateOf(false) }
    var oppoStatus by remember { mutableStateOf("") }
    var oppoError by remember { mutableStateOf("") }
    var oppoCloudDays by remember { mutableIntStateOf(0) }
    var oppoArchivedDays by remember { mutableIntStateOf(0) }
    var archiveCheckBusy by remember { mutableStateOf(false) }
    var oppoOldestDate by remember { mutableStateOf<String?>(null) }
    var oppoProgress by remember { mutableStateOf("") }
    var oppoLastSyncAt by remember { mutableStateOf(0L) }
    var oppoShowPaste by remember { mutableStateOf(false) }
    var oppoPasteText by remember { mutableStateOf("") }
    var showClearOppoConfirm by remember { mutableStateOf(false) }
    var lastOppoAutoAt by remember { mutableStateOf(0L) }
    // 运动记录同步互斥（独立于每日指标同步，避免阻塞今日页下拉）
    val sportSyncBusy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // Health Connect 历史自聚合的节流时间戳（elapsedRealtime）
    var lastHistorySyncAt by remember { mutableStateOf(0L) }
    // 刷新进行中又来了新请求（如授权状态刚加载完）：结束后补跑一次
    var todayRefreshPending by remember { mutableStateOf(false) }
    var todayRefreshTick by remember { mutableIntStateOf(0) }

    val client = remember(sdkStatus) {
        if (sdkStatus == HealthConnectClient.SDK_AVAILABLE) {
            runCatching { HealthConnectRepository.client(context) }.getOrNull()
        } else null
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = HealthConnectRepository.permissionContract(),
    ) { grantedPermissions ->
        granted = grantedPermissions
        error = ""
        if (grantedPermissions.containsAll(readPermissions())) {
            progress = "已获得全部读取权限"
        } else {
            progress = "已获得 ${grantedPermissions.size} / ${readPermissions().size} 项权限，未授权的类型将被跳过"
        }
    }

    fun refreshStatus() {
        val status = HealthConnectRepository.sdkStatus(context)
        sdkStatus = status
        cfg = ModelSettings.load(context)
        miCred = runCatching { MiCloudClient.loadCredential(context) }.getOrNull()
        miDevice = runCatching { MiCloudClient.loadSelectedDevice(context) }.getOrNull()
        oppoCred = runCatching { OppoCloudClient.loadOrImportCredential(context) }.getOrNull()
        oppoCloudDays = HealthHistory.cloudDayCount
        oppoArchivedDays = HealthHistory.cloudArchivedDayCount
        oppoOldestDate = HealthHistory.cloudOldestDate
        oppoLastSyncAt = HealthHistory.cloudCacheUpdatedAt(context)
        if (status == HealthConnectClient.SDK_AVAILABLE) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val hc = HealthConnectRepository.client(context)
                        HealthConnectRepository.grantedPermissions(hc)
                    }
                }.onSuccess {
                    granted = it.intersect(readPermissions())
                }
                    .onFailure { error = "读取授权状态失败：${it.message}" }
            }
        }
    }

    fun runMiSync(cred: MiCloudClient.Credential, device: MiCloudClient.DeviceInfo? = miDevice) {
        if (miBusy || miAutoSyncing) return
        miBusy = true
        miError = ""
        miReport = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    MiScaleSync.sync(context, cred, device = device, onProgress = { p -> miProgress = p })
                }
            }.onSuccess {
                miReport = it
                miProgress = "同步完成：${it.device?.label ?: "米家秤"} 共 ${it.count} 条记录（本地直存）"
            }.onFailure { e ->
                miError = "米家同步失败：${e.javaClass.simpleName}: ${e.message}"
                miProgress = ""
            }
            miBusy = false
        }
    }

    fun selectMiDevice(dev: MiCloudClient.DeviceInfo, cred: MiCloudClient.Credential?) {
        MiCloudClient.saveSelectedDevice(context, dev)
        // 换设备后重新确定测量档案与增量游标，避免沿用上一台秤的档案
        LocalStore.clearMiSyncState(context)
        miDevice = dev
        miShowDevicePicker = false
        miDeviceList = emptyList()
        miError = ""
        if (cred != null) runMiSync(cred, dev) else miProgress = "已选择设备：${dev.label}"
    }

    /**
     * 读取米家账号下的秤类设备列表（体重秤 / 体脂秤都会列出）：
     * - 仅 1 台且不是主动更换：自动选中并同步；
     * - 多台且还没有已选设备：弹出选择框让用户挑，不静默挑第一台；
     * - 主动更换设备（alwaysPick）：即使只有 1 台也展示，便于确认。
     */
    fun loadMiDevices(cred: MiCloudClient.Credential, alwaysPick: Boolean = false) {
        if (miDeviceBusy) return
        miDeviceBusy = true
        miError = ""
        miProgress = "读取米家设备列表…"
        scope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { MiCloudClient.discoverScaleDevices(cred) } }
            res.onSuccess { list ->
                miDeviceList = list
                when {
                    list.isEmpty() -> {
                        miError = "账号下未发现体重秤/体脂秤设备，请确认设备已绑定在扫码授权的米家账号下"
                        miProgress = ""
                    }
                    list.size == 1 && !alwaysPick -> {
                        miDeviceBusy = false
                        selectMiDevice(list.first(), cred)
                        return@launch
                    }
                    else -> {
                        miShowDevicePicker = true
                        miProgress = "发现 ${list.size} 台秤设备，请选择要接入的设备"
                    }
                }
            }.onFailure {
                miError = "读取米家设备列表失败：${it.javaClass.simpleName}: ${it.message}"
                miProgress = ""
            }
            miDeviceBusy = false
        }
    }

    /**
     * 把 Health Connect 最近 [days] 天按日聚合进本地历史缓存（最低优先级，只补云端/主表空字段）。
     * 节流：自动刷新 120 秒内不重复；手动下拉不限。关闭 HC 兜底开关后直接跳过。
     */
    fun syncHistory(days: Int, force: Boolean = false): Job? {
        val c = client ?: return null
        if (granted.isEmpty() || !HealthHistory.hcFallbackEnabled) return null
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastHistorySyncAt < HC_HISTORY_MIN_INTERVAL_MS) return null
        lastHistorySyncAt = now
        return scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    HealthHistory.syncFromHealthConnect(context, c, granted, days)
                }
            }.onFailure { Log.w("MyHealthHistory", "sync failed: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
            if (r != null) {
                Log.d("MyHealthHistory", "sync days=${r.days} added=${r.added} total=${HealthHistory.daily.size}")
            }
        }
    }

    /**
     * OPPO 健康云端游标增量同步（腕温、睡眠 HRV、呼吸率、基准心率、手机使用、呼吸暂停评估等）。
     * 首次（无游标）自动补齐全部历史，之后每次只拉上次之后被修改过的版本，历史数据不重复请求。
     * 每项指标完成即落盘，失败只记录不打断今日页刷新。
     */
    suspend fun doOppoCloudSync(manual: Boolean): Boolean {
        val cred = oppoCred ?: return false
        if (oppoBusy) return false
        oppoBusy = true
        oppoError = ""
        oppoProgress = ""
        val started = System.currentTimeMillis()
        val result = runCatching {
            withContext(Dispatchers.IO) {
                OppoCloudSync.sync(context, cred) { msg ->
                    scope.launch(Dispatchers.Main.immediate) { oppoProgress = msg }
                }
            }
        }
        result.onSuccess { r ->
            oppoCloudDays = HealthHistory.cloudDayCount
            oppoArchivedDays = HealthHistory.cloudArchivedDayCount
            oppoOldestDate = HealthHistory.cloudOldestDate
            oppoLastSyncAt = System.currentTimeMillis()
            oppoProgress = ""
            val parts = mutableListOf<String>()
            parts.add("已同步 ${r.metrics} 项指标")
            parts.add(if (r.updatedDays > 0) "更新 ${r.updatedDays} 天" else "无新增")
            r.oldestDate?.let { parts.add("云端共 ${r.totalDays} 天（$it 起，已归档 ${HealthHistory.cloudArchivedDayCount} 天）") }
            if (r.failed.isNotEmpty()) parts.add("${r.failed.size} 项失败：${r.failed.joinToString("、")}")
            oppoStatus = parts.joinToString(" · ")
            Log.d(
                "MyHealthOppo",
                "sync ok metrics=${r.metrics} fetched=${r.fetched} updatedDays=${r.updatedDays} total=${r.totalDays} " +
                    "oldest=${r.oldestDate} backfilled=${r.backfilled} failed=${r.failed} in ${System.currentTimeMillis() - started}ms",
            )
            // 运动记录列表（官方增量节奏，只拉 metaData 概要）：独立后台任务，不阻塞今日页刷新，失败不影响日表指标
            if (sportSyncBusy.compareAndSet(false, true)) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val s = SportRecordSync.sync(context, cred)
                        Log.d(
                            "MyHealthSport",
                            "sync ok total=${s.total} fetched=${s.fetched} removed=${s.removed} failed=${s.failed} records=${s.records}",
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w("MyHealthSport", "sync failed: ${e.javaClass.simpleName}: ${e.message}")
                    } finally {
                        // 非取消场景下复位；取消（退出页面）也复位避免永久卡住
                        sportSyncBusy.set(false)
                    }
                }
            }
        }.onFailure { e ->
            val msg = e.message ?: e.javaClass.simpleName
            oppoError = "OPPO 云端同步失败：$msg"
            oppoProgress = ""
            Log.w("MyHealthOppo", "sync failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        oppoBusy = false
        return result.isSuccess
    }

    /** 米家秤自动增量同步（本地直存，不写 HC）；返回 Job 供手动下拉等待，节流或忙碌时返回 null。 */
    fun startMiAutoSync(manual: Boolean): Job? {
        val cred = miCred ?: return null
        val throttled = !manual && SystemClock.elapsedRealtime() - lastMiAutoAt < MI_AUTO_SYNC_MIN_INTERVAL_MS
        if (miBusy || miAutoSyncing || throttled) return null
        miAutoSyncing = true
        lastMiAutoAt = SystemClock.elapsedRealtime()
        return scope.launch(Dispatchers.IO) {
            try {
                val r = MiScaleSync.syncIncremental(context, cred, device = miDevice)
                Log.d("MyHealthMi", "auto sync checked added=${r.added} total=${r.total}")
                if (r.added > 0) {
                    withContext(Dispatchers.Main) {
                        miReport = MiScaleSync.SyncReport(r.total, r.profileName, r.profileId, r.latest, r.exportPath, miDevice)
                        miProgress = "已自动同步 ${r.added} 条新测量（本地直存）"
                        miError = ""
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("MyHealthMi", "auto sync failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { miAutoSyncing = false }
            }
        }
    }

    /** OPPO 云端游标增量同步（最高优先级数据源）；返回 Job 供手动下拉等待。 */
    fun startOppoAutoSync(manual: Boolean): Job? {
        if (!OppoCloudClient.isConfigured || oppoCred == null || oppoBusy) return null
        val throttled = !manual && SystemClock.elapsedRealtime() - lastOppoAutoAt < OPPO_CLOUD_AUTO_SYNC_MIN_INTERVAL_MS
        if (throttled) return null
        lastOppoAutoAt = SystemClock.elapsedRealtime()
        return scope.launch { doOppoCloudSync(manual) }
    }

    /**
     * 启动 / 回到前台时的「昨日归档检查」：
     * 云端历史按月存文件、当天数据存热缓存；如果最近几天（默认昨天起 3 天）还没归档出核心数据，
     * 说明上次同步没覆盖到（App 没打开 / 同步失败 / 云端发布晚），强制补拉一次云端，同步写回时会自动归档。
     * 同一问题 30 分钟内只补拉一次，避免反复请求。
     */
    fun checkArchiveOnOpen() {
        if (archiveCheckBusy) return
        if (!OppoCloudClient.isConfigured || oppoCred == null) return
        val now = System.currentTimeMillis()
        if (now - LocalStore.archiveCheckAt(context) < ARCHIVE_CHECK_RETRY_MS) return
        archiveCheckBusy = true
        scope.launch {
            try {
                val pending = withContext(Dispatchers.IO) {
                    runCatching { HistoryArchive.pendingDays(context, ARCHIVE_CHECK_LOOKBACK_DAYS) }.getOrDefault(emptyList())
                }
                if (pending.isEmpty()) {
                    LocalStore.setArchiveCheckAt(context, now)
                    Log.d("MyHealthArchive", "check ok archived=${HealthHistory.cloudArchivedDayCount} hot=${HealthHistory.cloudHotDayCount}")
                    return@launch
                }
                Log.d("MyHealthArchive", "pending=$pending -> 补拉云端")
                // 启动时今日页刷新可能已触发同步：等它跑完再判断，避免重复请求
                var waited = 0
                while (oppoBusy && waited < ARCHIVE_WAIT_SYNC_MS) {
                    delay(250)
                    waited += 250
                }
                if (oppoBusy) {
                    Log.d("MyHealthArchive", "sync busy, defer check")
                    return@launch
                }
                val stillPending = withContext(Dispatchers.IO) {
                    runCatching { HistoryArchive.pendingDays(context, ARCHIVE_CHECK_LOOKBACK_DAYS) }.getOrDefault(pending)
                }
                if (stillPending.isNotEmpty()) doOppoCloudSync(manual = true)
                val still = withContext(Dispatchers.IO) {
                    runCatching { HistoryArchive.pendingDays(context, ARCHIVE_CHECK_LOOKBACK_DAYS) }.getOrDefault(emptyList())
                }
                LocalStore.setArchiveCheckAt(context, System.currentTimeMillis())
                Log.d(
                    "MyHealthArchive",
                    "check done pending=${pending.size} stillMissing=$still archived=${HealthHistory.cloudArchivedDayCount} hot=${HealthHistory.cloudHotDayCount}",
                )
            } finally {
                archiveCheckBusy = false
            }
        }
    }

    /**
     * 今日页刷新：数据源优先级 OPPO 云端 > 主表 > 米家本地体成分 > Health Connect（最低，仅兜底）。
     * 下拉刷新会依次更新：米家体脂秤、OPPO 云端（并行）→ HC 历史聚合（只补空）→ HC 实时快照（仅云端缺当天数据时兜底）。
     */
    fun refreshToday(minDurationMs: Long = TODAY_PULL_REFRESH_MIN_MS, manual: Boolean = false) {
        val c = client
        val hcUsable = c != null && granted.isNotEmpty() && HealthHistory.hcFallbackEnabled
        if (todayRefreshing) {
            todayRefreshPending = true
            return
        }
        todayRefreshing = true
        todayError = ""
        scope.launch {
            val startedAt = System.currentTimeMillis()
            // 1) 米家（本地直存）与 OPPO 云端并行更新；手动下拉等待它们完成（各自有超时上限）
            val miJob = startMiAutoSync(manual)
            val oppoJob = startOppoAutoSync(manual)
            if (manual) {
                miJob?.let { withTimeoutOrNull(MI_AUTO_SYNC_WAIT_MS) { it.join() } }
                oppoJob?.let { withTimeoutOrNull(OPPO_CLOUD_SYNC_WAIT_MS) { it.join() } }
            }
            // 2) HC 仅作最低优先级兜底：历史聚合只补空字段；手动下拉时等它完成
            val hcJob = syncHistory(HC_HISTORY_SYNC_RECENT_DAYS, force = manual)
            if (manual) hcJob?.let { withTimeoutOrNull(HC_HISTORY_SYNC_WAIT_MS) { it.join() } }
            // 3) HC 实时快照（仅云端缺当天数据时兜底显示）
            if (hcUsable && c != null) {
                runCatching { withContext(Dispatchers.IO) { HealthFactBuilder.loadToday(c, granted) } }
                    .onSuccess { todayLive = it }
                    .onFailure { todayError = "刷新失败：${it.message}" }
            } else {
                todayLive = null
                todayError = when {
                    !HealthHistory.hcFallbackEnabled -> ""
                    granted.isEmpty() -> "尚未授权 Health Connect（仅作兜底，不影响 OPPO 云端与米家数据）"
                    else -> "Health Connect 不可用（仅作兜底，不影响 OPPO 云端与米家数据）"
                }
            }
            // 本地读取通常几十毫秒就结束，补足最短展示时长，避免刷新指示器一闪而过
            val remain = minDurationMs - (System.currentTimeMillis() - startedAt)
            if (remain > 0) delay(remain)
            todayRefreshing = false
            if (todayRefreshPending) {
                todayRefreshPending = false
                // 通过 tick 让 LaunchedEffect 用最新闭包（最新的 client / granted）重新调用刷新
                todayRefreshTick++
            }
        }
    }

    fun refreshFact() {
        chatError = ""
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { HealthFactBuilder.build(context, client, granted) } }
                .onSuccess { factSummary = it.summary }
                .onFailure { chatError = "事实包生成失败：${it.message}" }
        }
    }

    /** 旧模型/端点不支持 tools 时的事实包单轮模式（保留原有行为与证据卡格式）。 */
    suspend fun runLegacyFactPack(
        ctx: Context,
        config: ModelConfig,
        history: List<DeepSeekClient.ChatMessage>,
        q: String,
        onCall: (okhttp3.Call) -> Unit,
        onDelta: (String) -> Unit,
    ): String {
        val factStart = SystemClock.elapsedRealtime()
        val fact = runCatching { HealthFactBuilder.build(ctx, client, granted) }.getOrNull()
        Log.d("MyHealthChat", "fact built in ${SystemClock.elapsedRealtime() - factStart}ms")
        val summary = fact?.summary ?: "事实包为空（数据不足或生成失败）"
        withContext(Dispatchers.Main) { factSummary = summary }
        val extra = buildString {
            val acts = LocalStore.actions(ctx).takeLast(8)
            if (acts.isNotEmpty()) append("【行动回执】\n").append(acts.joinToString("\n") { "${it.date} ${it.value} · ${it.note}" }).append('\n')
            val tags = LocalStore.tags(ctx).takeLast(12)
            if (tags.isNotEmpty()) append("【用户标签】\n").append(tags.joinToString("、") { "${it.date}:${it.note}" }).append('\n')
        }
        val payload = if (fact != null) "【事实包】\n${fact.json}\n$extra\n【用户问题】\n$q" else "$extra$q"
        val messages = history + DeepSeekClient.ChatMessage("user", payload)
        val reply = DeepSeekClient.chatStream(
            config = config,
            systemPrompt = AiSystemPrompt.LEGACY_TEXT,
            history = messages,
            onCall = onCall,
        ) { piece -> onDelta(piece) }
        return reply.content
    }

    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || chatBusy) return
        val inputCheck = AiGuardrail.checkInput(q)
        guardNotice = inputCheck.notice
        if (inputCheck.shouldBlock) {
            chatHistory = chatHistory + DeepSeekClient.ChatMessage("user", q) +
                DeepSeekClient.ChatMessage("assistant", inputCheck.notice)
            return
        }
        if (!cfg.hasKey) {
            chatError = "请先在「设置 → AI 模型」中填写 API Key 并保存"
            tab = 3
            settingPage = SettingPage.MODEL
            return
        }
        val baseHistory = chatHistory.takeLast(8)
        // 先把用户消息上屏，不等工具取数与模型回复
        chatHistory = chatHistory + DeepSeekClient.ChatMessage("user", q)
        chatBusy = true
        chatError = ""
        chatInput = ""
        streamingReply = ""
        chatThinking = false
        chatStatus = "正在分析…"
        liveTools = emptyList()
        scope.launch {
            val events = Channel<ChatEvent>(Channel.UNLIMITED)
            var activeCall: okhttp3.Call? = null
            val worker = launch(Dispatchers.IO) {
                var res: AiAgent.Result? = null
                var legacy: String? = null
                var fail: Throwable? = null
                try {
                    try {
                        res = AiAgent.run(
                            context = context,
                            config = cfg,
                            history = baseHistory,
                            question = q,
                            onEvent = { events.trySend(ChatEvent.Agent(it)) },
                            onCall = { activeCall = it },
                        )
                    } catch (e: AiAgent.FallbackException) {
                        Log.w("MyHealthChat", "agent unavailable, fallback to fact pack: ${e.message}")
                        events.trySend(ChatEvent.Agent(AiAgent.Event.Reset))
                        events.trySend(ChatEvent.Agent(AiAgent.Event.Status("当前模型不支持工具调用，已回退事实包模式…")))
                        legacy = runLegacyFactPack(
                            ctx = context,
                            config = cfg,
                            history = baseHistory,
                            q = q,
                            onCall = { activeCall = it },
                            onDelta = { piece -> events.trySend(ChatEvent.Agent(AiAgent.Event.Delta(piece))) },
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    fail = e
                } finally {
                    events.trySend(ChatEvent.Finished(res, legacy, fail))
                    events.close()
                }
            }

            // 滚动跟随独立执行，不阻塞增量消费（避免滚动挂起时整个流停住）
            var followJob: Job? = null
            fun followStreamBottom() {
                if (followJob?.isActive == true) return
                followJob = scope.launch {
                    delay(60)
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    val nearBottom = last != null && last.index == info.totalItemsCount - 1 &&
                        last.offset + last.size - info.viewportEndOffset <= 500
                    if (nearBottom) runCatching { listState.scrollBy(100_000f) }
                }
            }

            // 主线程消费事件：流式正文走 Delta，工具进度走 Tool/Status；长时间无事件则超时中断
            var finished: ChatEvent.Finished? = null
            var timedOut = false
            while (finished == null) {
                val streamingNow = chatThinking && streamingReply.isNotEmpty()
                val waitMs = if (streamingNow) STREAM_IDLE_TIMEOUT_MS else FIRST_TOKEN_TIMEOUT_MS
                val outcome = withTimeoutOrNull(waitMs) { events.receiveCatching() }
                if (outcome == null) {
                    timedOut = true
                    break
                }
                val ev = outcome.getOrNull() ?: break
                when (ev) {
                    is ChatEvent.Finished -> finished = ev
                    is ChatEvent.Agent -> when (val a = ev.event) {
                        AiAgent.Event.Reset -> {
                            streamingReply = ""
                            chatThinking = false
                            chatStatus = "模型正在整理结果…"
                        }
                        is AiAgent.Event.Delta -> {
                            chatThinking = true
                            streamingReply += a.text
                            followStreamBottom()
                        }
                        is AiAgent.Event.Status -> chatStatus = a.text
                        is AiAgent.Event.Tool -> {
                            liveTools = (liveTools + a.name).distinct().takeLast(8)
                            chatStatus = "正在读取：${liveTools.joinToString("、")}…"
                        }
                    }
                }
            }
            if (finished == null && !timedOut) {
                // 通道关闭但尚未收到 Finished 的兜底
                finished = withTimeoutOrNull(300) { events.receiveCatching().getOrNull() } as? ChatEvent.Finished
            }
            if (timedOut) {
                Log.w("MyHealthChat", "stream idle timeout len=${streamingReply.length}, cancel call")
                activeCall?.cancel()
                worker.cancel()
            }
            withTimeoutOrNull(2_000) { worker.join() }
            if (finished == null && !timedOut) {
                finished = withTimeoutOrNull(300) { events.receiveCatching().getOrNull() } as? ChatEvent.Finished
            }
            val fail = finished?.failure
            val res = finished?.result
            val legacy = finished?.legacyContent
            when {
                timedOut -> chatError = if (streamingReply.isNotBlank()) {
                    "模型响应超时（${STREAM_IDLE_TIMEOUT_MS / 1000} 秒无新内容），已保留当前输出"
                } else {
                    "等待模型响应超时，请检查网络后重试"
                }
                fail != null -> chatError = "请求失败：${fail.message ?: fail.javaClass.simpleName}"
                res != null -> {
                    val outCheck = AiGuardrail.checkOutput(res.content)
                    val notices = buildList {
                        if (outCheck.notice.isNotBlank()) add(outCheck.notice)
                        if (res.droppedEvidence > 0) add("已移除 ${res.droppedEvidence} 条未通过本地证据库校验的引用（缺 id 或 id 不在库中）。")
                    }
                    if (notices.isNotEmpty()) guardNotice = notices.joinToString("\n")
                    chatHistory = chatHistory + DeepSeekClient.ChatMessage("assistant", res.content, res.toolsUsed)
                    Log.d("MyHealthChat", "agent done rounds=${res.rounds} tools=${res.toolCalls} droppedEv=${res.droppedEvidence} ${res.elapsedMs}ms")
                }
                legacy != null -> {
                    val outCheck = AiGuardrail.checkOutput(legacy)
                    if (outCheck.notice.isNotBlank()) guardNotice = outCheck.notice
                    chatHistory = chatHistory + DeepSeekClient.ChatMessage("assistant", legacy, listOf("事实包"))
                }
            }
            // 超时/失败时保留已生成的部分（去掉尾部未闭合的 JSON 卡片），避免白白丢失
            if ((timedOut || fail != null) && streamingReply.isNotBlank()) {
                val kept = AiCardParser.trimIncomplete(streamingReply)
                if (kept.isNotBlank()) {
                    chatHistory = chatHistory + DeepSeekClient.ChatMessage("assistant", kept, liveTools)
                }
                Log.w("MyHealthChat", "stream aborted timedOut=$timedOut kept=${kept.length} err=${fail?.message}")
            }
            streamingReply = ""
            chatThinking = false
            chatBusy = false
            chatStatus = ""
            liveTools = emptyList()
        }
    }

    LaunchedEffect(chatHistory) {
        withContext(Dispatchers.IO) { LocalStore.saveChat(context, chatHistory) }
    }

    LaunchedEffect(Unit) {
        refreshStatus()
        // 启动时检查昨天及最近几天是否已归档，缺失则自动补拉云端
        checkArchiveOnOpen()
        val saved = ModelSettings.load(context)
        baseUrlInput = saved.baseUrl
        modelInput = saved.model
        tempInput = saved.temperature.toString()
        apiKeyInput = saved.apiKey
    }

    LaunchedEffect(granted.size, client) {
        // 启动后回看 90 天，把 Health Connect 记录聚合进历史缓存（OPPO 主表已有的日期只补空字段）
        if (granted.isNotEmpty() && client != null) syncHistory(HC_HISTORY_SYNC_DAYS, force = true)
    }

    LaunchedEffect(Unit) {
        // 跨零点守护：App 一直开着也会在次日 00:00 切换日期戳并触发今日刷新（不重启、不切页也生效）
        while (true) {
            val now = java.time.ZonedDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).plusSeconds(1)
            val waitMs = java.time.Duration.between(now, nextMidnight).toMillis().coerceIn(1_000L, 24 * 3600_000L)
            delay(waitMs)
            val today = LocalDate.now().toString()
            if (today != dayStamp) {
                Log.d("MyHealthDate", "midnight rollover -> $today")
                dayStamp = today
                refreshToday(TODAY_PULL_REFRESH_MIN_MS)
            }
        }
    }

    // 已授权但还没有选定设备（老版本升级 / 重新授权后）：自动读一次设备列表，单台直接迁移，多台弹出选择
    LaunchedEffect(miCred, miDevice) {
        val cred = miCred ?: return@LaunchedEffect
        if (miDevice == null && !miDeviceBusy) loadMiDevices(cred)
    }

    LaunchedEffect(tab, granted.size, client, HealthHistory.hcFallbackEnabled, todayRefreshTick) {
        // 从其他标签切回今日页 / 授权状态或 HC 兜底开关变化：自动刷新（米家 + OPPO 云端 + HC 兜底）
        if (tab == 0) refreshToday(TODAY_AUTO_REFRESH_MIN_MS)
    }

    // 二维码出示后短轮询，用户扫码确认即自动登录并触发同步
    LaunchedEffect(miQr) {
        val session = miQr ?: return@LaunchedEffect
        miBusy = true
        miError = ""
        miProgress = "等待米家 App 扫码确认…"
        var done = false
        while (!done) {
            val result = runCatching { withContext(Dispatchers.IO) { MiCloudClient.pollQr(session) } }
            val failure = result.exceptionOrNull()
            // 关闭二维码对话框会取消本协程：这是正常取消，不应当作登录失败提示
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            if (failure != null) {
                miError = "扫码登录失败：${failure.javaClass.simpleName}: ${failure.message}"
                miProgress = ""
                miQr = null
                miBusy = false
                done = true
                break
            }
            val cred = result.getOrNull()
            if (cred != null) {
                MiCloudClient.saveCredential(context, cred)
                // 换了账号或重新授权：清掉增量游标与已选设备，重新从该账号的设备列表里选择
                LocalStore.clearMiSyncState(context)
                miCred = cred
                miDevice = null
                miDeviceList = emptyList()
                miProgress = "米家授权成功，读取设备列表…"
                miBusy = false
                miQr = null
                loadMiDevices(cred)
                done = true
            } else {
                delay(2000)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
                // 后台过夜再回来：先切换日期戳再触发今日刷新，避免今日页停留在旧日期
                val today = LocalDate.now().toString()
                if (today != dayStamp) {
                    Log.d("MyHealthDate", "resume day change $dayStamp -> $today")
                    dayStamp = today
                    refreshToday(TODAY_PULL_REFRESH_MIN_MS)
                }
                checkArchiveOnOpen()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val density = LocalDensity.current
    var imeHeightPx by remember { mutableIntStateOf(0) }
    val decorView = (context as? android.app.Activity)?.window?.decorView
    DisposableEffect(decorView) {
        if (decorView == null) return@DisposableEffect onDispose {}
        val listener = android.view.View.OnApplyWindowInsetsListener { v, insets ->
            val h = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
            if (h != imeHeightPx) imeHeightPx = h
            v.onApplyWindowInsets(insets)
        }
        decorView.setOnApplyWindowInsetsListener(listener)
        decorView.requestApplyInsets()
        onDispose { decorView.setOnApplyWindowInsetsListener(null) }
    }
    val imeBottomDp = with(density) { imeHeightPx.toDp() }
    val imeShown = imeBottomDp > 0.dp
    // 底部栏整体（输入栏 + 浮岛）随键盘一起升降：键盘高度与导航栏高度取其一，再做一次平滑过渡
    val navBarDp = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val animatedInset by animateDpAsState(
        targetValue = if (imeShown) imeBottomDp else navBarDp,
        // 临界阻尼不超调；再兜底夹到非负，避免收起动画越过 0 导致 padding 负数
        animationSpec = spring(dampingRatio = 1f, stiffness = 900f),
        label = "bottomInset",
    )
    val bottomInset = animatedInset.coerceAtLeast(0.dp)
    LaunchedEffect(tab, chatHistory.size, chatBusy, imeShown) {
        if (tab == 2 && chatHistory.isNotEmpty()) {
            val total = 2 + chatHistory.size +
                (if (guardNotice.isNotEmpty()) 1 else 0) +
                (if (chatError.isNotEmpty()) 1 else 0) +
                (if (toast.isNotEmpty()) 1 else 0) +
                (if (chatBusy) 1 else 0)
            listState.scrollToItem((total - 1).coerceAtLeast(0))
            // 最后一条可能高于视口：先定位到末条，再滚到列表最大偏移（含底部为浮岛预留的 contentPadding）
            listState.scrollBy(100_000f)
        }
    }

    // 系统返回 / 侧边手势：设置二级页回设置首页，数据「7 天计划」二级页回概览
    BackHandler(enabled = tab == 3 && settingPage != SettingPage.HOME) {
        settingPage = SettingPage.HOME
    }
    BackHandler(enabled = tab == 1 && dataSubTab == 5) {
        dataSubTab = 0
    }

    // 底部浮岛叠在内容之上：内容层先录进 GraphicsLayer，浮岛再用 RenderEffect 实时模糊透出
    val backdropLayer = rememberGraphicsLayer()
    var navOrigin by remember { mutableStateOf(Offset.Zero) }
    var inputOrigin by remember { mutableStateOf(Offset.Zero) }
    val canRealBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // 浮岛 66dp + 上下留白 16dp；AI 页多一条输入栏（约 62dp）
    val overlayHeight = 82.dp + if (tab == 2) 62.dp else 0.dp
    val listBottomReserve = bottomInset + overlayHeight + 14.dp

    CompositionLocalProvider(LocalListBottomInset provides listBottomReserve) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 内容层：正常绘制，同时把整屏录进 layer 供浮岛取样
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    if (canRealBlur) {
                        backdropLayer.record { this@drawWithContent.drawContent() }
                    }
                    drawContent()
                },
        ) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // 二级页：设置子页 + 数据「7 天计划」（顶部带返回箭头，不再用内容区里的「返回概览」）
            val isSettingSub = tab == 3 && settingPage != SettingPage.HOME
            val isDataSub = tab == 1 && dataSubTab == 5
            val isSubPage = isSettingSub || isDataSub
            val subTitle = when {
                isDataSub -> "7 天计划"
                else -> when (settingPage) {
                    SettingPage.PROFILE -> "个人档案"
                    SettingPage.SOURCES -> "数据源与授权"
                    SettingPage.MODEL -> "AI 模型"
                    SettingPage.EXPORT -> "数据备份与导出"
                    SettingPage.PRIVACY -> "隐私与循证边界"
                    else -> "设置"
                }
            }
            val subSubtitle = when {
                isDataSub -> "按你的器械与最近趋势生成 · 每日打卡"
                else -> when (settingPage) {
                    SettingPage.PROFILE -> "性别 · 出生日期 · 身高 · 目标体重 · 运动目的"
                    SettingPage.SOURCES -> "Health Connect · 米家体重/体脂秤 · OPPO 健康云端"
                    SettingPage.MODEL -> "DeepSeek / OpenAI 兼容端点"
                    SettingPage.EXPORT -> "Health Connect 原文 JSONL"
                    SettingPage.PRIVACY -> "本地优先 · 消费级趋势信号"
                    else -> ""
                }
            }
            val pageTitle = when (tab) {
                0 -> "今日"
                1 -> "数据"
                2 -> "AI 顾问"
                else -> "设置"
            }
            val pageSubtitle = when (tab) {
                0 -> "本地优先 · 个人专属"
                1 -> "个人趋势与 30 天基线"
                2 -> "本地工具驱动 · 证据库校验"
                else -> "档案 · 授权 · 模型 · 备份"
            }
            Surface(
                modifier = Modifier.statusBarsPadding(),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (isSubPage) 6.dp else 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isSubPage) {
                        IconButton(onClick = {
                            if (isDataSub) dataSubTab = 0 else settingPage = SettingPage.HOME
                        }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(subTitle, style = MaterialTheme.typography.titleMedium)
                            if (subSubtitle.isNotBlank()) {
                                Text(
                                    subSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    } else {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pageTitle, style = MaterialTheme.typography.titleMedium)
                            Text(pageSubtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
    ) { padding ->
        val layoutDir = LocalLayoutDirection.current
        // 内容穿透到屏幕底部（浮岛叠在其上），只避让顶栏与左右；底部空间交给各列表 contentPadding
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(
                PaddingValues(
                    start = padding.calculateStartPadding(layoutDir),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(layoutDir),
                    bottom = 0.dp,
                ),
            )
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
        // 数据页单独处理左右留白：分页每页各自带 16dp 内边距，拖动时两页之间有清楚的间隔，不会把卡片从中间切开
        val fullBleedContentModifier = Modifier
            .fillMaxSize()
            .padding(
                PaddingValues(
                    start = padding.calculateStartPadding(layoutDir),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(layoutDir),
                    bottom = 0.dp,
                ),
            )
            .padding(top = 12.dp)
        val listContentPadding = PaddingValues(bottom = LocalListBottomInset.current)

        Crossfade(targetState = tab, animationSpec = tween(200), label = "tabContent") { currentTab ->
            when (currentTab) {
            0 -> PullToRefreshBox(
                isRefreshing = todayRefreshing,
                onRefresh = { refreshToday(manual = true) },
                modifier = contentModifier,
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = listContentPadding,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item {
                        TodayPage(
                            context = context,
                            live = todayLive,
                            liveError = todayError,
                            onOpenReport = { tab = 1; dataSubTab = 0; pendingReportScroll = true },
                            onOpenPlan = { tab = 1; dataSubTab = 5 },
                            onOpenAdvisor = { tab = 2 },
                            onOpenTrends = { tab = 1; dataSubTab = 1 },
                            onOpenSleep = { tab = 1; dataSubTab = 2 },
                            onOpenBody = { tab = 1; dataSubTab = 3 },
                            today = dayStamp,
                            onOpenSport = { tab = 1; dataSubTab = 7 },
                        )
                    }
                }
            }

            1 -> {
                if (dataSubTab == 5) {
                    // 7 天计划：数据页二级页（顶部标题栏带返回箭头，由今日页 / 概览卡片进入）
                    LazyColumn(
                        modifier = contentModifier,
                        contentPadding = listContentPadding,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (toast.isNotEmpty()) item { InfoBanner(toast, StatusTone.SUCCESS) }
                        item {
                            PlanAndTagsPage(context, localRevision, onChanged = {
                                localRevision++
                                toast = "已保存到本机"
                            })
                        }
                    }
                } else {
                    // 数据页 6 个子页（概览/趋势/睡眠/体成分/基线/运动）支持左右滑动切换
                    val pagedTargets = remember { listOf(0, 1, 2, 3, 4, 7) }
                    val pagerState = rememberPagerState(
                        initialPage = pagedTargets.indexOf(dataSubTab).coerceAtLeast(0),
                        pageCount = { pagedTargets.size },
                    )
                    val settledPage = pagerState.settledPage
                    // 手势滑停后，把 chip 对应的 dataSubTab 同步为新页
                    LaunchedEffect(settledPage) {
                        pagedTargets.getOrNull(settledPage)?.let { if (dataSubTab != it) dataSubTab = it }
                    }
                    // chip 点击或外部入口改写 dataSubTab 时，滚到对应页
                    LaunchedEffect(dataSubTab) {
                        val idx = pagedTargets.indexOf(dataSubTab)
                        if (idx >= 0 && pagerState.currentPage != idx && !pagerState.isScrollInProgress) {
                            pagerState.animateScrollToPage(idx)
                        }
                    }
                    // 滑动经过相邻页时高亮即时跟随
                    val activeTab = pagedTargets.getOrNull(pagerState.currentPage) ?: dataSubTab
                    val pageListPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = LocalListBottomInset.current)
                    Column(modifier = fullBleedContentModifier) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val subs = listOf(
                            "概览" to 0,
                            "趋势" to 1,
                            "睡眠" to 2,
                            "体成分" to 3,
                            "基线" to 4,
                            "运动" to 7,
                        )
                        subs.forEach { (s, target) ->
                            CompactDataChip(
                                label = s,
                                selected = activeTab == target,
                                onClick = { dataSubTab = target },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        beyondViewportPageCount = 1,
                        pageSpacing = 20.dp,
                    ) { page ->
                        // 拖动时相邻页拉开 16dp 间距并轻微淡出，避免两个列表贴在一起像一列
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val off = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                        .absoluteValue
                                        .coerceIn(0f, 1f)
                                    alpha = 1f - 0.45f * off
                                },
                        ) {
                        when (pagedTargets[page]) {
                            0 -> {
                                val overviewListState = androidx.compose.foundation.lazy.rememberLazyListState()
                                // 今日页「看今日 / 周报」进来时，直接滚到日报卡（第 2 项）
                                LaunchedEffect(pendingReportScroll) {
                                    if (pendingReportScroll) {
                                        overviewListState.animateScrollToItem(if (toast.isNotEmpty()) 2 else 1)
                                        pendingReportScroll = false
                                    }
                                }
                                LazyColumn(
                                    state = overviewListState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = pageListPadding,
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                if (toast.isNotEmpty()) item { InfoBanner(toast, StatusTone.SUCCESS) }
                                item {
                                    HeroCard(
                                        hcGranted = granted.size,
                                        hcTotal = readPermissions().size,
                                        miAuthorized = miCred != null,
                                    )
                                }
                                // 概览直接内嵌「日报 / 周报」，不再作为隐藏页
                                item {
                                    ReportPanel(
                                        days = reportDays,
                                        onDaysChange = { reportDays = it },
                                        onSave = {
                                            runCatching { ReportTools.saveImage(context, HealthHistory.report(reportDays)) }
                                                .onSuccess { toast = "已保存到相册：$it" }
                                                .onFailure { toast = "保存失败：${it.message}" }
                                        },
                                        onShare = { ReportTools.share(context, HealthHistory.report(reportDays)) },
                                    )
                                }
                                item {
                                    SectionCard(
                                        title = "近 30 天概览",
                                        subtitle = "来自本机历史数据，空白 = 未记录，不按 0 处理",
                                        icon = Icons.AutoMirrored.Rounded.List,
                                    ) {
                                        LabeledValue("步数（近 7 天 / 30 天日均）",
                                            "${HealthHistory.fmt(HealthHistory.avgLast("步数", 7), 0)} / ${HealthHistory.fmt(HealthHistory.avgLast("步数", 30), 0)} 步")
                                        LabeledValue("睡眠（近 7 天 / 30 天日均）",
                                            "${HealthHistory.fmt(HealthHistory.avgLast("睡眠时长(分钟)", 7)?.let { it / 60.0 })} / ${HealthHistory.fmt(HealthHistory.avgLast("睡眠时长(分钟)", 30)?.let { it / 60.0 })} h")
                                        LabeledValue("静息心率（近 7 天 / 30 天日均）",
                                            "${HealthHistory.fmt(HealthHistory.avgLast("静息心率(次/分)", 7))} / ${HealthHistory.fmt(HealthHistory.avgLast("静息心率(次/分)", 30))} bpm")
                                        LabeledValue("睡眠 HRV（近 30 天日均）",
                                            "${HealthHistory.fmt(HealthHistory.avgLast("睡眠HRV均值(ms)", 30), 0)} ms")
                                        val body = HealthHistory.latestBody()
                                        if (body != null) {
                                            Spacer(Modifier.height(8.dp))
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                            Spacer(Modifier.height(8.dp))
                                            Text("最近体成分 · ${body.date}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "体重 ${body.str("体重(kg)")} kg · 体脂 ${body.str("体脂率(%)")}% · 肌肉 ${body.str("肌肉量(kg)")} kg · 内脏脂肪 ${body.str("内脏脂肪等级")}",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }

                                item {
                                    val plan = LocalStore.loadPlan(context)
                                    val aiAction = LocalStore.loadAiAction(context)
                                    SectionCard(
                                        "7 天个人化计划",
                                        if (plan == null) "按你的器械与最近趋势生成"
                                        else "进行中 · 起始 ${plan.start} · 已完成 ${plan.days.count { it.done }} / ${plan.days.size}",
                                    ) {
                                        // AI 确认执行闭环的展示端：最近一条已确认的 AI 建议（截断 1 行），点击进计划页
                                        if (aiAction != null) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { dataSubTab = 5 }
                                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "AI 建议 · ${aiAction.first}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text("›", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Spacer(Modifier.height(10.dp))
                                        }
                                        SoftButton(
                                            if (plan == null) "生成计划并开始打卡" else "打开计划与打卡",
                                            primary = true,
                                            onClick = {
                                                if (plan == null) LocalStore.generatePlan(context)
                                                dataSubTab = 5
                                            },
                                        )
                                    }
                                }

                                item {
                                    SectionCard(
                                        title = "数据源与备份",
                                        subtitle = "授权、云同步与导出集中放在「设置」中管理",
                                        icon = Icons.Rounded.Settings,
                                    ) {
                                        LabeledValue("Health Connect", "${granted.size} / ${readPermissions().size} 项读取权限")
                                        LabeledValue(
                                            "米家体重/体脂秤",
                                            when {
                                                miCred == null -> "未连接"
                                                miDevice == null -> "已授权 · 未选设备"
                                                else -> "已连接 · ${miDevice!!.label}"
                                            },
                                        )
                                        LabeledValue("OPPO 健康云端", if (oppoCred != null) "已连接" else "未连接")
                                        Spacer(Modifier.height(12.dp))
                                        SoftButton("前往设置 · 数据源与授权", primary = true, onClick = {
                                            tab = 3
                                            settingPage = SettingPage.SOURCES
                                        })
                                    }
                                }
                                }
                            }
                            1 -> LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = pageListPadding,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                item { TrendsPage(onAskAi = { tab = 2 }) }
                            }
                            2 -> LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = pageListPadding,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                item { SleepPage(onAskAi = { tab = 2 }) }
                            }
                            3 -> LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = pageListPadding,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                item { BodyPage() }
                            }
                            4 -> LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = pageListPadding,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                item { BaselinePage() }
                            }
                            7 -> SportRecordsPage(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = pageListPadding,
                                onOpenDetail = { sportDetailRecord = it },
                            )
                        }
                        }
                    }
                }
                }
            }

            2 -> LazyColumn(
                modifier = contentModifier,
                contentPadding = listContentPadding,
                state = listState,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    SectionCard(
                        title = "AI 顾问",
                        subtitle = "本地工具驱动 · ${cfg.model}",
                        icon = Icons.Rounded.Favorite,
                        pill = if (cfg.hasKey) "已就绪" else "待配置",
                        pillTone = if (cfg.hasKey) StatusTone.SUCCESS else StatusTone.WARN,
                    ) {
                        Text(
                            if (!cfg.hasKey) "尚未配置模型密钥，请先到「设置 → AI 模型」录入 DeepSeek API Key。"
                            else "模型按需调用本机只读工具（档案/睡眠/恢复/运动/体成分/证据库），数值与统计都在手机上算好；引用的文献必须来自本地证据库，库外引用会被丢弃。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(12.dp),
                        ) {
                            Text(
                                factSummary.ifEmpty { "点击「刷新事实包」查看当前可用的健康数据摘要" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { refreshFact() },
                                enabled = client != null && !chatBusy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text("刷新事实包", maxLines = 1) }
                            OutlinedButton(
                                onClick = { showFacts = !showFacts },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text(if (showFacts) "收起说明" else "数据口径", maxLines = 1) }
                        }
                        if (showFacts) {
                            Spacer(Modifier.height(10.dp))
                            InfoBanner(
                                "工具：档案、数据清单、红线、逐日指标、区间对比、睡眠、恢复、生命征象、运动列表、单次运动、运动逐点详情、体成分、证据库、分析框架。若模型不支持工具调用，会自动回退为「事实包」单轮模式（档案/7 天与 30 天基线/偏离/红线/缺口）。空白不等于 0，缺失字段直说数据不足。",
                                StatusTone.INFO,
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("今天该怎么练？", "昨晚睡得怎么样？", "给我一份今日洞察").forEach { q ->
                            FilterChip(selected = false, onClick = { ask(q) }, label = { Text(q) })
                        }
                    }
                    if (chatHistory.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "本地已保存 ${(chatHistory.size + 1) / 2} 轮对话",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    chatHistory = emptyList()
                                    LocalStore.clearChat(context)
                                    guardNotice = ""
                                    chatError = ""
                                    toast = "已清空本地对话记录"
                                },
                            ) { Text("清空对话") }
                        }
                    }
                }

                if (guardNotice.isNotEmpty()) {
                    item { InfoBanner(guardNotice, StatusTone.WARN) }
                }
                if (chatError.isNotEmpty()) {
                    item { InfoBanner(chatError, StatusTone.DANGER) }
                }

                items(chatHistory) { msg ->
                    AiMessageView(
                        isUser = msg.role == "user",
                        raw = msg.content,
                        tools = msg.tools,
                        onOptionClick = { opt -> ask(opt) },
                        onProposalDecision = { action, status ->
                            LocalStore.addAction(context, action, status)
                            // 确认执行闭环：已确认的 AI 行动单独落存，供概览「7 天个人化计划」卡回显
                            if (status == "confirmed") LocalStore.saveAiAction(context, action)
                            toast = if (status == "confirmed") "已记录行动确认，可在事实包中回看" else "已记录暂不采纳"
                            ask(if (status == "confirmed") "我已确认执行：$action，请给一个简洁的执行提醒" else "这项建议我暂不采纳，请给替代方案")
                        },
                        onEvidenceClick = { ev -> toast = "证据：${ev.title} · ${ev.source}" },
                    )
                    Spacer(Modifier.height(10.dp))
                }

                if (toast.isNotEmpty()) {
                    item { InfoBanner(toast, StatusTone.SUCCESS) }
                }

                if (chatBusy) {
                    item {
                        if (streamingReply.isEmpty()) {
                            InlineProgress(chatStatus.ifEmpty { "正在分析…" })
                        } else {
                            AiMessageView(
                                isUser = false,
                                raw = streamingReply,
                                streaming = true,
                                tools = liveTools,
                                onOptionClick = {},
                                onProposalDecision = { _, _ -> },
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
            }
            3 -> when (settingPage) {
                SettingPage.HOME -> SettingsHome(
                    modifier = contentModifier,
                    profile = profile,
                    hcGranted = granted.size,
                    hcTotal = readPermissions().size,
                    miAuthorized = miCred != null,
                    modelConfig = cfg,
                    onOpen = { settingPage = it },
                )

                SettingPage.PROFILE -> SettingSubPage(modifier = contentModifier) {
                    if (toast.isNotEmpty()) item { InfoBanner(toast, StatusTone.SUCCESS) }
                    item {
                        ProfileSettingsPage(context, localRevision, onChanged = {
                            localRevision++
                            profile = ProfileStore.load(context)
                            toast = "个人档案已保存，将在下次生成事实包时生效"
                        })
                    }
                }

                SettingPage.SOURCES -> SettingSubPage(modifier = contentModifier) {
                    item {
                        val hcReady = sdkStatus == HealthConnectClient.SDK_AVAILABLE
                        val hcFull = granted.containsAll(readPermissions())
                        SectionCard(
                            title = "Health Connect",
                            subtitle = "系统级兜底数据源 · 优先级最低",
                            icon = Icons.Rounded.Home,
                            pill = when {
                                !hcReady -> "不可用"
                                hcFull -> "已授权"
                                granted.isEmpty() -> "待授权"
                                else -> "部分授权"
                            },
                            pillTone = if (hcFull) StatusTone.SUCCESS else if (granted.isEmpty()) StatusTone.WARN else StatusTone.INFO,
                        ) {
                            Text(
                                when (sdkStatus) {
                                    HealthConnectClient.SDK_AVAILABLE -> "已授权 ${granted.size} / ${readPermissions().size} 项读取权限；未授权的类型会自动跳过。"
                                    HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "需要更新 Health Connect 后才能使用。"
                                    else -> "不可用（Android 14+ 内置，低版本需安装 Health Connect）。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text("作为兜底数据源", style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "优先级最低：步数 / 睡眠 / 静息心率始终以 OPPO 云端为主，HC 仅在云端缺当天数据时兜底；关闭后完全不用 HC。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Switch(
                                    checked = HealthHistory.hcFallbackEnabled,
                                    onCheckedChange = { checked ->
                                        HealthHistory.setHcFallback(context, checked)
                                        if (checked && client != null) refreshToday(TODAY_AUTO_REFRESH_MIN_MS)
                                    },
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { permissionLauncher.launch(readPermissions()) },
                                enabled = client != null && HealthHistory.hcFallbackEnabled,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text("授权 / 管理读取权限") }
                        }
                    }
                    item {
                        SectionCard(
                            title = "米家体重 / 体脂秤",
                            subtitle = "体重秤 & BIA 体脂秤 · 云授权 · 本地直存（不写 HC）",
                            icon = Icons.Rounded.Favorite,
                            pill = when {
                                miCred == null -> "未连接"
                                miDevice == null -> "未选设备"
                                else -> "已连接"
                            },
                            pillTone = when {
                                miCred == null -> StatusTone.NEUTRAL
                                miDevice == null -> StatusTone.WARN
                                else -> StatusTone.SUCCESS
                            },
                        ) {
                            Text(
                                if (miCred != null) "已授权小米账号（ID …${miCred!!.userId.takeLast(4)}）"
                                else "扫码一次后可长期读取本人云端测量记录（体重秤与体脂秤均支持）",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (miCred != null) {
                                    val dev = miDevice
                                    if (dev != null) "当前设备：${dev.label}（${dev.model}）"
                                    else "尚未选择设备：点击「选择设备」从该账号下的秤中挑选要接入的一台"
                                } else "授权后会列出账号下所有秤设备，由你选择要接入的一台并记住。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "本地保存测量记录 JSONL（BIA 体脂秤含完整 21 项体成分，体重秤仅体重；不再写入 Health Connect），今日页 / 体成分页 / 事实包直接读取。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        miBusy = true
                                        miError = ""
                                        scope.launch {
                                            runCatching { withContext(Dispatchers.IO) { MiCloudClient.createQrSession() } }
                                                .onSuccess { miQr = it }
                                                .onFailure {
                                                    miError = "获取二维码失败：${it.javaClass.simpleName}: ${it.message}"
                                                    miBusy = false
                                                }
                                        }
                                    },
                                    enabled = !miBusy && !miDeviceBusy,
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) { Text(if (miCred == null) "扫码授权" else "重新扫码", maxLines = 1) }
                                if (miCred != null) {
                                    OutlinedButton(
                                        onClick = { runMiSync(miCred!!) },
                                        enabled = !miBusy && !miAutoSyncing && !miDeviceBusy && miDevice != null,
                                        modifier = Modifier.weight(1f).height(42.dp),
                                        shape = RoundedCornerShape(12.dp),
                                    ) { Text(if (miBusy) "同步中…" else "同步数据", maxLines = 1) }
                                }
                            }
                            if (miCred != null) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { loadMiDevices(miCred!!, alwaysPick = true) },
                                    enabled = !miBusy && !miDeviceBusy,
                                    modifier = Modifier.fillMaxWidth().height(40.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        if (miDevice == null) "选择设备" else "更换设备（当前：${miDevice!!.label}）",
                                        maxLines = 1,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                TextButton(
                                    onClick = { showClearMiConfirm = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("清除米家授权", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
                            }
                            if (miBusy || miDeviceBusy) {
                                Spacer(Modifier.height(8.dp))
                                InlineProgress(miProgress.ifEmpty { "处理中…" })
                            } else if (miProgress.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text(miProgress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (miError.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                InfoBanner(miError, StatusTone.DANGER)
                            }
                        }
                    }

                    item {
                        val oppoConfigured = OppoCloudClient.isConfigured
                        val oppoExpired = oppoCred != null && OppoCloudClient.isExpired(oppoCred!!)
                        SectionCard(
                            title = "OPPO 健康云端",
                            subtitle = if (oppoConfigured) "历史按月归档 · 今日热缓存 · 游标增量" else "可选自建能力 · 需自行配置",
                            icon = Icons.Rounded.Home,
                            pill = when {
                                !oppoConfigured -> "未配置"
                                oppoCred == null -> "未连接"
                                oppoExpired -> "凭证已过期"
                                else -> "已连接"
                            },
                            pillTone = when {
                                !oppoConfigured || oppoCred == null -> StatusTone.NEUTRAL
                                oppoExpired -> StatusTone.WARN
                                else -> StatusTone.SUCCESS
                            },
                        ) {
                            Text(
                                if (!oppoConfigured) "当前开源构建未包含 OPPO 云端同步常量，无法直连云端；可通过 Health Connect 读取 OPPO 健康同步过来的数据。想启用云端直连，请在 local.properties 配置 OPPO_* 后自行构建（见 local.properties.example）。"
                                else if (oppoCred == null) "导入你自行获取的 OPPO 健康云端只读凭证，直接读取本人账号数据，补全 Health Connect 拿不到的私有指标。"
                                else "已导入凭证 · 云端共 $oppoCloudDays 天（已归档 $oppoArchivedDays 天 + 今日热缓存）" +
                                    (oppoOldestDate?.let { "（$it 起）" } ?: "") +
                                    if (oppoLastSyncAt > 0) " · 上次同步 ${java.time.Instant.ofEpochMilli(oppoLastSyncAt).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))}" else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (oppoConfigured) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "历史日期按天归档到本地文件（按月分片），当天数据放热缓存；每次打开 App 自动检查昨天是否已归档，缺失会补拉云端。" +
                                    "凭证有效期约 30 天，过期后重新获取并导入即可；首次自动补齐云端全部历史，之后只增量同步新修改的数据。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        oppoPasteText = ""
                                        oppoShowPaste = true
                                    },
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) { Text(if (oppoCred == null) "导入凭证" else "更换凭证", maxLines = 1) }
                                if (oppoCred != null) {
                                    Button(
                                        onClick = { scope.launch { doOppoCloudSync(true) } },
                                        enabled = !oppoBusy,
                                        modifier = Modifier.weight(1f).height(42.dp),
                                        shape = RoundedCornerShape(12.dp),
                                    ) { Text(if (oppoBusy) "同步中…" else "立即同步", maxLines = 1) }
                                }
                            }
                            if (oppoCred != null) {
                                Spacer(Modifier.height(6.dp))
                                TextButton(
                                    onClick = { showClearOppoConfirm = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("清除云端凭证", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
                            }
                            if (oppoBusy) {
                                Spacer(Modifier.height(8.dp))
                                InlineProgress(oppoProgress.ifBlank { "正在同步 OPPO 云端…" })
                            } else if (oppoStatus.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text(oppoStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (oppoCred != null) {
                                Spacer(Modifier.height(6.dp))
                                if (SportRecordSync.syncing) {
                                    InlineProgress(SportRecordSync.progress.ifBlank { "正在同步运动记录…" })
                                } else {
                                    Text(
                                        if (SportRecords.count > 0) "运动记录 ${SportRecords.count} 条已就绪（概要，不含详情文件）"
                                        else "运动记录：暂无本地缓存（同步云端后自动拉取）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            }
                            if (oppoError.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                InfoBanner(oppoError, StatusTone.DANGER)
                            }
                        }
                    }

                    miReport?.let { r ->
                        item {
                            SectionCard(
                                title = "米家同步结果",
                                subtitle = "档案：${r.profileName}" + (r.device?.let { " · ${it.label}" } ?: ""),
                                icon = Icons.Rounded.Favorite,
                                pill = "${r.count} 次",
                                pillTone = StatusTone.SUCCESS,
                            ) {
                                LabeledValue("本地保存", "${r.count} 条")
                                r.latest?.let { m ->
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "最近：${java.time.Instant.ofEpochMilli(m.timestampMs).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))} · ${m.weightKg ?: "-"} kg · 体脂 ${m.bodyFatPct ?: "-"}% · 肌肉 ${m.muscleMassKg ?: "-"} kg · 内脏脂肪 ${m.visceralFat ?: "-"}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(r.exportPath, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (error.isNotEmpty()) {
                        item { InfoBanner(error, StatusTone.DANGER) }
                    }
                    item {
                        InfoBanner(
                            "数据源优先级：OPPO 健康云端 > OPPO 主表 > 米家体成分（本地直存）> Health Connect（最低，仅兜底，可关闭）。" +
                                "Health Connect 读取纯本地；米家体重/体脂秤仅在你主动扫码授权并选定设备后读取本人云端测量记录并保存在本地，不再写入 Health Connect；" +
                                "OPPO 健康云端仅在你导入本人凭证后只读拉取本人数据（打开或下拉刷新时增量同步）。凭据均加密保存在本设备，不上传第三方。",
                            StatusTone.NEUTRAL,
                        )
                    }
                }

                SettingPage.MODEL -> SettingSubPage(modifier = contentModifier) {
                    item {
                        SectionCard(
                            title = "连接配置",
                            subtitle = "DeepSeek / OpenAI 兼容端点",
                            icon = Icons.Rounded.Settings,
                            pill = if (cfg.hasKey) "密钥已加密" else "待填写",
                            pillTone = if (cfg.hasKey) StatusTone.SUCCESS else StatusTone.WARN,
                        ) {
                            OutlinedTextField(
                                value = baseUrlInput,
                                onValueChange = { baseUrlInput = it },
                                label = { Text("Base URL") },
                                placeholder = { Text("https://api.deepseek.com") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                label = { Text("API Key（sk-…）") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                                trailingIcon = {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { keyVisible = !keyVisible }) {
                                    Text(if (keyVisible) "隐藏密钥" else "显示密钥", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    item {
                        SectionCard(
                            title = "模型选择",
                            subtitle = if (modelsLoaded) "已同步服务端可用模型" else "本地预设 · 可一键拉取服务端列表",
                            icon = Icons.Rounded.Favorite,
                            pill = if (modelsLoaded) "${modelOptions.size} 个" else null,
                            pillTone = StatusTone.INFO,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    modelBusy = true
                                    modelError = ""
                                    modelStatus = "正在从服务端拉取模型列表…"
                                    val probe = ModelConfig(
                                        baseUrl = baseUrlInput,
                                        apiKey = apiKeyInput,
                                        model = modelInput,
                                        temperature = tempInput.toDoubleOrNull() ?: 0.3,
                                    )
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) { DeepSeekClient.listModels(probe) }
                                        }.onSuccess { list ->
                                            modelOptions = list
                                            modelsLoaded = true
                                            if (list.none { it.id == modelInput }) modelInput = list.first().id
                                            val ids = list.joinToString("、") { it.id }
                                            modelStatus = "已拉取 ${list.size} 个模型：$ids"
                                        }.onFailure { e ->
                                            modelError = "拉取失败：${e.message}"
                                            modelStatus = ""
                                        }
                                        modelBusy = false
                                    }
                                },
                                enabled = !modelBusy && apiKeyInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(42.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text(if (modelBusy) "拉取中…" else "从服务端拉取模型列表") }

                            Spacer(Modifier.height(12.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                modelOptions.forEach { m ->
                                    val selected = modelInput == m.id
                                    Card(
                                        onClick = { modelInput = m.id },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(
                                                1.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                MaterialTheme.shapes.medium,
                                            ),
                                        shape = MaterialTheme.shapes.medium,
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surface,
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            RadioButton(selected = selected, onClick = { modelInput = m.id })
                                            Spacer(Modifier.width(6.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(m.id, style = MaterialTheme.typography.titleSmall)
                                                if (m.name.isNotBlank() && m.name != m.id) {
                                                    Text(m.name, style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                            if (m.contextLabel.isNotBlank()) {
                                                StatusPill(m.contextLabel, if (selected) StatusTone.SUCCESS else StatusTone.NEUTRAL)
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = modelInput,
                                onValueChange = { modelInput = it },
                                label = { Text("模型名（可手填自定义）") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = tempInput,
                                onValueChange = { tempInput = it },
                                label = { Text("温度 0.0–2.0（越低越稳定，建议 0.3）") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                            )
                        }
                    }

                    item {
                        SectionCard(
                            title = "保存与检测",
                            subtitle = "密钥仅存本设备，不写入日志",
                            icon = Icons.Rounded.Home,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val next = ModelConfig(
                                            baseUrl = baseUrlInput,
                                            apiKey = apiKeyInput,
                                            model = modelInput,
                                            temperature = tempInput.toDoubleOrNull() ?: 0.3,
                                        )
                                        if (ModelSettings.save(context, next)) {
                                            cfg = ModelSettings.load(context)
                                            modelStatus = "已保存 · ${cfg.model} · 密钥${if (cfg.hasKey) "已加密存储" else "未填写"}"
                                            modelError = ""
                                        } else {
                                            modelError = "保存失败：系统 Keystore 不可用"
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) { Text("保存配置") }
                                OutlinedButton(
                                    onClick = {
                                        modelBusy = true
                                        modelError = ""
                                        modelStatus = "正在测试连接…"
                                        val probe = ModelConfig(
                                            baseUrl = baseUrlInput,
                                            apiKey = apiKeyInput,
                                            model = modelInput,
                                            temperature = tempInput.toDoubleOrNull() ?: 0.3,
                                        )
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) { DeepSeekClient.testConnection(probe) }
                                            }.onSuccess {
                                                modelStatus = "连接正常 · ${it.model} · 回复：${it.content.take(40)}"
                                            }.onFailure { e ->
                                                modelError = "连接失败：${e.message}"
                                                modelStatus = ""
                                            }
                                            modelBusy = false
                                        }
                                    },
                                    enabled = !modelBusy && apiKeyInput.isNotBlank(),
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) { Text(if (modelBusy) "测试中…" else "测试连接", maxLines = 1) }
                            }
                            if (cfg.hasKey) {
                                Spacer(Modifier.height(4.dp))
                                TextButton(
                                    onClick = {
                                        ModelSettings.clearKey(context)
                                        apiKeyInput = ""
                                        cfg = ModelSettings.load(context)
                                        modelStatus = "已清除密钥"
                                        modelError = ""
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("清除密钥", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
                            }
                            if (modelStatus.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                InfoBanner(modelStatus, StatusTone.SUCCESS)
                            }
                            if (modelError.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                InfoBanner(modelError, StatusTone.DANGER)
                            }
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "隐私说明：默认纯本地读取；只有你在「AI 顾问」主动提问时，才会把本次事实包与对话内容发送到上面配置的模型端点。输入/输出各有一层确定性安全过滤，急症描述直接引导就医。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                SettingPage.EXPORT -> SettingSubPage(modifier = contentModifier) {
                    item {
                        SectionCard(
                            title = "导出本地 JSONL",
                            subtitle = "从 Health Connect 读取并生成原文备份",
                            icon = Icons.Rounded.Settings,
                        ) {
                            Text("时间范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(7, 30, 90).forEach { n ->
                                    FilterChip(
                                        selected = days == n,
                                        onClick = { days = n },
                                        label = { Text("近 $n 天") },
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    if (client == null) return@Button
                                    busy = true
                                    error = ""
                                    result = null
                                    progress = "准备同步…"
                                    scope.launch {
                                        val now = Instant.now()
                                        val subDir = if (days == 90) "full" else "last_${days}d"
                                        runCatching {
                                            Exporter.export(
                                                context = context,
                                                client = client,
                                                granted = granted,
                                                start = now.minus(Duration.ofDays(days.toLong())),
                                                end = now,
                                                subDir = subDir,
                                                onProgress = { progress = it },
                                            )
                                        }.onSuccess {
                                            result = it
                                            progress = "同步完成，耗时 ${it.elapsedMs / 1000}.${(it.elapsedMs % 1000) / 100} 秒"
                                        }.onFailure { e ->
                                            error = "同步失败：${e.javaClass.simpleName} ${e.message}"
                                        }
                                        busy = false
                                    }
                                },
                                enabled = client != null && granted.isNotEmpty() && !busy,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text(if (busy) "同步并导出中…" else "同步并导出") }
                            if (busy) {
                                Spacer(Modifier.height(8.dp))
                                InlineProgress(progress.ifEmpty { "准备中…" })
                            } else if (progress.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text(progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (error.isNotEmpty()) {
                        item { InfoBanner(error, StatusTone.DANGER) }
                    }
                    result?.let { r ->
                        item {
                            SectionCard(
                                title = "导出结果",
                                subtitle = r.dir,
                                icon = Icons.Rounded.Home,
                                pill = "${r.counts.values.sum()} 条",
                                pillTone = StatusTone.SUCCESS,
                            ) {
                                Text("共 ${r.counts.size} 类记录", style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.height(10.dp))
                                r.counts.toList().chunked(2).forEach { pair ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        pair.forEach { (type, count) ->
                                            LabeledValue(
                                                label = type.removeSuffix("Record"),
                                                value = "$count 条",
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                    Spacer(Modifier.height(6.dp))
                                }
                                if (r.errors.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    InfoBanner("部分类型读取失败：${r.errors.joinToString("；")}", StatusTone.WARN)
                                }
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = { result = null },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                ) { Text("收起结果") }
                            }
                        }
                    }
                }

                SettingPage.PRIVACY -> SettingSubPage(modifier = contentModifier) {
                    item {
                        SectionCard(
                            title = "隐私与数据流",
                            subtitle = "默认纯本地，LLM 为可选开关",
                            icon = Icons.Rounded.Lock,
                        ) {
                            Text(
                                "Health Connect 读取、事实包计算、历史分析、日报与计划全部在本机完成；个人档案、API Key、米家与 OPPO 云端凭据使用 Android Keystore 加密保存。米家体脂秤仅在你主动扫码授权后读取本人云端测量记录；OPPO 健康云端仅在你导入本人凭证后只读拉取本人账号数据。只有在「AI 顾问」主动提问时，才会把本次事实包与对话内容发送到你配置的模型端点。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(10.dp))
                            InfoBanner("本应用不上传、不出售数据，不用于模型训练；输入/输出各有一层确定性安全过滤，急症描述直接引导就医。", StatusTone.NEUTRAL)
                        }
                    }
                    item {
                        SectionCard(
                            title = "证据与解读边界",
                            subtitle = "公开循证口径与数据边界",
                            icon = Icons.Rounded.Info,
                        ) {
                            Text(
                                "• 消费级设备只作趋势信号：看 7–14 日滚动趋势与相对个人基线，不看单点。\n" +
                                "• 空白 = 未记录或未采集，绝不按 0 理解；缺失字段直说「数据不足」。\n" +
                                "• 相关 ≠ 因果；睡眠分期、HRV、腕温、活动/总消耗、BIA 除体重外、BMR 与 BMI 均为算法估算，不等于临床测量。\n" +
                                "• 不诊断、不开药、不替代医疗诊疗；血氧持续 <90%、静息心率持续异常、睡眠呼吸暂停评估提示中重度等，请及时就医。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    item {
                        SectionCard(
                            title = "设备口径与关于",
                            subtitle = "AI Health for OPPO · 本地优先",
                            icon = Icons.Rounded.Build,
                        ) {
                            LabeledValue("穿戴设备（示例）", "OPPO Watch 系列；其他设备经 Health Connect 接入")
                            LabeledValue("体成分设备（可选）", "米家体重秤 / 体脂秤（扫码授权后从账号设备中选择；体重秤仅体重，BIA 体脂秤含体成分）")
                            LabeledValue("历史数据", "${HealthHistory.daily.size} 天逐日主表 + ${HealthHistory.body.size} 条体成分（HC 自动累积 ${HealthHistory.hcDayCount} 天 · 云端归档 ${HealthHistory.cloudArchivedDayCount} 天 + 今日热缓存 ${HealthHistory.cloudHotDayCount} 天）")
                            LabeledValue("通道", "Health Connect 官方 API + 米家云授权（可选） + OPPO 健康云端（可选/只读）")
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "历史趋势由 Health Connect 自动累积：启动与下拉刷新时增量聚合最近数据，日常无需电脑。" +
                                    "可选启用 OPPO 云端只读同步后，腕温、睡眠 HRV、睡眠呼吸率、基准心率、手机使用、呼吸暂停评估等私有指标会补入本地；首次补齐云端历史，之后只增量同步。该接口非 OPPO 官方开放 API，仅用于读取本人账号数据，且需自行构建时配置 OPPO_* 常量；失效时仍可使用 Health Connect 与米家链路。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                else -> SettingSubPage(modifier = contentModifier) {}
            }
            }
        }
    }

        } // 内容层 Box（已录进 backdropLayer）

        // 底部浮岛叠在内容之上：输入栏与浮岛随键盘 insets 一起上移
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = bottomInset)
                .padding(horizontal = 18.dp)
                .padding(top = 6.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (tab == 2) {
                ChatInputBar(
                    value = chatInput,
                    onValueChange = { chatInput = it },
                    onSend = { ask(chatInput) },
                    enabled = cfg.hasKey,
                    busy = chatBusy,
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .onGloballyPositioned { inputOrigin = it.positionInRoot() },
                    backdrop = if (canRealBlur) {
                        {
                            translate(left = -inputOrigin.x, top = -inputOrigin.y) {
                                drawLayer(backdropLayer)
                            }
                        }
                    } else null,
                )
            }
            GlassNavBar(
                items = listOf(
                    GlassNavItem("今日", Icons.Outlined.Home, Icons.Rounded.Home),
                    GlassNavItem("数据", Icons.AutoMirrored.Outlined.List, Icons.AutoMirrored.Rounded.List),
                    GlassNavItem("AI 顾问", Icons.Outlined.FavoriteBorder, Icons.Rounded.Favorite),
                    GlassNavItem("设置", Icons.Outlined.Settings, Icons.Rounded.Settings),
                ),
                selected = tab,
                onSelect = { index ->
                    if (index == 3) settingPage = SettingPage.HOME
                    tab = index
                },
                modifier = Modifier.onGloballyPositioned { navOrigin = it.positionInRoot() },
                backdrop = if (canRealBlur) {
                    {
                        translate(left = -navOrigin.x, top = -navOrigin.y) {
                            drawLayer(backdropLayer)
                        }
                    }
                } else null,
            )
        }

    // 冷启动开屏动画：图标弹入 + 淡出
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(1100)
        showSplash = false
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = showSplash,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)),
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(380)),
        modifier = Modifier.fillMaxSize(),
    ) {
        SplashOverlay()
    }

    // 运动详情页：全屏覆盖（含底部导航），返回键先关闭详情。
    // 切屏过渡：进入从右滑入+淡入（push），返回向右滑出+淡出（pop）。
    // 退出动画期间 sportDetailRecord 已置空，这里保留最后一次的 record 供动画帧渲染。
    val lastDetailRecord = remember { mutableStateOf<SportRecords.SportRecord?>(null) }
    if (sportDetailRecord != null) {
        lastDetailRecord.value = sportDetailRecord
    }
    AnimatedVisibility(
        visible = sportDetailRecord != null,
        enter = slideInHorizontally(
            animationSpec = tween(300, easing = FastOutSlowInEasing),
            initialOffsetX = { it },
        ) + fadeIn(tween(200)),
        exit = slideOutHorizontally(
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            targetOffsetX = { it },
        ) + fadeOut(tween(260)),
        modifier = Modifier.fillMaxSize(),
        label = "sportDetailPush",
    ) {
        val rec = lastDetailRecord.value
        if (rec != null) {
            SportDetailScreen(
                record = rec,
                onBack = { sportDetailRecord = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    }
    }
    if (showClearOppoConfirm) {
        AlertDialog(
            onDismissRequest = { showClearOppoConfirm = false },
            title = { Text("清除 OPPO 云端凭证？") },
            text = { Text("清除后需重新导入凭证才能同步 OPPO 私有指标；已缓存的历史数据与 Health Connect 记录不会删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearOppoConfirm = false
                        OppoCloudClient.clearCredential(context)
                        // 运动记录属于该 OPPO 账号，清凭证时一并清掉，避免串号
                        SportRecords.clear(context)
                        SportDetails.clear(context)
                        oppoCred = null
                        oppoStatus = "已清除 OPPO 云端凭证"
                        oppoError = ""
                    },
                ) { Text("清除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearOppoConfirm = false }) { Text("取消") }
            },
        )
    }

    if (oppoShowPaste) {
        AlertDialog(
            onDismissRequest = { oppoShowPaste = false },
            title = { Text("导入 OPPO 云端凭证") },
            text = {
                Column {
                    Text(
                        "粘贴你自行获取的 OPPO 健康云端只读凭证（JSON，至少含 token、token_auth_id、ssoid），或将其放到 import/oppo_cloud_auth.json 后重启 App。凭证只保存在本机 Keystore 加密存储中。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = oppoPasteText,
                        onValueChange = { oppoPasteText = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("{\"token\":\"…\",\"token_auth_id\":\"…\",\"ssoid\":\"…\"}") },
                        minLines = 4,
                        maxLines = 8,
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = OppoCloudClient.parseCredential(oppoPasteText)
                        if (parsed == null) {
                            oppoError = "凭证格式不正确：需要包含 token、token_auth_id、ssoid"
                        } else {
                            // 换了账号：清掉上一账号的运动记录缓存，避免串号
                            if (oppoCred != null && oppoCred?.ssoid != parsed.ssoid) {
                                SportRecords.clear(context)
                                SportDetails.clear(context)
                            }
                            OppoCloudClient.saveCredential(context, parsed)
                            oppoCred = parsed
                            oppoError = ""
                            oppoShowPaste = false
                            oppoPasteText = ""
                            lastOppoAutoAt = 0L
                            scope.launch { doOppoCloudSync(true) }
                        }
                    },
                ) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { oppoShowPaste = false }) { Text("取消") }
            },
        )
    }

    if (showClearMiConfirm) {
        AlertDialog(
            onDismissRequest = { showClearMiConfirm = false },
            title = { Text("清除米家授权？") },
            text = { Text("清除后需重新扫码授权才能同步米家测量记录，已选设备也会一并清除；本地已保存的测量记录不会删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearMiConfirm = false
                        MiCloudClient.clearCredential(context)
                        LocalStore.clearMiSyncState(context)
                        miCred = null
                        miDevice = null
                        miDeviceList = emptyList()
                        miShowDevicePicker = false
                        miReport = null
                        miProgress = "已清除米家授权"
                    },
                ) { Text("清除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearMiConfirm = false }) { Text("取消") }
            },
        )
    }

    miQr?.let { qr ->
        Dialog(onDismissRequest = { miQr = null; miBusy = false; miProgress = ""; miError = "" }) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("米家扫码授权", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "用「米家 App → 扫一扫」扫描下方二维码并确认；若在同一台手机，请先保存图片再从相册选取。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(8.dp),
                    ) {
                        Image(bitmap = qr.bitmap.asImageBitmap(), contentDescription = "米家授权二维码", modifier = Modifier.size(216.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            runCatching { saveQrToGallery(context, qr.bitmap) }
                                .onSuccess { miProgress = "二维码已保存到相册，请在米家扫一扫中选相册" }
                                .onFailure { miError = "保存失败：${it.message}" }
                        },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("保存二维码到相册") }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { miQr = null; miBusy = false; miProgress = ""; miError = "" },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("取消") }
                }
            }
        }
    }

    if (miShowDevicePicker) {
        Dialog(onDismissRequest = { if (!miDeviceBusy) miShowDevicePicker = false }) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp).fillMaxWidth(),
                ) {
                    Text("选择米家秤设备", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "以下是该米家账号下的体重秤 / 体脂秤，选择要接入的一台（体脂秤可读取完整体成分，体重秤仅体重）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        miDeviceList.forEach { dev ->
                            val selected = miDevice?.did == dev.did
                            Surface(
                                onClick = { selectMiDevice(dev, miCred) },
                                enabled = !miDeviceBusy,
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            dev.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            "${dev.model} · DID …${dev.did.takeLast(4)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    if (selected) {
                                        Text(
                                            "当前",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { miShowDevicePicker = false },
                        enabled = !miDeviceBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("取消") }
                }
            }
        }
    }
}

@Composable
private fun SplashOverlay() {
    val scale = remember { Animatable(0.84f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(360, easing = FastOutSlowInEasing)) }
        scale.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFAF8F5)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .graphicsLayer { this.alpha = alpha.value; scaleX = scale.value; scaleY = scale.value },
        ) {
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(Color(0xFFE9B784), Color(0xFFD98A4E), Color(0xFFB96F38)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_heart_pulse),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(42.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "AI Health for OPPO",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 25.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp),
                color = Color(0xFF2E2620),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "本地优先 · 个人专属",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF6E675C), // 原 #8C7E70 在 #FAF8F5 上对比度不足 4.5:1，加深满足 WCAG AA
            )
        }
    }
}
