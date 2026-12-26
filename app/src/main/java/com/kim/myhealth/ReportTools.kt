package com.kim.myhealth

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.provider.MediaStore
import android.content.ContentValues

/** 日报/周报本地保存为图片与系统分享。 */
object ReportTools {

    fun share(context: Context, report: HealthHistory.ReportCard) {
        val text = buildString {
            appendLine("${report.title} · AI Health for OPPO")
            appendLine(report.period)
            appendLine()
            appendLine(report.headline)
            appendLine()
            report.bullets.forEach { appendLine("· $it") }
            appendLine()
            appendLine("数据缺口：${report.gaps.joinToString("、")}")
            appendLine()
            appendLine("消费级趋势信号，仅供参考，不替代医疗诊断。")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, report.title)
        }
        context.startActivity(Intent.createChooser(intent, "分享${report.title}"))
    }

    fun saveImage(context: Context, report: HealthHistory.ReportCard): String {
        val w = 1080
        val lines = mutableListOf<Pair<String, Float>>()
        lines.add("AI Health for OPPO · ${report.title}" to 44f)
        lines.add(report.period to 24f)
        lines.add("" to 18f)
        lines.add(report.headline to 32f)
        lines.add("" to 18f)
        report.bullets.forEach { lines.add("· $it" to 26f) }
        lines.add("" to 18f)
        lines.add("数据缺口：${report.gaps.joinToString("、")}" to 22f)
        lines.add("" to 14f)
        lines.add("消费级趋势信号，仅供参考，不替代医疗诊断。" to 22f)
        val h = 130 + (lines.sumOf { (it.second * 1.65f).toInt() }) + 80
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#FAF8F5"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2E2620") }
        val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8C7E70") }
        var y = 96f
        lines.forEachIndexed { idx, (line, size) ->
            if (line.isBlank()) { y += size; return@forEachIndexed }
            paint.textSize = size
            paint.typeface = if (idx == 0 || idx == 3) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            val p = if (idx == 1 || idx == lines.lastIndex) muted else paint
            canvas.drawText(line, 64f, y, p)
            y += size * 1.65f
        }
        val name = "AIHealth_${report.title}_${java.time.LocalDate.now()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AIHealth")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw Exception("无法创建相册图片")
        context.contentResolver.openOutputStream(uri)?.use { os ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)
        } ?: throw Exception("无法写入相册图片")
        return name
    }
}
