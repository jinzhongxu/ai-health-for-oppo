package com.kim.myhealth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 设置页二级路由：0 首页 / 1 个人档案 / 2 数据源与授权 / 3 AI 模型 / 4 备份与导出 / 5 隐私与边界 */
object SettingPage {
    const val HOME = 0
    const val PROFILE = 1
    const val SOURCES = 2
    const val MODEL = 3
    const val EXPORT = 4
    const val PRIVACY = 5
}

@Composable
fun SettingSubPage(
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalListBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/** 分组卡内的设置行：不再套一层描边小卡，改用发丝分隔线区分，触摸高度 ≥ 56dp。 */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    pill: String? = null,
    pillTone: StatusTone = StatusTone.NEUTRAL,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (pill != null) {
            Spacer(Modifier.width(8.dp))
            StatusPill(pill, pillTone)
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 设置行之间的内缩分隔线。 */
@Composable
private fun SettingDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 46.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
        thickness = 1.dp,
    )
}

@Composable
private fun ProfileChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.85f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
        )
    }
}

/** 设置首页：只做分组入口，授权/模型/导出/档案全部进二级页。 */
@Composable
fun SettingsHome(
    modifier: Modifier = Modifier,
    profile: Profile,
    hcGranted: Int,
    hcTotal: Int,
    miAuthorized: Boolean,
    modelConfig: ModelConfig,
    onOpen: (Int) -> Unit,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = LocalListBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            // 展示卡：不再承载点击编辑入口（与下方「智能与分析 → 个人档案」列表行重复），编辑走列表行
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.dp, Color(0xFFF0DFCB), RoundedCornerShape(22.dp)),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFFC67940), Color(0xFFE0A66E), Color(0xFFF0D2B0)),
                                ),
                            ),
                    )
                    Column(modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "个人档案",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.4.sp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(alpha = 0.8f))
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    "我的画像",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val headline = buildList {
                            if (profile.gender.isNotBlank()) add(profile.gender)
                            profile.age?.let { add("$it 岁") }
                        }.joinToString(" · ").ifEmpty { "未设置" }
                        Text(
                            headline,
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(10.dp))
                        val chips = buildList {
                            profile.heightCm?.let { add("身高 ${HealthHistory.fmt(it, 0)} cm") }
                            profile.targetWeightKg?.let { add("目标 ${HealthHistory.fmt(it, 1)} kg") }
                            if (profile.activityGoal.isNotBlank()) add(profile.activityGoal)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (chips.isEmpty()) {
                                ProfileChip("待补充档案")
                            } else {
                                chips.forEach { ProfileChip(it) }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "性别、出生日期、身高、目标体重与运动目的，用于年龄、代谢估算与 AI 建议",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "数据与设备", subtitle = "数据源授权、云同步与本地备份") {
                SettingRow(
                    icon = Icons.Rounded.Home,
                    title = "数据源与授权",
                    subtitle = "Health Connect · 米家体重/体脂秤 · OPPO 云端",
                    pill = if (hcGranted == hcTotal && miAuthorized) "已就绪" else "待检查",
                    pillTone = if (hcGranted == hcTotal && miAuthorized) StatusTone.SUCCESS else StatusTone.WARN,
                    onClick = { onOpen(SettingPage.SOURCES) },
                )
                SettingDivider()
                SettingRow(
                    icon = Icons.AutoMirrored.Rounded.List,
                    title = "数据备份与导出",
                    subtitle = "导出 Health Connect 原文 JSONL 归档",
                    onClick = { onOpen(SettingPage.EXPORT) },
                )
            }
        }

        item {
            SectionCard(title = "智能与分析", subtitle = "个人画像与大模型连接") {
                SettingRow(
                    icon = Icons.Rounded.Person,
                    title = "个人档案",
                    subtitle = "身高、目标体重、运动目的等",
                    pill = if (profile.isComplete) "已完善" else "待补充",
                    pillTone = if (profile.isComplete) StatusTone.SUCCESS else StatusTone.WARN,
                    onClick = { onOpen(SettingPage.PROFILE) },
                )
                SettingDivider()
                SettingRow(
                    icon = Icons.Rounded.Settings,
                    title = "AI 模型",
                    subtitle = "DeepSeek API Key、模型选择与连接",
                    pill = if (modelConfig.hasKey) modelConfig.model else "待配置",
                    pillTone = if (modelConfig.hasKey) StatusTone.SUCCESS else StatusTone.WARN,
                    onClick = { onOpen(SettingPage.MODEL) },
                )
            }
        }

        item {
            SectionCard(title = "说明", subtitle = "隐私、循证边界与设备口径") {
                SettingRow(
                    icon = Icons.Rounded.Lock,
                    title = "隐私与循证边界",
                    subtitle = "数据留存、发送范围与循证边界",
                    onClick = { onOpen(SettingPage.PRIVACY) },
                )
            }
        }
    }
}

/** 个人档案二级页：输入即预览年龄/BMR/BMI，保存后进入事实包。 */
@Composable
fun ProfileSettingsPage(
    context: android.content.Context,
    revision: Int,
    onChanged: () -> Unit,
) {
    val saved = remember(revision) { ProfileStore.load(context) }
    var gender by remember(revision) { mutableStateOf(saved.gender) }
    var birth by remember(revision) { mutableStateOf(saved.birthDate) }
    var height by remember(revision) { mutableStateOf(saved.heightCm?.toString() ?: "") }
    var target by remember(revision) { mutableStateOf(saved.targetWeightKg?.toString() ?: "") }
    var goal by remember(revision) { mutableStateOf(saved.activityGoal) }
    var message by remember { mutableStateOf("") }

    val draft = Profile(
        gender = gender,
        birthDate = birth.trim(),
        heightCm = height.trim().toDoubleOrNull(),
        targetWeightKg = target.trim().toDoubleOrNull(),
        activityGoal = goal,
    )
    val latestWeight = HealthHistory.latestWeightKg()
    val bmr = draft.bmrKcal(latestWeight)
    val bmi = draft.bmi(latestWeight)
    val dateValid = draft.birthDate.isEmpty() || runCatching {
        java.time.LocalDate.parse(draft.birthDate)
        draft.age != null
    }.getOrDefault(false)

    SectionCard(
        title = "基础信息",
        subtitle = "首次安装已按已知信息预填，修改后点保存生效",
        icon = Icons.Rounded.Person,
    ) {
        Text("性别", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("男", "女", "").forEach { g ->
                FilterChip(
                    selected = gender == g,
                    onClick = { gender = g },
                    label = { Text(if (g.isEmpty()) "不填写" else g) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = birth,
            onValueChange = { birth = it },
            label = { Text("出生日期（yyyy-MM-dd）") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            singleLine = true,
        )
        if (!dateValid) {
            Text("日期格式无效，请按 YYYY-MM-DD 填写", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = height,
            onValueChange = { height = it },
            label = { Text("身高（cm）") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = target,
            onValueChange = { target = it },
            label = { Text("目标体重（kg，可留空）") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        Spacer(Modifier.height(12.dp))
        Text("运动目的", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        ProfileStore.ACTIVITY_GOALS.chunked(2).forEach { rowGoals ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                rowGoals.forEach { g ->
                    FilterChip(
                        selected = goal == g,
                        onClick = { goal = if (goal == g) "" else g },
                        label = { Text(g) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Text(
            "再点一次可取消选择；AI 会按运动目的调整建议侧重点（不替代医疗诊断）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (!dateValid) {
                        message = "出生日期格式无效，未保存"
                        return@Button
                    }
                    message = if (ProfileStore.save(context, draft)) "已保存，将在下次生成事实包时生效" else "保存失败：系统 Keystore 不可用"
                    onChanged()
                },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("保存档案", maxLines = 1) }
            OutlinedButton(
                onClick = {
                    ProfileStore.clear(context)
                    gender = ""
                    birth = ""
                    height = ""
                    target = ""
                    goal = ""
                    message = "已清空，AI 将不再使用预设画像"
                    onChanged()
                },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("清空档案", maxLines = 1) }
        }
        if (message.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            InfoBanner(message, StatusTone.SUCCESS)
        }
    }

    SectionCard(
        title = "估算预览",
        subtitle = "仅用于理解口径，不作为临床能量处方",
        icon = Icons.Rounded.Build,
    ) {
        LabeledValue("年龄", draft.age?.let { "$it 岁" } ?: "—")
        LabeledValue("最近体重（体成分表）", latestWeight?.let { "${HealthHistory.fmt(it, 1)} kg" } ?: "—")
        LabeledValue("目标体重", draft.targetWeightKg?.let { "${HealthHistory.fmt(it, 1)} kg" } ?: "未设置")
        LabeledValue(
            "距目标体重",
            draft.weightToTargetKg(latestWeight)?.let { d ->
                when {
                    d > 0 -> "还需减 ${HealthHistory.fmt(d, 1)} kg"
                    d < 0 -> "还需增 ${HealthHistory.fmt(-d, 1)} kg"
                    else -> "已达标"
                }
            } ?: "—",
        )
        LabeledValue("运动目的", draft.activityGoal.ifBlank { "未设置" })
        LabeledValue("BMI（估算）", bmi?.let { HealthHistory.fmt(it, 1) } ?: "—")
        LabeledValue("基础代谢 BMR（估算）", bmr?.let { "${round1(it)} kcal/日" } ?: "—")
        Spacer(Modifier.height(10.dp))
        InfoBanner(
            "BMR 按 Mifflin-St Jeor 公式由性别/年龄/身高/体重估算，BMI 由身高与最近体重估算；均为算法估计，不等于实测代谢或体成分测量。所有档案字段仅存本设备，提问时随事实包一起发送。",
            StatusTone.NEUTRAL,
        )
    }
}

private fun round1(v: Double): String = (kotlin.math.round(v * 10) / 10).toString()
