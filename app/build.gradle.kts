import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 第三方 OPPO 云端同步常量不入库：从 gitignored 的 local.properties 或 CI 环境变量读取。
// 未配置时 OPPO 云端直连关闭，其余功能（Health Connect / 米家 / AI）不受影响。
// 可配置项见 local.properties.example。
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val oppoBuildFields: Map<String, String> = listOf(
    "OPPO_APP_ID",
    "OPPO_APP_KEY_VERSION",
    "OPPO_DYN",
    "OPPO_STAT",
    "OPPO_ENC",
    "OPPO_SPORT_RSA_PUB",
).associateWith { key ->
    val raw = (localProps.getProperty(key) ?: System.getenv(key) ?: "").trim()
    "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
// 高德地图底图（可选）：未配置时详情页继续使用自绘轨迹，不加载任何地图 SDK。
val amapApiKey: String = (localProps.getProperty("AMAP_API_KEY") ?: System.getenv("AMAP_API_KEY") ?: "").trim()

android {
    namespace = "com.kim.myhealth"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kim.myhealth"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        oppoBuildFields.forEach { (field, value) -> buildConfigField("String", field, value) }
        buildConfigField(
            "String",
            "AMAP_API_KEY",
            "\"" + amapApiKey.replace("\\", "\\\\").replace("\"", "\\\"") + "\"",
        )
        manifestPlaceholders["AMAP_API_KEY"] = amapApiKey
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // AMap 3D map: official full package (jar + pre-16KB-aligned .so), fetched
    // into app/libs/ and app/src/main/jniLibs/ — see README "地图底图" section.
    implementation(files("libs/amap-3dmap-11.3.300.jar"))
    // Force the 16KB-page-aligned graphics-path (pulled transitively at 1.0.1 otherwise)
    implementation("androidx.graphics:graphics-path:1.1.0")
}
