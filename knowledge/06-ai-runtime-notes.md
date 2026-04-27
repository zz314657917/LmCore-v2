---
title: AI Runtime Notes
type: troubleshooting
repo: LmCore-v2
last_verified: 2026-04-18
---

# FAC / Cloudflare 上游返回 `403 + error code: 1010`

## 症状

- `ai.base-url` 已正确配置，例如 `https://code.codingplay.top/v1`
- `/lmcore status` 显示 AI 已启用，模型和 base-url 正常
- `/lmcore testai 你好` 稳定返回：
  - `AI request failed, http=403, body=error code: 1010`

## 已验证结论

- 这类报错不一定是 `api-key`、模型名或 `/chat/completions` 路径错误。
- 对 FAC 这类套了 Cloudflare / WAF 的 OpenAI-compatible 上游，默认 Java 请求特征可能会被直接拦截。
- `HttpURLConnection` 如果不显式设置 `User-Agent`，通常会带上类似 `Java/1.8.x` 的默认值。
- 在当前仓库里，把 AI 请求显式改成非默认 Java 的 `User-Agent` 后，至少可以避免继续使用最容易被风控命中的默认特征。

## 当前仓库中的修复

- `DefaultAiService` 现在会显式发送：
  - `Authorization: Bearer <api-key>`
  - `Content-Type: application/json; charset=utf-8`
  - `Accept: application/json`
  - `User-Agent: okhttp/4.12.0`
- 新增配置项：

```yml
ai:
  user-agent: "okhttp/4.12.0"
```

## 遇到同类问题时的排查顺序

1. 先看 `/lmcore status`，确认 `base-url`、`model`、`user-agent` 是否符合预期。
2. 再跑 `/lmcore testai 你好`，确认是否仍是 `403 + error code: 1010`。
3. 如果仍是 `1010`：
   - 优先怀疑上游 Cloudflare / WAF 拦截，而不是先改模型或接口路径。
   - 让上游服务方检查风控规则，必要时对白名单放行服务器出口 IP。
4. 只有在上游明确说明不支持 `chat/completions` 时，再考虑改成别的接口协议。

## 手动验证

1. 部署最新 `LmCore.jar`
2. 重启插件或重启服务器
3. 执行 `/lmcore status`
4. 确认 AI 行包含预期 `user-agent`
5. 执行 `/lmcore testai 你好`

## 适用范围

- 当前已在 FAC 风格上游上遇到并验证
- 对其他使用 Cloudflare / WAF 的 OpenAI-compatible API 也有参考价值
