package com.kim.myhealth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.PolylineOptions
import com.kim.myhealth.SportDetails.GeoPoint
import kotlin.math.log2
import kotlin.math.max

/**
 * 高德地图底图接入（可选）。
 *
 * - 只有构建时配置了 AMAP_API_KEY 才启用；未配置时详情页继续用自绘轨迹，不创建 MapView。
 * - 高德 SDK 隐私合规接口必须在构造 MapView 之前调用，见 [ensurePrivacy]。
 */
object AmapSupport {
    val configured: Boolean
        get() = BuildConfig.AMAP_API_KEY.isNotBlank()

    @Volatile
    private var privacyReady = false

    /** 在创建任何 MapView 之前声明已展示并同意高德隐私协议（对应 PRIVACY.md 说明）。 */
    fun ensurePrivacy(context: Context) {
        if (privacyReady) return
        synchronized(this) {
            if (privacyReady) return
            val app = context.applicationContext
            MapsInitializer.updatePrivacyShow(app, true, true)
            MapsInitializer.updatePrivacyAgree(app, true)
            privacyReady = true
        }
    }
}

@Composable
fun AmapRouteMap(route: SportDetails.DetailRoute, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember { createMapView(context, route) }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            mapView.onResume()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        onRelease = { mv ->
            mv.onPause()
            mv.onDestroy()
        },
    )
}

private fun createMapView(context: Context, route: SportDetails.DetailRoute): TextureMapView {
    AmapSupport.ensurePrivacy(context)
    val mv = TextureMapView(context)
    mv.onCreate(Bundle())
    val map: AMap = mv.map
    map.setMapType(AMap.MAP_TYPE_NORMAL)
    map.setMyLocationEnabled(false)
    map.uiSettings.apply {
        setZoomControlsEnabled(false)
        setScaleControlsEnabled(false)
        setCompassEnabled(false)
        setMyLocationButtonEnabled(false)
        setRotateGesturesEnabled(false)
        setTiltGesturesEnabled(false)
        // 详情页下方内容面板会压住地图底部约 24dp，把高德 logo 抬高避免被遮住
        setLogoBottomMargin((40 * context.resources.displayMetrics.density).toInt())
    }

    // OPPO 手表记录的 GPS 是 WGS-84，高德底图使用 GCJ-02，直接画会整体偏移约 500 米
    val points = route.points.map { toAmapLatLng(context, it) }
    if (points.isNotEmpty()) {
        // 白色描边 + 橙色主线，叠在底图上更清晰
        map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(10f)
                .color(0xCCFFFFFF.toInt())
                .geodesic(true)
                .zIndex(1f),
        )
        map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(6f)
                .color(0xFFD98A4E.toInt())
                .geodesic(true)
                .zIndex(2f),
        )
    }

    val density = context.resources.displayMetrics.density
    if (route.kmMarkers.size <= 20) {
        route.kmMarkers.forEachIndexed { i, p ->
            map.addMarker(
                MarkerOptions()
                    .position(toAmapLatLng(context, p))
                    .icon(BitmapDescriptorFactory.fromBitmap(kmMarkerBitmap(density, (i + 1).toString())))
                    .anchor(0.5f, 0.5f)
                    .zIndex(4f),
            )
        }
    }

    // 起点与终点重合（绕圈/往返）时起点画绿色圆环并压在最上层，否则画绿色实心点
    val closedLoop = distanceMeters(route.start, route.end) < 30.0
    val startLatLng = toAmapLatLng(context, route.start)
    val endLatLng = toAmapLatLng(context, route.end)
    if (!closedLoop) {
        map.addMarker(
            MarkerOptions()
                .position(startLatLng)
                .icon(BitmapDescriptorFactory.fromBitmap(dotMarkerBitmap(density, 0xFF3E9B63.toInt())))
                .anchor(0.5f, 0.5f)
                .zIndex(5f),
        )
    }
    map.addMarker(
        MarkerOptions()
            .position(endLatLng)
            .icon(BitmapDescriptorFactory.fromBitmap(dotMarkerBitmap(density, 0xFFC84B3A.toInt())))
            .anchor(0.5f, 0.5f)
            .zIndex(5f),
    )
    if (closedLoop) {
        map.addMarker(
            MarkerOptions()
                .position(startLatLng)
                .icon(
                    BitmapDescriptorFactory.fromBitmap(
                        dotMarkerBitmap(
                            density = density,
                            color = 0xFF3E9B63.toInt(),
                            ringOnly = true,
                        ),
                    ),
                )
                .anchor(0.5f, 0.5f)
                .zIndex(6f),
        )
    }

    // 先用中心点 + 估算缩放级别立即定位，地图加载完成后按轨迹范围精确适配
    val latSpan = max(route.boundsLatSpan(), 1e-4)
    val viewHeightPx = (context.resources.displayMetrics.heightPixels * 0.46f).coerceAtLeast(200f)
    val fitZoom = (log2(viewHeightPx * 360.0 / (256.0 * latSpan)) - 0.6).toFloat().coerceIn(3f, 18f)
    map.moveCamera(CameraUpdateFactory.newLatLngZoom(amapCenter(context, route, startLatLng), fitZoom))
    map.setOnMapLoadedListener {
        val bounds = LatLngBounds.Builder()
            .include(startLatLng)
            .include(endLatLng)
            .apply {
                points.forEach { include(it) }
                route.kmMarkers.forEach { include(toAmapLatLng(context, it)) }
            }
            .build()
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, (48 * density).toInt()), 350, null)
    }
    return mv
}

/**
 * 与 OPPO 健康反编译实现（SportRecordDataFormatUtils.getTrackPointsFromMapData）一致：
 * 手表记录的 GPS 坐标先判断高德数据可用性，再用高德 CoordinateConverter 从 GPS（WGS-84）
 * 转成高德底图使用的 GCJ-02；手机记录在高版本里走的是百度坐标（BAIDU）。
 * 直接拿原始坐标画在高德底图上会整体偏移约 500 米。
 */
private fun toAmapLatLng(context: Context, p: GeoPoint): LatLng {
    val raw = LatLng(p.lat, p.lon)
    if (!CoordinateConverter.isAMapDataAvailable(raw.latitude, raw.longitude)) return raw
    return runCatching {
        CoordinateConverter(context)
            .from(CoordinateConverter.CoordType.GPS)
            .coord(raw)
            .convert()
    }.getOrDefault(raw)
}

private fun amapCenter(context: Context, route: SportDetails.DetailRoute, fallback: LatLng): LatLng {
    val pts = route.points
    if (pts.isEmpty()) return fallback
    return toAmapLatLng(
        context,
        GeoPoint(
            (pts.minOf { it.lat } + pts.maxOf { it.lat }) / 2.0,
            (pts.minOf { it.lon } + pts.maxOf { it.lon }) / 2.0,
        ),
    )
}

private fun SportDetails.DetailRoute.boundsLatSpan(): Double {
    val pts = points
    if (pts.isEmpty()) return 0.01
    val minLat = pts.minOf { it.lat }
    val maxLat = pts.maxOf { it.lat }
    val minLon = pts.minOf { it.lon }
    val maxLon = pts.maxOf { it.lon }
    // 经度跨度按纬度余弦折算成等效纬度跨度，避免横向长轨迹被裁掉
    val cosLat = kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2.0)).coerceAtLeast(0.2)
    return max(maxLat - minLat, (maxLon - minLon) * cosLat)
}

private fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val latM = (a.lat - b.lat) * 111_320.0
    val lonM = (a.lon - b.lon) * 111_320.0 * Math.cos(Math.toRadians((a.lat + b.lat) / 2.0))
    return kotlin.math.sqrt(latM * latM + lonM * lonM)
}

private fun kmMarkerBitmap(density: Float, text: String): Bitmap {
    val radius = 7.5f * density
    val halo = 1.5f * density
    val size = ((radius + halo) * 2f).toInt().coerceAtLeast(2)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    val cx = size / 2f
    val cy = size / 2f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * density
        color = 0xFFD98A4E.toInt()
    }
    c.drawCircle(cx, cy, radius, fill)
    c.drawCircle(cx, cy, radius - stroke.strokeWidth / 2f, stroke)
    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 8.5f * density
        color = 0xFF2E2620.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val baseline = cy - (tp.descent() + tp.ascent()) / 2f
    c.drawText(text, cx, baseline, tp)
    return bmp
}

private fun dotMarkerBitmap(density: Float, color: Int, ringOnly: Boolean = false): Bitmap {
    // 起点圆环要比终点白底大一圈，否则重合时会被终点标记盖住
    val radius = (if (ringOnly) 9f else 6.5f) * density
    val halo = 1.5f * density
    val size = ((radius + halo) * 2f).toInt().coerceAtLeast(2)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    val cx = size / 2f
    val cy = size / 2f
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = android.graphics.Color.WHITE
    }
    c.drawCircle(cx, cy, radius, haloPaint)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (ringOnly) {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
            this.color = color
        } else {
            style = Paint.Style.FILL
            this.color = color
        }
    }
    if (ringOnly) {
        c.drawCircle(cx, cy, radius - paint.strokeWidth * 1.3f, paint)
    } else {
        c.drawCircle(cx, cy, radius * 0.66f, paint)
    }
    return bmp
}
