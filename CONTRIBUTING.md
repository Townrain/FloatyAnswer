# 贡献指南 / Contributing to FloatyAnswer

感谢你对 **FloatyAnswer** 的关注与贡献！欢迎提交 Bug 反馈、文档改进与 Pull Request。

Thank you for your interest in contributing to **FloatyAnswer**! Bug reports, documentation improvements, and pull requests are all welcome.

---

## 仓库结构 / Repository Structure

本仓库包含两个独立的 Android Gradle 工程：

| 目录 | 应用 | 技术栈 | 最低 SDK |
|---|---|---|---|
| `app/`（根目录工程） | **FloatyAnswer**（主应用，`com.hwb.aianswerer`） | Kotlin + Jetpack Compose + ML Kit OCR + 多厂商 OpenAI 兼容 API + 联网搜索 | Android 10 (API 29) |
| `gemini-floaty/` | **Floaty Gemini Offline**（独立伴生应用，`com.floaty.gemini.offline`） | Kotlin + Android Views + Gemini API + 离线 ML Kit / Gemma 3 1B | Android 8.0 (API 26) |

> 除非刻意联动，建议单次 PR 聚焦于其中一个模块，便于审查与 CI 精准触发。

---

## 本地开发与验证 / Local Development & Verification

### 环境要求 / Prerequisites
- JDK 17（CI 使用 Temurin 17）
- Android SDK（`app/` 使用 API 34，`gemini-floaty/` 使用 API 35）
- 复制 [local.properties.template](local.properties.template) 为 `local.properties` 并填写 `sdk.dir`（**切勿提交包含密钥或签名密码的 `local.properties`**）

### 主应用 `app/`
```bash
# 运行 Android Lint（要求 0 Error）
./gradlew :app:lintDebug

# 运行单元测试
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
```

### 伴生应用 `gemini-floaty/`
```bash
cd gemini-floaty
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

---

## 代码与安全规范 / Code & Security Guidelines

1. **安全底线**：
   - 严禁禁用 TLS 证书校验（禁止空实现 `X509TrustManager` 或 `HostnameVerifier`）。
   - 严禁在 Release 构建的日志/Logcat 中输出 API Key、Token 或认证密码；OkHttp 日志拦截器须限定在 `BuildConfig.DEBUG` 且对 `Authorization`、`x-api-key`、`api-key` 脱敏。
   - 严禁将密钥、keystore 或临时测试截图提交至版本库。
2. **权限与 IPC**：
   - 内部广播与组件默认不对外暴露（`exported="false"` / `RECEIVER_NOT_EXPORTED`），涉及文件路径参数必须校验路径边界。
3. **测试与提交**：
   - 修复 Bug 时请尽量补充对应的单元测试；提交前请确保 `lintDebug` 与 `testDebugUnitTest` 通过。
   - Commit 信息推荐使用 [Conventional Commits](https://www.conventionalcommits.org/)（如 `feat:`、`fix:`、`docs:`、`ci:`、`chore:`）。
4. **开源协议**：
   - 本项目基于 **GNU AGPLv3** 协议发布，提交 PR 即视为您同意您的贡献以相同协议发布。
