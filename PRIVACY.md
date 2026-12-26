# 隐私说明 / Privacy Policy

适用项目：**AI Health for OPPO**（非官方开源项目）
Project: **AI Health for OPPO** (unofficial open-source project)
更新日期 / Updated: 2026-12-26

## 中文

### 1. 本地优先

本应用不提供账号系统，不收集遥测、广告标识或崩溃统计。你的健康数据、对话记录、个人档案与模型设置默认只保存在本机：

- 敏感设置（AI API Key、个人档案、OPPO / 米家云凭证）使用 Android Keystore + EncryptedSharedPreferences 加密保存；
- 健康历史、对话记录、导出文件保存在应用私有目录；
- 开源仓库不包含任何个人健康数据或默认个人档案，首次安装时个人档案为空。

### 2. 网络请求与数据去向

只有在**你主动操作**时才会发起网络请求：

1. **AI 模型端点**（你自行配置的 DeepSeek 或 OpenAI 兼容服务）：发送你的提问、最近对话上下文、系统提示词，以及本次模型选择调用的本地只读工具返回的数据；不会自动上传完整健康数据库。请同时遵守你所用模型服务的隐私条款。
2. **米家云（可选）**：仅在你扫码授权后，使用你的登录凭据读取本人账号下的体脂秤测量记录；不上传、不修改云端数据。
3. **OPPO 健康云端（可选，默认关闭，需自行构建配置）**：仅读取本人账号下的健康数据；当你在 AI 对话中查询某次运动的逐点详情时，会按需从 OPPO 提供的对象存储地址下载该次运动的加密详情文件，解密后缓存在应用私有目录（`files/sport/details/`），后续查询直接读本地缓存。接口非 OPPO 官方公开 API，使用风险与条款合规由使用者自行评估。

除此之外，应用不向任何服务器发送数据；没有分析 SDK、广告 SDK 或推送服务。

### 3. 权限用途

- **Health Connect 只读权限**：读取步数、距离、心率、HRV、血氧、呼吸频率、睡眠、运动、体重/体脂等记录，用于本地展示与分析；本应用**不写入** Health Connect。
- **网络权限**：仅用于上述你主动触发的模型 / 米家 / OPPO 云端请求。
- 不申请通讯录、位置、短信、相机或存储读写权限（导出图片/文件时通过系统媒体库 API 保存）。

### 4. 数据删除

- 在应用内清除对话、清除云端凭证（会同时删除已下载的运动逐点详情缓存）或清除应用数据；
- 卸载应用会删除应用私有目录与加密存储；
- 已导出到系统相册或共享给其他应用的文件需要你自行删除。

### 5. 医疗免责声明

本应用不是医疗器械，所有分数、趋势、提示和 AI 回复仅供个人健康管理参考，不构成医疗诊断、治疗建议或用药指导。消费级设备指标存在误差；如有不适、症状持续或加重，请咨询专业医生或及时就医。紧急情况请直接联系当地急救服务。

---

## English

### 1. Local-first

No accounts, no telemetry, no advertising identifiers and no crash analytics. Your health data, chat history, profile and model settings stay on your device by default:

- Sensitive settings (AI API key, profile, OPPO / Mi cloud credentials) are encrypted with Android Keystore + EncryptedSharedPreferences;
- Health history, conversations and exports are stored in app-private storage;
- The repository ships no personal health data and no default profile; the profile is empty on a fresh install.

### 2. Network requests and data flows

Network requests happen only when **you initiate them**:

1. **AI model endpoint** (your own DeepSeek or OpenAI-compatible service): sends your question, recent chat context, system prompt and the results of the local read-only tools the model chose to call. Your full health database is not uploaded automatically. The privacy policy of your chosen model provider also applies.
2. **Mi Home cloud (optional)**: after you authorize via QR login, credentials are used only to read your own scale measurements; nothing is uploaded or modified.
3. **OPPO Health cloud (optional, off by default, requires a self-configured build)**: reads only your own account data. When you ask the AI about a specific workout's per-sample details, the app downloads that workout's encrypted detail file on demand from the OPPO object-storage URL, decrypts it and caches it in app-private storage (`files/sport/details/`); later queries read the local cache. It is an unofficial interface, not a public OPPO API; you are responsible for evaluating terms and risks.

No other servers receive data. There are no analytics, ads or push SDKs.

### 3. Permissions

- **Health Connect read permissions**: steps, distance, heart rate, HRV, SpO₂, respiratory rate, sleep, exercise, weight/body fat, etc., used for on-device display and analysis. The app does **not** write to Health Connect.
- **Internet**: only for the user-initiated model / Mi / OPPO cloud requests above.
- No contacts, location, SMS, camera or broad storage permissions (exported images use the system MediaStore API).

### 4. Deletion

- Clear chats, cloud credentials (this also deletes cached per-sample workout detail files) or app data inside the app;
- Uninstalling removes app-private files and encrypted preferences;
- Files exported to the gallery or shared with other apps must be deleted by you.

### 5. Medical disclaimer

This app is not a medical device. Scores, trends, reminders and AI responses are for personal health management reference only and are not medical diagnosis, treatment advice or medication guidance. Consumer-grade device metrics are approximate; consult a professional if you feel unwell or symptoms persist or worsen. In an emergency, contact local emergency services.
