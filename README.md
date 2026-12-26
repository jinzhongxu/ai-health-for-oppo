# AI Health for OPPO

> **把 OPPO 健康 / Health Connect 里的个人健康数据，变成可追问、可验证、本地优先的 AI 健康与运动分析助手。**
> **An unofficial, local-first AI health & workout analyst for OPPO Health / Health Connect data.**

[![Android CI](https://github.com/jinzhongxu/ai-health-for-oppo/actions/workflows/android.yml/badge.svg)](https://github.com/jinzhongxu/ai-health-for-oppo/actions/workflows/android.yml)
[![Latest Release](https://img.shields.io/github/v/release/jinzhongxu/ai-health-for-oppo?include_prereleases&label=APK)](https://github.com/jinzhongxu/ai-health-for-oppo/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

> ⚠️ **非官方项目 / Unofficial project**：本项目是第三方开源爱好者作品，**与 OPPO、小米 / 米家、Google、DeepSeek 均无关联，也未获其认可或赞助**。OPPO、ColorOS、小米、米家等名称与商标归其权利人所有。本项目仅读取用户本人授权的数据，**不提供医疗诊断**。

---

## 中文

### 这是干什么的？解决什么问题？

OPPO 健康（以及多数手环/手表 App）有数据，但分析通常停留在固定评分和模板化结论，很难按自己的问题进一步追问；同时数据散落在 App、体脂秤、不同平台里，导出和二次分析成本高。

本项目是一个 Android 个人健康数据工作台 + AI 分析助手：

- **把个人数据汇总到本机**：通过 **Health Connect** 读取 OPPO 健康等写入的步数、睡眠、心率、HRV、血氧、运动记录等；可选同步 **米家体重秤 / 体脂秤**（授权后从账号下的秤设备中选择：体脂秤含 21 项体成分，体重秤仅体重）；可选通过非官方只读接口同步 OPPO 健康云端的细分指标（腕温、睡眠 HRV、呼吸暂停评估等）；配置后还可按需下载单次运动的逐点详情（1Hz 心率/配速/步频/跑姿/海拔/GPS）并缓存本地。
- **把数据变成可追问的分析**：内置一个**本地工具驱动的 AI Agent**。模型不是一次性塞一段固定摘要，而是根据你的问题，**自行调用 14 个本地只读工具**（睡眠、恢复、区间对比、运动列表、体成分、生命征象、证据库、分析框架等）取数，再结合你的个人档案给出可执行建议。
- **本地优先、自带模型**：数据默认只存在手机本地；你使用**自己的 API Key**（DeepSeek 或任意 OpenAI 兼容且支持 tools 的模型端点）。只有你主动提问时，问题与本次选中的工具结果才会发给你配置的模型端点。无账号、无遥测、无广告、无内置个人数据。
- **证据与护栏**：内置 30 篇精简循证文献（按主题与关键结论整理，A/B/C 分级）+ 3 个可选分析框架（恢复、训练负荷、单次运动复盘）。AI 的证据卡必须来自本地证据库，库外引用会被确定性代码删除；同时有急症/诊断类输入的输入过滤、输出护栏、工具循环上限与回退模式。
- **健康报告与计划**：今日概览、趋势、睡眠分期、体成分、基线对比、运动记录、7 天计划、日报/周报、JSONL 导出。

一句话：**不是又一个「健康打分」App，而是一个你能自己掌控数据、自带模型、还能追问证据的个人健康分析师。**

### 主要功能

| 模块 | 内容 |
|---|---|
| 今日 | 今日活动/步数/睡眠/恢复概览、数据缺口提示（空白不按 0 处理）、最近运动、横跨零点自动刷新 |
| 数据 | 概览 · 趋势 · 睡眠 · 体成分 · 基线 · 运动记录（左右滑动切换）；概览内嵌日报/周报；「7 天计划」二级页 |
| 运动详情页 | 点击任意运动记录进入：高德地图底图轨迹（每公里标记、起终点）、每公里分段、心率/配速/步频/海拔曲线、跑步姿势；首次查看按需下载并缓存本地 |
| AI 顾问 | 多轮 Function Calling、14 个本地只读工具（含按需下载的运动逐点详情 `get_workout_detail`）、流式输出、证据卡 / 行动建议 / 澄清卡片、对话本地保存、`ai_trace.jsonl` 调试轨迹、旧「事实包」单轮模式自动回退 |
| 数据源 | Health Connect（全部只读）、米家体脂秤云授权（可选，扫码登录）、OPPO 健康云端只读（可选，默认关闭，见下方说明） |
| 设置 | 个人档案、数据源与授权、AI 模型（Base URL / 模型名 / API Key / 温度）、导出与清理、隐私与免责声明 |

### 适用设备与前置条件

- **Android 手机**：Android 8.0（API 26）及以上；需要设备可用 **Health Connect**（Android 14+ 内置，较旧系统需另行安装）。本项目在 OPPO 手机（PLQ110）+ OPPO Watch S2 上实测。
- **数据来源**：OPPO 健康 / 手表已把数据写入 Health Connect；其他厂商的 Health Connect 数据同样可读。
- **米家体重秤 / 体脂秤（可选）**：支持米家 App 扫码授权的秤类设备，体重秤与体脂秤均可接入。授权后会列出该米家账号下的秤，由你选择接入哪一台并记住；体脂秤提供 21 项体成分，体重秤仅体重。不连接不影响其他功能。
- **OPPO 云端细分指标（可选，默认不启用）**：属于非官方私有接口。**开源仓库不包含任何 OPPO 应用标识、密钥或协议常量**；公开构建默认关闭该能力（设置页显示「未配置」）。如需自用，请将 `local.properties.example` 复制为 `local.properties` 并填入你自行合法获取的 `OPPO_*` 值后自行构建（值可从开源项目 [foxlesbiao/oppo-health-cloud-mcp](https://github.com/foxlesbiao/oppo-health-cloud-mcp) 对照获取）；也可通过环境变量 / GitHub Actions Secrets 注入。使用前请自行评估第三方服务条款与账号风险。
- **AI 模型**：需要自备 DeepSeek API Key 或任意兼容 OpenAI `chat/completions` 且支持 `tools` 的端点。不填 Key 时数据浏览功能仍可用，仅 AI 对话不可用。

### 下载即用吗？

**是「可安装即运行」，但不是「装上就有数据」：**

- 每个版本的安装包可从 **[Releases](https://github.com/jinzhongxu/ai-health-for-oppo/releases)** 或 GitHub Actions 的构建产物下载（**debug 签名**，安装时需允许「未知来源」）。当前没有上架应用商店。
- 仓库不内置任何个人健康数据、API Key 或第三方密钥。首次启动需要你：授权 Health Connect →（可选）扫码登录米家 → 在「设置 → AI 模型」填入自己的 API Key。
- 公开版 APK **不包含 OPPO 云端直连**（未配置 `OPPO_*` 常量）；它通过 Health Connect 读取 OPPO 健康已同步的数据。想要更细的 OPPO 私有指标或运动逐点详情，需要你自行按上文配置并构建（AI 工具的 `get_workout_detail` 会按需下载详情文件并缓存本地；未配置时返回 `NOT_AVAILABLE`）。
- 没填 API Key、没授权数据时也可以打开应用和查看设置，只是数据页与 AI 尚不可用。

### 每个提交都能带安装包吗？

可以，已通过 GitHub Actions 配好（`.github/workflows/android.yml`）：

- **每次 push / PR**：自动编译 Debug APK，并上传到该次运行的 **Artifacts**（`ai-health-for-oppo-debug-<commit sha>`，保留 90 天）。在 Actions → 对应运行 → Artifacts 即可下载。
- **推送 `v*` 标签**（如 `v0.1.0`）：自动创建 GitHub Release，并把 APK 附在 Release 资产中，长期可下载。
- **不把 APK 直接提交进 Git 历史**：二进制文件会让仓库迅速膨胀，因此采用「每次提交有 CI 产物、每个版本有 Release 资产」。如果你确实需要在仓库内保留 APK，可另建 `releases` 分支，但不推荐。
- 当前 CI 产出为 **debug 签名**，仅供体验/测试；如需正式签名的 release APK，需要配置自己的 keystore（可通过 GitHub Secrets 接入，欢迎提 PR）。

### 自行构建

需要 JDK 17、Android SDK（platform 36）。仓库自带 Gradle Wrapper（8.11.1）：

```bash
git clone https://github.com/jinzhongxu/ai-health-for-oppo.git
cd ai-health-for-oppo
cp local.properties.example local.properties   # 可选：填入 sdk.dir 与自用的 OPPO_* 配置
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 配置项（敏感信息均不入库）

| 配置项 | 用途 | 是否需要 |
|---|---|---|
| 应用内「AI 模型」页的 API Key | 你选择的模型端点密钥，使用 Android Keystore 加密保存在本机 | 用 AI 时需要（不随仓库分发） |
| `local.properties` / 环境变量 `OPPO_APP_ID` `OPPO_APP_KEY_VERSION` `OPPO_DYN` `OPPO_STAT` `OPPO_ENC` `OPPO_SPORT_RSA_PUB` | 仅启用可选的 OPPO 云端只读同步；仓库不提供真实值，示例见 `local.properties.example` | 可选，默认关闭 |
| `local.properties` 的 `sdk.dir` | 本机 Android SDK 路径 | 本机构建需要 |
| 米家账号 | 在 App 内扫码登录授权，不写入仓库 | 用米家体脂秤时需要 |

仓库内**不包含**：个人档案默认值、个人健康历史归档（`assets/health_history.json` 已加入 `.gitignore`）、OPPO 第三方协议常量、API Key、keystore、任何抓包/登录脚本。

### 隐私与合规声明

- **本地优先**：数据保存在应用私有目录与 Android Keystore 加密存储中；卸载应用或在设置中清除即删除。无分析 SDK、无崩溃上报、无账号系统。
- **网络请求**：仅在你主动操作时发往：① 你配置的 AI 模型端点（携带你的提问、对话上下文和本次工具返回的数据）；② 你授权后的米家云（可选）；③ 你自行配置后的 OPPO 健康云端（可选）。
- **循证内容**：内置证据库是对公开文献的简短摘要与题录，仅供信息参考，可能存在整理误差；引用不代表原作者或期刊背书。**本应用不是医疗器械，所有内容不构成医疗诊断或治疗建议**；如有不适或异常，请咨询专业医生或及时就医。
- **第三方接口**：OPPO 健康云端与米家云同步均为非官方接口，可能随时失效或受服务条款约束；仅用于读取你本人账号数据，请自行评估风险，优先使用官方 Health Connect 通道。

详见 [PRIVACY.md](PRIVACY.md) 与 [NOTICE.md](NOTICE.md)。

### 路线图 / 已知限制

- 运动逐点详情（每秒心率、每公里分段、触地时间、垂直振幅、GPS 轨迹等）为**按需下载**：需自行配置 OPPO 云端直连并导入凭证；首次查询某次运动时下载、解密并缓存本地，之后直接读缓存。未配置/未授权/下载失败时返回 `NOT_AVAILABLE`，AI 不会编造。分段由逐秒累计距离切分（每公里，含尾段）。
- 运动详情页使用**高德地图**作为轨迹底图（与 OPPO 健康一致，GPS 坐标经 CoordinateConverter 从 WGS-84 转 GCJ-02）。接入方式与 `OPPO_*` 相同：`local.properties` 写入 `AMAP_API_KEY`（高德开放平台申请，绑定包名与签名 SHA1），并在高德控制台同意合规要求；同时需要把官方 SDK 包（jar + 已做 16KB 页对齐的 `.so`，约 45 MB）放到 `app/libs/` 与 `app/src/main/jniLibs/arm64-v8a/`（CI 会自动下载，目录已加入 `.gitignore`）。未配置 Key 时自动回退为自绘示意轨迹。
- 手表型号显示：`deviceType` 中的型号代码（如 `OWW265`）会映射为产品名（如 `OPPO Watch S2`），覆盖 OPPO Watch 全系与一加手表 2，未收录的代码原样显示。
- OPPO 云端与米家云均依赖第三方非官方接口，稳定性无法保证。
- 睡眠分期、HRV、腕温、恢复分等均为消费级趋势信号或本地透明估算，不是临床测量。
- Release 正式签名、多语言 UI 尚未提供（README 为中英双语，App UI 目前为简体中文）。

关键词 / Keywords：OPPO Health、OPPO Watch、Health Connect、AI 健康助手、运动数据分析、function calling、本地优先、隐私、Android、Jetpack Compose、Kotlin、DeepSeek。

---

## English

### What is this and what problem does it solve?

Consumer wearables produce a lot of health data, but the built-in insights are usually fixed scores and templated conclusions — hard to question or drill into. Data is also scattered across apps and scales, making export and custom analysis painful.

**AI Health for OPPO** is an Android personal health workspace with a tool-using AI analyst:

- **Bring your data together, on-device**: reads steps, sleep, heart rate, HRV, SpO₂, workouts and more from **Health Connect** (where OPPO Health and other apps write); optionally syncs from **Mi Home weight / body-composition scales** after QR authorization (you pick which scale on your account to use; body-composition scales provide 21 metrics, weight-only scales provide weight); optionally reads finer OPPO Health cloud metrics (wrist temperature, sleep HRV, apnea assessment, etc.) through an unofficial read-only interface; when configured, it can also download per-sample workout details on demand (1 Hz heart rate, pace, cadence, running form, elevation, GPS) and cache them locally.
- **Ask real questions**: a hand-written **local-tool-calling agent**. Instead of stuffing a fixed summary into one prompt, the model chooses from **14 local read-only tools** (sleep, recovery, period comparison, workouts, body composition, vitals, evidence library, playbooks, …) based on your question, then answers with actionable suggestions grounded in your own data.
- **Local-first, bring your own model**: data stays on your phone. You supply your own API key for DeepSeek or any OpenAI-compatible endpoint that supports `tools`. Your question and the selected tool results are sent to your configured endpoint only when you ask. No accounts, no analytics, no bundled personal data.
- **Evidence & guardrails**: a compact library of 30 graded evidence entries (A/B/C) and 3 optional playbooks (recovery, training load, single-workout review). Evidence cards must come from the in-app library; out-of-library citations are dropped deterministically. Input/output safety filters, tool-loop caps, timeouts and a legacy fallback mode are included.
- **Reports & plans**: today overview, trends, sleep stages, body composition, baseline comparison, workout history, 7-day plans, daily/weekly reports and JSONL export.

**TL;DR:** not yet another score-only health app — a local-first personal health analyst you can question, with your own model and traceable evidence.

### Features

| Area | What it does |
|---|---|
| Today | Today's activity/steps/sleep/recovery overview, data-gap notes (blank ≠ 0), recent workouts, midnight rollover refresh |
| Data | Overview · Trends · Sleep · Body composition · Baseline · Workouts (swipe between pages); daily/weekly report cards embedded in Overview; 7-day plan sub-page |
| Workout detail | Tap any workout record for an AMap-basemap route (km markers, start/end), per-km splits, HR/pace/cadence/elevation curves and running form; fetched on demand and cached locally |
| AI Advisor | Multi-round function calling, 14 local read-only tools (including on-demand per-sample workout details via `get_workout_detail`), streaming output, evidence / action / clarification cards, local chat history, `ai_trace.jsonl` trace, automatic fallback to legacy single-turn "fact pack" mode |
| Data sources | Health Connect (read-only), Mi Home scale cloud (optional, QR login), OPPO Health cloud (optional, disabled by default — see below) |
| Settings | Profile, sources & permissions, AI model (base URL / model / API key / temperature), export & clear data, privacy & disclaimers |

### Supported devices & requirements

- **Android phone**: Android 8.0 (API 26)+ with **Health Connect** available (built into Android 14+, installable on older versions). Tested on an OPPO phone (PLQ110) with OPPO Watch S2.
- **Data source**: OPPO Health / your watch must sync data into Health Connect. Health Connect data from other vendors also works.
- **Mi Home weight / body-composition scales (optional)**: any scale (weight-only or body-composition) authorized via Mi Home QR. After authorization the app lists the scales on your account and lets you choose which one to use, then remembers it. Weight-only scales provide weight; body-composition scales provide 21 metrics. Not required for other features.
- **OPPO cloud fine-grained metrics (optional, off by default)**: unofficial private interface. **This repository ships no OPPO app identifiers, keys or protocol constants.** Public builds keep it disabled ("Not configured" in Settings). To enable it for personal use, copy `local.properties.example` to `local.properties`, fill in `OPPO_*` values you obtained lawfully yourself (see the open-source [foxlesbiao/oppo-health-cloud-mcp](https://github.com/foxlesbiao/oppo-health-cloud-mcp) for reference), and build locally (or inject them as environment variables / GitHub Actions secrets). Evaluate third-party ToS and account risk before use.
- **AI model**: bring your own DeepSeek API key or any OpenAI-compatible `chat/completions` endpoint supporting `tools`. Without a key, data pages still work; only AI chat is disabled.

### Can I download and use it right away?

**Install-and-run: yes. Plug-and-play-with-your-data: no.**

- Grab the APK from **[Releases](https://github.com/jinzhongxu/ai-health-for-oppo/releases)** or the artifacts of a GitHub Actions run. Builds are **debug-signed**; allow installation from unknown sources. Not on any app store.
- No personal health data, API keys or third-party secrets are bundled. On first launch you grant Health Connect permissions, optionally scan the Mi Home QR code, and enter your own API key under Settings → AI Model.
- Public APKs **do not include OPPO cloud sync** (no `OPPO_*` constants configured); they read OPPO Health data that has been synced to Health Connect. Finer private metrics and per-sample workout details require a self-built APK as described above (the `get_workout_detail` AI tool downloads the detail file on demand and caches it locally; without configuration it returns `NOT_AVAILABLE`).
- Without a key or granted data you can still open the app and settings; data pages and AI will stay empty until configured.

### Does every commit ship an APK?

Yes — configured in `.github/workflows/android.yml`:

- **Every push / PR** builds a debug APK and uploads it as an **artifact** of that run (`ai-health-for-oppo-debug-<sha>`, kept for 90 days). Find it under Actions → run → Artifacts.
- **Pushing a `v*` tag** (e.g. `v0.1.0`) creates a GitHub Release and attaches the APK as a release asset for permanent download.
- **Binaries are not committed to Git history** to keep the repository lean. If you really need APKs inside the repo, use a separate `releases` branch — not recommended.
- CI artifacts are **debug-signed** for evaluation. Properly signed release builds require your own keystore (can be wired through GitHub Secrets; PRs welcome).

### Build from source

Requirements: JDK 17, Android SDK (platform 36). Gradle Wrapper 8.11.1 is included.

```bash
git clone https://github.com/jinzhongxu/ai-health-for-oppo.git
cd ai-health-for-oppo
cp local.properties.example local.properties   # optional: sdk.dir and your own OPPO_* values
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### Configuration (no secrets in the repo)

| Setting | Purpose | Required? |
|---|---|---|
| API key in-app (Settings → AI Model) | Key for your chosen model endpoint; stored on-device with Android Keystore encryption | For AI chat (never shipped) |
| `local.properties` / env vars `OPPO_APP_ID` `OPPO_APP_KEY_VERSION` `OPPO_DYN` `OPPO_STAT` `OPPO_ENC` `OPPO_SPORT_RSA_PUB` | Only for optional OPPO cloud read-only sync; real values are not provided — see `local.properties.example` | Optional, disabled by default |
| `sdk.dir` in `local.properties` | Local Android SDK path | For local builds |
| Mi account | Authorized by QR scan inside the app; never stored in repo | For Mi scale sync |

**Not included in the repo**: personal profile defaults, personal health archive (`assets/health_history.json` is gitignored), OPPO third-party protocol constants, API keys, keystores, or any packet-capture/login helper scripts.

### Privacy & compliance notes

- **Local-first**: data lives in app-private storage and Android Keystore-encrypted preferences. Uninstalling or clearing app data removes it. No analytics SDK, no crash reporting, no accounts.
- **Network calls** happen only when you initiate them: ① your configured AI model endpoint (your question, chat context and selected tool results); ② Mi Home cloud after your authorization (optional); ③ OPPO Health cloud only if you self-configure it (optional).
- **Evidence content**: the built-in library contains short summaries and citations of public research for information only; summaries may contain errors and do not imply endorsement by authors or journals. **This app is not a medical device; nothing here is medical diagnosis or treatment advice.** Consult a professional for symptoms or concerns.
- **Third-party interfaces**: OPPO Health cloud and Mi Home cloud sync use unofficial interfaces that may change or violate third-party terms. They only read your own account data; use at your own risk and prefer the official Health Connect path.

See [PRIVACY.md](PRIVACY.md) and [NOTICE.md](NOTICE.md).

### Roadmap / known limitations

- Per-sample workout details (second-by-second HR, per-kilometre splits, ground contact time, vertical oscillation, GPS tracks) are **downloaded on demand**: configure OPPO cloud read-only access and import credentials; the first query for a workout downloads, decrypts and caches the detail file locally, and later queries read the cache. Without configuration/authorization or on download failure the tool returns `NOT_AVAILABLE`; the AI never invents numbers. Splits are derived from the per-second cumulative distance (1 km splits plus a final partial split).
- The workout detail page uses **AMap** as the route basemap (same as OPPO Health; GPS coordinates are converted from WGS-84 to GCJ-02 via CoordinateConverter). Setup mirrors `OPPO_*`: put `AMAP_API_KEY` in `local.properties` (apply at lbs.amap.com, bind package name + signing SHA1) and place the official SDK bundle (jar + 16KB-page-aligned `.so`, ~45 MB) into `app/libs/` and `app/src/main/jniLibs/arm64-v8a/` (CI downloads it automatically; both dirs are gitignored). Without a key the page falls back to a self-drawn sketch track.
- Watch model display: model codes in `deviceType` (e.g. `OWW265`) are mapped to product names (e.g. `OPPO Watch S2`), covering the OPPO Watch line and OnePlus Watch 2; unknown codes are shown as-is.
- OPPO cloud and Mi cloud rely on unofficial interfaces and may break.
- Sleep stages, HRV, wrist temperature and the recovery score are consumer-grade trend signals or transparent local estimates, not clinical measurements.
- Signed release builds and localized UI are not yet provided (README is bilingual; app UI is Simplified Chinese).

---

## 鸣谢 / Acknowledgements

本项目的协议研究、接口兼容与数据接入参考了以下开源项目（均为 MIT 许可，版权归原作者所有；本项目与它们没有隶属或背书关系）：

- [foxlesbiao/oppo-health-cloud-mcp](https://github.com/foxlesbiao/oppo-health-cloud-mcp) — OPPO 健康云端只读客户端与 MCP。**本项目可选的 OPPO 云端同步得以实现，主要参考了它的接口与签名研究**；想自己填写 `local.properties` 里的 `OPPO_*` 常量，也可以直接对照这个项目。
- [AlexxIT/SmartScaleConnect](https://github.com/AlexxIT/SmartScaleConnect) — 跨生态智能秤数据同步。
- [Sowevo/ha-xiaomi-scale-cloud](https://github.com/Sowevo/ha-xiaomi-scale-cloud) — 米家体重秤云端报告（Home Assistant 集成）。
- [jonathanmullerr/xiaomi-s400](https://github.com/jonathanmullerr/xiaomi-s400) — 米家 S400 体脂秤云端读取 / 扫码登录参考。
- [bqj6666/OHSync](https://github.com/bqj6666/OHSync) — 把国行 OPPO 健康数据同步进 Health Connect 的 LSPosed 模块（需要 root / Xposed 环境）。国行 OPPO 健康本身不写入 Health Connect，想走公开版的 Health Connect 路线时可用于配套桥接。

感谢以上作者及所有公开分享健康数据接口研究的开源社区成员。

---

This project referenced the following open-source projects for protocol research, interface compatibility and data access (all MIT-licensed; copyright belongs to their authors; this project is not affiliated with or endorsed by them):

- [foxlesbiao/oppo-health-cloud-mcp](https://github.com/foxlesbiao/oppo-health-cloud-mcp) — OPPO Health cloud read-only client & MCP server. **Our optional OPPO cloud sync was made possible mainly by its protocol/signature research**; you can also use it as a reference for filling the `OPPO_*` values in `local.properties`.
- [AlexxIT/SmartScaleConnect](https://github.com/AlexxIT/SmartScaleConnect) — cross-ecosystem smart-scale sync.
- [Sowevo/ha-xiaomi-scale-cloud](https://github.com/Sowevo/ha-xiaomi-scale-cloud) — Mi Home cloud scale reports (Home Assistant integration).
- [jonathanmullerr/xiaomi-s400](https://github.com/jonathanmullerr/xiaomi-s400) — Mi Scale S400 cloud library and QR login reference.
- [bqj6666/OHSync](https://github.com/bqj6666/OHSync) — LSPosed module that syncs mainland-China OPPO Health data into Health Connect (requires root / Xposed). Mainland OPPO Health does not write to Health Connect itself; this can bridge the gap if you want to use the public build's Health Connect path.

Thanks to these authors and to the wider open-source community sharing health-data interface research.

---

## License

[MIT](LICENSE) © 2026 kim
