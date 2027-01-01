<h1 align="center">FloatyAnswer</h1>

<p align="center">
  Android 悬浮窗识题与学习辅助工具 · 支持 Shizuku 静默读屏/截屏、Root 静默截屏、VLM 直答、联网搜索与卡内追问
</p>

<p align="center">
  <a href="https://github.com/Townrain/FloatyAnswer/releases"><img alt="GitHub Release" src="https://img.shields.io/github/v/release/Townrain/FloatyAnswer"></a>
  <a href="https://github.com/Townrain/FloatyAnswer/stargazers"><img alt="GitHub Stars" src="https://img.shields.io/github/stars/Townrain/FloatyAnswer"></a>
  <a href="https://github.com/Townrain/FloatyAnswer/actions"><img alt="Build Status" src="https://img.shields.io/github/actions/workflow/status/Townrain/FloatyAnswer/android_build.yml"></a>
  <a href="/LICENSE"><img alt="License" src="https://img.shields.io/badge/License-AGPLv3-blue"></a>
</p>

<p align="center">
  中文 | <a href="README_EN.md">English</a>
</p>

> 基于 [wb-hwang/AIAnswerer-Android](https://github.com/wb-hwang/AIAnswerer-Android)（MIT，上游于 2025 年 10 月停更）Fork 并持续维护重构。

## 这是什么

FloatyAnswer 是一个本地可控的 Android 悬浮窗答题与复习工具（Android 10+）。通过屏幕边缘常驻的悬浮球采集题目，支持本地 OCR、多模态视觉模型（VLM）、无障碍读屏、**Shizuku 读屏优先 + 自动静默截屏降级**，以及可选的 **Root 静默截屏**，再调用自定义大模型生成答案与解析。

所有 API Key 使用 Android `EncryptedSharedPreferences` 加密保存在本地，不经过任何中转服务器。

<p align="center">
  <img alt="FloatyAnswer 界面一览：模型管理、首页三通道配置与悬浮快捷面板" src="docs/showcase-hero.webp" width="100%" />
  <br />
  <sub>左：模型厂商库与路由配置 · 中：默认 / Shizuku / Root 三采集通道 · 右：边缘悬浮球与 6 项长按快捷面板</sub>
</p>

## 主要功能

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/features-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="docs/features-light.svg" />
  <img alt="FloatyAnswer 功能一览" src="docs/features-light.svg" width="100%" />
</picture>

<details>
<summary>展开查看采集模式对比与悬浮球操作说明</summary>

### 采集模式对比

| 模式 | 工作方式 | 适用场景 |
| :--- | :--- | :--- |
| **截屏模式**（默认） | 轻触悬浮球截屏，支持全屏、逐题框选、单次固定区域裁剪；图文/公式页可走同模型 VLM 单次直答 | 常规题库与图文混排页面 |
| **录制模式** | 连续翻页点按抓题，后台边拍边自动去重并以 1–50 路并发作答，用翻页时间抵消等待 | 多题连刷、整套试卷批量做题 |
| **多图模式** | 连续拍摄同一道题的多页画面，自动去重合并完整上下文后一次提交给 AI | 长文本、带阅读材料或跨多页的一道题 |
| **读屏 / Shizuku 模式** | 无障碍直接读屏，或开启 Shizuku（免录屏弹窗）：优先短连接 `UiAutomation` 读屏（单次裁剪同步限定读屏区域），失败或检测到题图时自动静默截屏降级至 VLM / OCR | 免反复授权弹窗、文字题追求最快响应 |
| **Root 模式** | Android 12+ 通过 Root 管理器授权，使用系统显示捕获接口静默取帧，无需 MediaProjection 弹窗；图片复用现有 OCR / VLM、裁剪、录制与多图流程 | 设备已有 Root、需要静默截图 |

### 五窗口悬浮交互

| 操作 | 效果 |
| :--- | :--- |
| **轻触悬浮球（Window A）** | 立即抓题并出答（录制 / 多图模式下为追加一屏） |
| **长按悬浮球（0.3s–3s 可调）** | 展开 / 收起快捷面板（Window B），切换 VLM、联网搜索、深度思考、多图、录制；Shizuku 模式下额外提供「直截」（跳过读屏直截画面） |
| **拖动悬浮球** | 自由移动并贴边；拖至屏幕底部关闭热区（Window E）松手即退出服务 |
| **点按答案卡（Window C / D）** | 收起态（C 窗）仅显示精简答案摘要（可在设置中关闭自动展开、开启自动复制）；展开详情卡（D 窗）查看完整解析并支持卡内多轮追问 |

</details>

## 快速上手

1. **配置模型**：打开底部「模型 → 模型厂商」，开启任一厂商（如 DeepSeek 或自定义 OpenAI 兼容），填入 API Key，点「+ 添加模型」勾选并保存，再回主页选定语言模型（需要识图则同时选 VLM 模型）。
2. **选择运行模式**：
   - 常规使用保持主页底部的 **默认模式** 即可；
   - 如果手机已运行 [Shizuku](https://shizuku.rikka.app/)，切换到 **Shizuku 模式** → 点击一键授权 → 按需选择降级方案（**降级 VLM** 或 **降级 OCR**）。
   - Android 12+ 且设备已有 Root 时，可切换到 **Root**。开始答题时在 Root 管理器中授权，随后无需 MediaProjection 录屏授权，直接点击悬浮球即可静默采集。
3. **开始使用**：点击底部「进入答题模式」，授予悬浮窗权限（默认截图模式还需授一次系统录屏权限），回到题目页面点击悬浮球即可。

设置中的悬浮窗隐身模式使用 Android 截屏保护。Android 12+ 还会尝试让系统从截图和录屏中省略悬浮层。设备不支持该效果时，受保护区域可能显示为黑块。

Root 模式遵守平台对 `FLAG_SECURE` 内容的保护。不同 Android 版本和厂商对悬浮层的处理不同，截图中仍可能出现悬浮窗及其他未受保护的内容。启用云端 VLM 后，识别范围内的画面可能发给所选服务。请避开密码、支付等敏感界面。

切换采集通道或识别区域时，会取消尚未交付的截图并清除旧选区。退出 Root 通道会关闭本次截屏会话。再次使用 Root 时，请先停止当前答题模式，选择 Root 后重新启动。系统授权由设备上的 Root 管理器控制。

<p align="center">
  <img alt="FloatyAnswer 悬浮窗快捷面板与防截屏隐身设置" src="docs/showcase-overlay.webp" width="100%" />
  <br />
  <sub>左：悬浮球（Window A）与长按快捷面板（Window B：Shizuku 直截 / 录制 / 多图 / 思考 / 联网 / 视觉 VLM） · 右：防截屏隐身保护、自动复制与输出设置</sub>
</p>

## 技术栈与本地构建

- Kotlin 2.1.20 · Jetpack Compose + Material3 · Gradle 8.9 · AGP 8.7.3（`minSdk 29` / `targetSdk 35`）
- OkHttp 4.12 · Gson · MMKV + EncryptedSharedPreferences · ML Kit Chinese OCR · Shizuku SDK 13.1.5 · HiddenApiBypass 4.3

```bash
# 运行全部单元测试
./gradlew testDebugUnitTest

# 调试包（保留 arm64-v8a 与 x86_64）
./gradlew assembleDebug

# 发布包（仅 arm64-v8a，R8 混淆压缩；签名配置见 local.properties.template）
./gradlew assembleRelease
```

## 架构设计

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/architecture-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="docs/architecture-light.svg" />
  <img alt="FloatyAnswer Architecture" src="docs/architecture-light.svg" width="100%" />
</picture>

<details>
<summary>查看可点击源码架构图与模块文件索引</summary>

```mermaid
flowchart TB
    subgraph L1["交互与悬浮层 (overlay/ · ui/)"]
        direction LR
        FW["A/B/C/D/E 五独立悬浮窗<br/>FloatingWindowService · Manager · ViewModel<br/>ComposeOverlayHost · PillGestureStateMachine"]
        UI["主界面与裁剪辅助页<br/>MainActivity · SettingsPage · ImageCropActivity"]
    end

    subgraph L2["采集与调度层 (capture/ · Pipeline)"]
        direction LR
        SHIZUKU["Shizuku 与 Root 静默采集后端<br/>ScreenCaptureBackend · ShizukuCaptureUserService · RootCaptureMain<br/>SharedMemory · UiAutomation · 系统显示捕获接口"]
        CAP["管线编排与多题协调<br/>CaptureHandler · CapturePipeline<br/>RecordingCoordinator · ImageCollector"]
        FETCH["并行答题调度器<br/>AnswerFetcher (1-50并发)"]
    end

    subgraph L3["AI 与工具层 (api/)"]
        direction LR
        VLM["OCR 与视觉模型 (VLM)<br/>ML Kit · OpenAIVisionProvider · askVlmDirect"]
        LLM["OpenAI 兼容推理客户端<br/>OpenAIClient (SSE · 追问 · 5级JSON容错)"]
        SEARCH["联网搜索工具执行器<br/>WebSearchToolExecutor (10家 / ExaMCP)"]
    end

    subgraph L4["配置与底座层 (config/ · providers/)"]
        direction LR
        CFG["配置门面与加密存储<br/>AppConfig (6子文件 · MMKV + EncryptedSP)"]
        PROV["厂商目录与路由解析<br/>ProviderStorage · Resolver (69厂商 · 1,430模型 · 单模型覆写)"]
        HUB["提示词中枢与主题引擎<br/>Constants (Prompt v2) · ThemeManager"]
    end

    FW --> SHIZUKU & CAP
    UI --> CAP & CFG
    SHIZUKU --> CAP
    CAP --> VLM & FETCH
    FETCH --> LLM
    VLM --> LLM
    LLM <-->|"tools ≤2轮"| SEARCH
    VLM & SEARCH --> CFG
    LLM --> PROV & HUB

    click FW href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/FloatingWindowService.kt" _blank
    click UI href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/MainActivity.kt" _blank
    click SHIZUKU href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/capture" _blank
    click CAP href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt" _blank
    click FETCH href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt" _blank
    click VLM href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/api/vision" _blank
    click LLM href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt" _blank
    click SEARCH href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/api/search" _blank
    click CFG href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt" _blank
    click PROV href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/providers" _blank
    click HUB href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/Constants.kt" _blank
```

| 架构层 | 核心模块 | 关联源码文件 |
| :--- | :--- | :--- |
| **交互与悬浮层** | A/B/C/D/E 五独立悬浮窗 | [`FloatingWindowService.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowService.kt) · [`FloatingWindowManager.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowManager.kt) · [`FloatingWindowViewModel.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowViewModel.kt) · [`overlay/`](app/src/main/java/com/hwb/aianswerer/overlay) · [`ui/components/FloatingAnswerCard.kt`](app/src/main/java/com/hwb/aianswerer/ui/components/FloatingAnswerCard.kt) |
| **交互与悬浮层** | 主界面与裁剪辅助页 | [`MainActivity.kt`](app/src/main/java/com/hwb/aianswerer/MainActivity.kt) · [`BaseActivity.kt`](app/src/main/java/com/hwb/aianswerer/BaseActivity.kt) · [`SettingsPage.kt`](app/src/main/java/com/hwb/aianswerer/ui/pages/SettingsPage.kt) · [`ImageCropActivity.kt`](app/src/main/java/com/hwb/aianswerer/ImageCropActivity.kt) |
| **采集与调度层** | Shizuku、Root 后端、管线与并发 | [`capture/`](app/src/main/java/com/hwb/aianswerer/capture) · [`IShizukuCaptureService.aidl`](app/src/main/aidl/com/hwb/aianswerer/capture/shizuku/IShizukuCaptureService.aidl) · [`CaptureHandler.kt`](app/src/main/java/com/hwb/aianswerer/CaptureHandler.kt) · [`CapturePipeline.kt`](app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt) · [`RecordingCoordinator.kt`](app/src/main/java/com/hwb/aianswerer/RecordingCoordinator.kt) · [`ImageCollector.kt`](app/src/main/java/com/hwb/aianswerer/ImageCollector.kt) · [`AnswerFetcher.kt`](app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt) |
| **AI 与工具层** | 推理、VLM 直答与联网搜索 | [`api/OpenAIClient.kt`](app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt) · [`api/vision/`](app/src/main/java/com/hwb/aianswerer/api/vision) · [`api/search/`](app/src/main/java/com/hwb/aianswerer/api/search) · [`models/`](app/src/main/java/com/hwb/aianswerer/models) |
| **配置与底座层** | 配置、厂商、提示词与主题 | [`config/AppConfig.kt`](app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt) · [`providers/`](app/src/main/java/com/hwb/aianswerer/providers) · [`Constants.kt`](app/src/main/java/com/hwb/aianswerer/Constants.kt) · [`ui/theme/`](app/src/main/java/com/hwb/aianswerer/ui/theme) · [`utils/`](app/src/main/java/com/hwb/aianswerer/utils) |

</details>

## 更多文档与协议

- 更新记录：[变更日志.md](变更日志.md) · [CHANGELOG.md](CHANGELOG.md)
- 贡献与安全：[CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md)
- 第三方声明与致谢：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)（Root 静默截屏实现参考了 [AnsIt](https://github.com/AntiOblivionis/AnsIt) 的系统显示捕获方案，遵循 MIT 协议）
- 开源协议：[GNU Affero General Public License v3.0](LICENSE)
