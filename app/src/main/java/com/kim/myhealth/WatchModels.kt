package com.kim.myhealth

/**
 * OPPO / 一加手表型号代码（OPPO 健康运动记录里的 deviceType）到产品名的映射。
 *
 * 型号代码来自 OPPO 开放平台设备型号对照与各代产品公开资料；
 * 未收录的代码原样返回，避免猜错型号。
 */
object WatchModels {
    private val NAMES: Map<String, String> = mapOf(
        // 2026
        "OWW265" to "OPPO Watch S2",
        // 2025
        "OWW262" to "OPPO Watch S",
        "OWWE262" to "OPPO Watch S",
        "OWW261" to "OPPO Watch X3",
        "OWW263" to "OPPO Watch X3 Mini",
        "OWW264" to "OPPO Watch X3 Mini",
        // 2024
        "OWW251" to "OPPO Watch X2",
        "OWW242" to "OPPO Watch X2 Mini",
        "OPWW234" to "一加手表 2",
        // 2023
        "OWW231" to "OPPO Watch X",
        "OWW221" to "OPPO Watch 4 Pro",
        // 2022
        "OWW211" to "OPPO Watch 3 Pro",
        "OWW212" to "OPPO Watch 3",
        "OWW213" to "OPPO Watch SE",
        // 2021
        "OWW202" to "OPPO Watch 2（42mm 蓝牙）",
        "OW20W1" to "OPPO Watch 2（46mm）",
        "OW20W2" to "OPPO Watch 2（42mm）",
        "OW20W3" to "OPPO Watch 2（ECG）",
        // 2020
        "OW19W1" to "OPPO Watch（46mm）",
        "OW19W2" to "OPPO Watch（41mm）",
    )

    /** 设备型号代码 → 产品名；空返回 null，未收录返回原代码。 */
    fun label(code: String?): String? {
        val c = code?.trim().orEmpty()
        if (c.isEmpty()) return null
        return NAMES[c.uppercase()] ?: c
    }
}
