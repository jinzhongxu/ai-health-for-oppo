package com.kim.myhealth

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    Text("数据用途与隐私说明", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "本应用仅供本人使用，只读访问 Health Connect 中的健康数据，" +
                            "不写入、不联网、不上传、不含任何统计或广告 SDK。\n\n" +
                            "读取到的数据仅导出到本应用私有目录，供本机后续分析使用。" +
                            "你可以在系统「设置 → 健康数据共享」中随时撤销权限，撤销后已导出的本地文件仍可自行删除。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
