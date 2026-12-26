# Third-party notices / 第三方组件与声明

AI Health for OPPO is an unofficial open-source project. It is not affiliated with, endorsed by, or sponsored by OPPO, Xiaomi / Mi Home, Google, DeepSeek, or any cited author or journal. All trademarks belong to their respective owners.

## Open-source dependencies

- AndroidX / Jetpack Compose / Material 3 — Apache License 2.0
- OkHttp — Apache License 2.0 (Square, Inc.)
- ZXing core — Apache License 2.0
- androidx.security:security-crypto — Apache License 2.0
- Android Health Connect client library — Apache License 2.0 / Android SDK terms

## Icons and graphics

- Launcher foreground, splash logo and `res/drawable/ic_heart_pulse.xml` are derived from **Material Symbols Rounded** (Google), licensed under the Apache License 2.0.
- Sport category icons (`res/drawable/ic_sport_*.xml`) are original schematic vector drawings authored for this project; they are not copied from any third-party application.

## Evidence library

`app/src/main/assets/evidence_library.json` contains short summaries, titles and citations of publicly available scientific literature for educational reference. Claims and limitations are simplified summaries, not official statements of the authors or journals. Verify against the original publications before relying on them. The project does not redistribute full texts.

## Optional third-party services

- OPPO Health cloud sync and Mi Home cloud sync are optional, user-initiated integrations with unofficial interfaces. No third-party application identifiers, keys or protocol secrets are shipped in this repository; OPPO cloud sync is disabled unless you configure your own values in `local.properties` / environment variables.
- Health Connect is provided by Google / Android; available record types depend on the device and the apps writing data.

## Playbooks

`app/src/main/assets/playbooks.json` contains original analysis checklists inspired by general sports-science / sleep-health concepts; they are optional prompts, not medical protocols.
