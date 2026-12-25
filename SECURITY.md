# 安全政策 / Security Policy

## 支持的版本 / Supported Versions

| 版本 / Version | 是否提供安全更新 / Supported |
|---|---|
| `1.8.x`（最新主分支） | ✅ 是 / Yes |
| `1.7.x` 及更早版本 | ❌ 建议升级至最新版 / Please upgrade |

---

## 隐私与安全说明 / Privacy & Security Notes

- **本地加密存储**：API Key 与联网搜索凭据优先通过 `EncryptedSharedPreferences` / Android Keystore（AES-256-GCM）本地加密保存，不会上传至作者服务器。
- **网络通信**：识别文本或截图仅发送至用户自行配置的模型服务商或搜索服务商接口。默认仅允许 HTTPS（`localhost` / `127.0.0.1` 除外，用于本地 Ollama）。
- **日志导出**：应用内日志导出功能仅访问隔离的 `cacheDir/logs/` 目录。开启「详细调试日志」并分享日志 ZIP 前，请留意其中可能包含题目文本或调试响应，分享前请自行检查。

---

## 报告安全漏洞 / Reporting a Vulnerability

如果你发现了安全隐患（例如密钥泄漏、权限绕过、任意文件读写或 TLS 校验缺陷），**请勿在公开 Issue 中披露利用细节**。

请通过以下方式私下联系维护者：
1. 使用 GitHub 仓库的 **Security → Report a vulnerability**（Private Vulnerability Reporting），或
2. 若该入口未启用，可先提交不含利用细节的 Issue 请求私密联系方式。

收到报告后我们将在确认问题后尽快修复并发布安全更新，同时在发布说明中致谢（如你愿意）。
