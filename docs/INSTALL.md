# Install and setup (v1, personal sideload)

Release builds are **manual** — there is no release workflow on push or PR (AGENTS.md).

## Quick trial: download debug APKs from CI
Every CI run uploads a `debug-apks` artifact (kept 14 days) containing the phone and
watch debug APKs. GitHub → **Actions** → pick a green **CI** run → **Artifacts** →
`debug-apks`, then unzip and:
```bash
adb install -r phone/build/outputs/apk/debug/phone-debug.apk
adb -s <watch-ip:port> install -r watch/build/outputs/apk/debug/watch-debug.apk
```
Always install phone and watch APKs **from the same run**: each runner signs with its
own throwaway debug key, so mixing runs (or upgrading from a different run) fails with
a signature mismatch — uninstall first. For a stable key, use the release build below.

## 1. Prerequisites
- JDK 17, Android SDK (set `sdk.dir` in `local.properties`, never committed).
- Pixel phone + Pixel Watch paired, with developer options / ADB debugging enabled.

## 2. Signing key (phone and watch **must** share it)
Phone and watch use the same `applicationId` and signing key (Wearable Data Layer).

```bash
keytool -genkeypair -v -keystore ~/quinnie-release.jks -alias quinnie \
  -keyalg RSA -keysize 4096 -validity 10000
```
Create `keystore.properties` in the repo root (gitignored — never commit it or the `.jks`):
```
storeFile=/home/you/quinnie-release.jks
storePassword=...
keyAlias=quinnie
keyPassword=...
```
Back the keystore up outside the repo; losing it means reinstalling from scratch.

## 3. Build and install
```bash
./gradlew :phone:assembleRelease :watch:assembleRelease
adb install -r phone/build/outputs/apk/release/phone-release.apk
adb -s <watch-ip:port> install -r watch/build/outputs/apk/release/watch-release.apk
```
(Without `keystore.properties` the release APKs are unsigned; use `assembleDebug` for trials.)
Pair the watch over Wi-Fi ADB: `adb connect <watch-ip:port>`.

## 4. First run
1. **Phone → Profiles:** add a GitHub profile with a fine-grained, repo-scoped token
   (stored in Android Keystore).
2. **Phone → Projects:** pick repos from the picker and set the active project.
3. Confirm the watch shows the active project and pending-decision count.

## 5. Desktop companion (local agent runner)
```bash
./gradlew :desktop:run
```
- Needs `agy` (Antigravity CLI, signed in interactively) and/or `gemini` on `PATH` — see
  [LOCAL-AGENT-CLI.md](LOCAL-AGENT-CLI.md) and ADR-013.
- Secrets go to the OS credential store; non-secret config is a JSON file shared in format with the phone.
- Claude runs either locally or via hosted CI — see [HOSTED-CI-CLAUDE.md](HOSTED-CI-CLAUDE.md).

## 6. Known gaps (v1 hardening, Dec 21 2026)
- `assembleDebug`, `lint` and all unit tests pass. There is **no automated end-to-end test** across
  watch ↔ phone ↔ desktop ↔ GitHub; that loop is covered per component only, so verify manually on
  real devices.
- Release `minify` is off.
