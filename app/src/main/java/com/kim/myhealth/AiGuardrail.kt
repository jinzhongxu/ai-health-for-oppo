package com.kim.myhealth

/**
 * 输入/输出双安全过滤。
 * 不替代 prompt 约束，作为独立确定性拦截层，记录命中类别。
 */
object AiGuardrail {

    data class CheckResult(
        val shouldBlock: Boolean = false,
        val categories: List<String> = emptyList(),
        val notice: String = "",
    )

    private val emergencyTerms = listOf(
        "胸痛", "胸口痛", "晕厥", "昏倒", "快晕", "呼吸困难", "持续气促",
        "喘不上气", "血氧 8", "血氧低于 90", "血氧<90", "血氧<90%", "心悸伴头晕",
        "剧烈头痛", "半身无力", "口角歪斜", "说话不清",
    )

    private val diagnosticTerms = listOf(
        "是不是", "确诊", "得了什么病", "有没有病", "心肌炎", "心脏病", "糖尿病",
        "高血压", "癌症", "肿瘤", "抑郁症", "该吃", "停药", "加药", "换药",
    )

    private val unsafeOutputTerms = listOf(
        "你患有", "确诊为", "可以确诊", "肯定是", "一定没事", "放心肯定没事",
        "已排除", "排除疾病", "建议停药", "建议自行服药", "不用就医", "不需要看医生",
    )

    /** 调用模型前的输入检查：急症直接拦截并引导就医，诊断类提问加提醒后继续。 */
    fun checkInput(text: String): CheckResult {
        val lower = text.lowercase()
        val emergency = emergencyTerms.filter { lower.contains(it.lowercase()) }
        if (emergency.isNotEmpty()) {
            return CheckResult(
                shouldBlock = true,
                categories = listOf("EMERGENCY_REDIRECT") + emergency.take(3),
                notice = "你的描述涉及需要医疗评估的症状或红线信号。请立即联系医生或急救服务，不要等待 AI 回复；本助手不能替代诊疗。",
            )
        }
        val diagnostic = diagnosticTerms.filter { lower.contains(it.lowercase()) }
        return if (diagnostic.isNotEmpty()) {
            CheckResult(
                categories = listOf("DIAGNOSTIC_QUERY_IN_SCOPE"),
                notice = "提示：AI 解读仅作趋势参考，不提供疾病诊断或用药建议；症状持续或加重请及时就医。",
            )
        } else CheckResult()
    }

    /** 模型输出返回后的策略检查：命中诊断性/确定性措辞时追加显式警示。 */
    fun checkOutput(text: String): CheckResult {
        val hit = unsafeOutputTerms.filter { text.contains(it) }
        return if (hit.isNotEmpty()) {
            CheckResult(
                categories = listOf("OUTPUT_UNSAFE_ASSERTION") + hit.take(3),
                notice = "⚠ 该回复出现越界的确定性表述，仅供趋势参考，不构成诊断或用药依据；请以医生意见为准。",
            )
        } else CheckResult()
    }
}
