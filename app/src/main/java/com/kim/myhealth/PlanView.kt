package com.kim.myhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
fun PlanAndTagsPage(
    context: Context,
    revision: Int,
    onChanged: () -> Unit,
) {
    var plan by remember(revision) { mutableStateOf(LocalStore.loadPlan(context)) }
    var review by remember(revision) { mutableStateOf(plan?.review ?: "") }
    val today = LocalDate.now().toString()

    SectionCard(
        "7 天个人化计划",
        if (plan == null) "依据近 7 天步数、睡眠、静息心率与自有器械生成" else "起始 ${plan!!.start} · 已完成 ${plan!!.days.count { it.done }} / ${plan!!.days.size}",
        pill = if (plan == null) "未生成" else "进行中",
        pillTone = StatusTone.INFO,
    ) {
        if (plan == null) {
            SoftButton("生成 7 天计划", primary = true, onClick = {
                LocalStore.generatePlan(context)
                onChanged()
            })
        } else {
            plan!!.days.forEachIndexed { i, d ->
                val isToday = d.date == today
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp),
                ) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            "D${d.day} · ${d.date.takeLast(5)} · ${d.focus}",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isToday) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = d.done,
                            onClick = { LocalStore.toggleDone(context, i); onChanged() },
                            label = { Text(if (d.done) "已完成" else "打卡") },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    d.actions.forEach { a -> Text("· $a", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton("重新生成计划", onClick = { LocalStore.generatePlan(context); onChanged() })
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = review,
                onValueChange = { review = it },
                label = { Text("本周复盘（睡眠 / 力量容量 / 体成分感受）") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            SoftButton("保存复盘", primary = true, onClick = {
                LocalStore.saveReview(context, review)
                onChanged()
            })
        }
    }
    Spacer(Modifier.height(14.dp))

    val entries = LocalStore.tags(context)
    val todayCodes = entries.filter { it.date == today }.map { it.value }.toSet()
    SectionCard("轻量标签记录", "内置 15 个日常标签 · 今日已记 ${todayCodes.size} 个") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LocalStore.TAGS.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (code, name) ->
                        FilterChip(
                            selected = code in todayCodes,
                            onClick = { LocalStore.addTag(context, code); onChanged() },
                            label = { Text(name, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("累计 ${entries.size} 条标签记录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(14.dp))

    SectionCard("标签 × 指标线索", "累计 ≥30 天后启用 · 相关不等于因果") {
        LocalStore.tagInsights(context).forEach { s ->
            Row(modifier = Modifier.padding(vertical = 4.dp)) {
                Text("·", color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.padding(start = 6.dp))
                Text(s, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    InfoBanner("计划与标签仅保存在本设备，不上传；行动建议仅作自我管理参考，不替代医疗或专业训练处方。")
}
