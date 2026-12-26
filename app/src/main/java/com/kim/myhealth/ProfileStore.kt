package com.kim.myhealth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.time.LocalDate
import java.time.Period
import kotlin.math.round

/**
 * 个人档案：性别、出生日期、身高、目标体重、运动目的。
 * 用于年龄与 Mifflin-St Jeor 基础代谢估算（估算 ≠ 测量），以及事实包上下文。
 * 默认按用户已知信息预填，可在「设置 → 个人档案」随时修改或清空。
 */
data class Profile(
    val gender: String = "",          // 男 / 女 / 空
    val birthDate: String = "",       // yyyy-MM-dd / 空
    val heightCm: Double? = null,
    val targetWeightKg: Double? = null,
    val activityGoal: String = "",    // 保持健康 / 减脂塑形 / 改善睡眠 / 增强体能 / 空
) {
    val age: Int?
        get() = runCatching {
            val d = LocalDate.parse(birthDate)
            Period.between(d, LocalDate.now()).years.takeIf { it in 1..120 }
        }.getOrNull()

    val isComplete: Boolean get() = gender.isNotBlank() && age != null && heightCm != null

    val summary: String
        get() = buildList {
            if (gender.isNotBlank()) add(gender)
            age?.let { add("$it 岁") }
            heightCm?.let { add("${HealthHistory.fmt(it, 0)} cm") }
            targetWeightKg?.let { add("目标 ${HealthHistory.fmt(it, 1)} kg") }
            if (activityGoal.isNotBlank()) add("运动目的 $activityGoal")
        }.ifEmpty { listOf("未设置") }.joinToString(" · ")

    /** 距目标体重还差多少 kg：正数表示需减，负数表示需增；无目标或体重则 null。 */
    fun weightToTargetKg(currentWeightKg: Double?): Double? {
        if (currentWeightKg == null || targetWeightKg == null) return null
        return round((currentWeightKg - targetWeightKg) * 10) / 10
    }

    /** Mifflin-St Jeor 静息代谢估算，仅作趋势参考，不作临床能量处方。 */
    fun bmrKcal(weightKg: Double?): Double? {
        if (weightKg == null || gender !in listOf("男", "女") || age == null || heightCm == null) return null
        val base = 10 * weightKg + 6.25 * heightCm - 5 * age!!
        return round((base + if (gender == "男") 5 else -161) * 10) / 10
    }

    fun bmi(weightKg: Double?): Double? {
        if (weightKg == null || heightCm == null || heightCm <= 0) return null
        val h = heightCm / 100.0
        return round(weightKg / (h * h) * 10) / 10
    }
}

object ProfileStore {

    /** 运动目的可选项，进入事实包 profile.activity_goal。 */
    val ACTIVITY_GOALS = listOf("保持健康", "减脂塑形", "改善睡眠", "增强体能")

    private const val FILE_NAME = "profile_secure"
    private const val KEY_GENDER = "gender"
    private const val KEY_BIRTH = "birth_date"
    private const val KEY_HEIGHT = "height_cm"
    private const val KEY_TARGET = "target_weight_kg"
    private const val KEY_GOAL = "activity_goal"

    /** 首次安装不预填任何个人资料，由用户自行在设置中填写。 */
    val DEFAULT = Profile()

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        FILE_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load(context: Context): Profile = try {
        val p = prefs(context)
        if (!p.contains(KEY_GENDER) && !p.contains(KEY_BIRTH) && !p.contains(KEY_HEIGHT) && !p.contains(KEY_GOAL)) {
            DEFAULT
        } else {
            Profile(
                gender = p.getString(KEY_GENDER, "") ?: "",
                birthDate = p.getString(KEY_BIRTH, "") ?: "",
                heightCm = p.getString(KEY_HEIGHT, null)?.toDoubleOrNull(),
                targetWeightKg = p.getString(KEY_TARGET, null)?.toDoubleOrNull(),
                activityGoal = p.getString(KEY_GOAL, "") ?: "",
            )
        }
    } catch (e: Exception) {
        DEFAULT
    }

    fun save(context: Context, profile: Profile): Boolean = try {
        prefs(context).edit()
            .putString(KEY_GENDER, profile.gender)
            .putString(KEY_BIRTH, profile.birthDate.trim())
            .putString(KEY_HEIGHT, profile.heightCm?.toString() ?: "")
            .putString(KEY_TARGET, profile.targetWeightKg?.toString() ?: "")
            .putString(KEY_GOAL, profile.activityGoal)
            .apply()
        true
    } catch (e: Exception) {
        false
    }

    fun clear(context: Context) {
        runCatching {
            prefs(context).edit()
                .putString(KEY_GENDER, "")
                .putString(KEY_BIRTH, "")
                .putString(KEY_HEIGHT, "")
                .putString(KEY_TARGET, "")
                .putString(KEY_GOAL, "")
                .apply()
        }
    }
}
