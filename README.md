<h1 align="center">FloatyAnswer</h1>

<p align="center">
  Android 悬浮窗识题与学习辅助工具 · 支持 Shizuku 静默读屏/截屏、VLM 直答、联网搜索与卡内追问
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

FloatyAnswer 是一个本地可控的 Android 悬浮窗答题与复习工具（Android 10+）。通过屏幕边缘常驻的悬浮球采集题目，支持本地 OCR、多模态视觉模型（VLM）、无障碍读屏以及 **Shizuku 读屏优先 + 自动静默截屏降级**，再调用自定义大模型生成答案与解析。

所有 API Key 使用 Android `EncryptedSharedPreferences` 加密保存在本地，不经过任何中转服务器。

## 主要功能

- **双运行模式（默认 / Shizuku）**
  - **默认模式**：提供「截图模式（OCR / VLM）」和「屏幕读取（无障碍服务）」两种常规采集方式，装完即用。
  - **Shizuku 模式**：免系统录屏授权弹窗、状态栏无录屏图标、免开系统无障碍。点击悬浮球优先通过短连接 `UiAutomation` 直接读屏；遇到读屏失败、无有效题干或检测到主体区题图/公式时，自动通过 `SharedMemory` 静默截屏降级到 **VLM**（开启时）或 **本地 OCR**（关闭时）。
- **同模型 VLM 单次直答**：视觉模型与语言模型选定为同一模型（如 `deepseek-flash`、`gpt-4o` 等）时，直接单次发送截图完成识图、可选联网搜索与作答，省去“先提字再转发”的二次请求，同时保留图表与公式细节。
- **五窗口悬浮层与卡内追问**：
  - 独立拆分 A（悬浮球）、B（快捷条）、C（收起摘要/状态卡）、D（完整答案与追问卡）、E（底部拖曳关闭热区）；
  - 答案卡片支持**悬浮窗内多轮追问**（仅在输入时动态获取软键盘焦点，收起/发送后立即归还焦点）；
  - 可在设置中关闭「自动展开答案卡」，保持默认收起在紧凑摘要里；
  - 适配刘海/挖孔与横竖屏、折叠屏安全区比例恢复。
- **Android 12+ 防截屏隐藏悬浮窗**：开启「隐身模式」时，Android 12+ 优先对悬浮窗图层应用 `SurfaceControl.Transaction.setSkipScreenshot`，在系统截屏与录屏中跳过悬浮窗图层（不再留下 `FLAG_SECURE` 黑块）；Android 10–11 保留原有降级保护。
- **批量录制与多图收集**：
  - **录制模式**：连续点击采集多道题，支持最高 50 并发并行作答并汇总翻页查看；
  - **多图模式**：把跨页长题多次采集后自动去重合并，一次提问。
- **联网搜索（Tool Calling）**：内置 Tavily、Bocha、Zhipu、ExaMCP 等 10 家搜索服务商，由模型按需自主触发搜索并多轮回填上下文。
- **72+ 模型厂商与精细自定义**：内置可云端同步的 `provider_data.json` 目录，支持手动添加多个自定义 OpenAI 兼容服务商，以及单模型粒度的 Model ID、别名、上下文/最大输出、模态、工具调用、推理强度与温度覆写。
- **外观与语言**：8 套内置主题（支持 JSON 导入自定义）、中英双语界面、11 种 AI 输出语言。

## 快速上手

1. **配置模型**：打开右上角「设置 → 模型厂商」，开启任一厂商（如 DeepSeek 或自定义 OpenAI 兼容），填入 API Key，点「+ 添加模型」勾选并保存，再回主页选定语言模型（需要识图则同时选 VLM 模型）。
2. **选择运行模式**：
   - 常规使用保持主页底部的 **默认模式** 即可；
   - 如果手机已运行 [Shizuku](https://shizuku.rikka.app/)，切换到 **Shizuku 模式** → 点击一键授权 → 按需选择降级方案（**降级 VLM** 或 **降级 OCR**）。
3. **开始使用**：点击底部「进入答题模式」，授予悬浮窗权限（默认截图模式还需授一次系统录屏权限），回到题目页面点击悬浮球即可。

## 悬浮球手势与快捷操作

| 操作 | 效果 |
|---|---|
| 单击悬浮球 | 采集并答题（录制 / 多图模式下为采集当前页） |
| 长按悬浮球 | 展开或收起快捷面板（长按时长可在设置中调 300ms–3000ms） |
| 拖拽悬浮球 | 自由移动，松手自动贴边；拖至屏幕底部关闭热区松手即退出服务 |
| 快捷面板 | 开关 VLM、联网搜索、深度思考、多图、录制；Shizuku 模式下额外提供「直截」（跳过读屏直截画面） |
| 裁剪模式 | 设置中可选全屏 / 逐题裁剪 / 单次固定区域；Shizuku 模式下单次裁剪会同时限定读屏坐标范围 |

## 能力边界与说明

把几条实际使用中容易误解的边界直接写清楚：

- **关于 Shizuku 模式**：通过无线调试启动的 Shizuku 在手机重启后需要重新激活；Shizuku 属于 shell 权限（UID 2000），**不能突破目标应用的 `FLAG_SECURE` 保护**（遇到受保护页截屏黑屏时，若读屏已提取到页面文字，应用会自动尝试改用读屏文本作答）。
- **关于防截屏隐藏悬浮窗**：Android 12+ 的 `setSkipScreenshot` 属于系统隐藏接口（Best-Effort），已在 Android 16 模拟器与 HyperOS（Android 15）真机通过验证，但无法对所有魔改 ROM 作出 100% 生效承诺；且它只控制截屏/录屏合成，不代表对系统设置页等调用 `setHideOverlayWindows(true)` 的页面免疫。
- **关于本地 OCR 语种**：安装包仅内置 ML Kit 中文识别模型（覆盖中/英/拉丁字符）；俄语、阿拉伯语及复杂日韩/公式题建议开启 VLM。
- **隐私与合规**：题目文本及（开启 VLM 时的）截图会直接发送至你配置的模型或搜索服务商接口，应用本身不收集遥测数据。本工具仅用于日常练习、查缺补漏与学习研究，请遵守考场纪律及相关规定。

## 技术栈与本地构建

- Kotlin 2.0.21 · Jetpack Compose + Material3 · Gradle 8.9 · AGP 8.7.3（`minSdk 29` / `targetSdk 35`）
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
        UI["主界面与裁剪辅助页<br/>MainActivity · SettingsActivity · ImageCropActivity"]
    end

    subgraph L2["采集与调度层 (capture/ · Pipeline)"]
        direction LR
        SHIZUKU["Shizuku 与双轨采集后端<br/>ScreenCaptureBackend · ShizukuCaptureUserService<br/>SharedMemory · UiAutomation · Advisor"]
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
        PROV["厂商目录与路由解析<br/>ProviderStorage · Resolver (72+厂商 · 单模型覆写)"]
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
| **交互与悬浮层** | 主界面与裁剪辅助页 | [`MainActivity.kt`](app/src/main/java/com/hwb/aianswerer/MainActivity.kt) · [`BaseActivity.kt`](app/src/main/java/com/hwb/aianswerer/BaseActivity.kt) · [`SettingsActivity.kt`](app/src/main/java/com/hwb/aianswerer/SettingsActivity.kt) · [`ImageCropActivity.kt`](app/src/main/java/com/hwb/aianswerer/ImageCropActivity.kt) |
| **采集与调度层** | Shizuku 后端、管线与并发 | [`capture/`](app/src/main/java/com/hwb/aianswerer/capture) · [`IShizukuCaptureService.aidl`](app/src/main/aidl/com/hwb/aianswerer/capture/shizuku/IShizukuCaptureService.aidl) · [`CaptureHandler.kt`](app/src/main/java/com/hwb/aianswerer/CaptureHandler.kt) · [`CapturePipeline.kt`](app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt) · [`RecordingCoordinator.kt`](app/src/main/java/com/hwb/aianswerer/RecordingCoordinator.kt) · [`ImageCollector.kt`](app/src/main/java/com/hwb/aianswerer/ImageCollector.kt) · [`AnswerFetcher.kt`](app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt) |
| **AI 与工具层** | 推理、VLM 直答与联网搜索 | [`api/OpenAIClient.kt`](app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt) · [`api/vision/`](app/src/main/java/com/hwb/aianswerer/api/vision) · [`api/search/`](app/src/main/java/com/hwb/aianswerer/api/search) · [`models/`](app/src/main/java/com/hwb/aianswerer/models) |
| **配置与底座层** | 配置、厂商、提示词与主题 | [`config/AppConfig.kt`](app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt) · [`providers/`](app/src/main/java/com/hwb/aianswerer/providers) · [`Constants.kt`](app/src/main/java/com/hwb/aianswerer/Constants.kt) · [`ui/theme/`](app/src/main/java/com/hwb/aianswerer/ui/theme) · [`utils/`](app/src/main/java/com/hwb/aianswerer/utils) |

</details>

## 更多文档与协议

- 更新记录：[变更日志.md](变更日志.md) · [CHANGELOG.md](CHANGELOG.md)
- 贡献与安全：[CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md)
- 开源协议：[GNU Affero General Public License v3.0](LICENSE)
