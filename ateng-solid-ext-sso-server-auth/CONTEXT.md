# Context: ateng-solid-ext-sso-server-auth

企业统一身份源（OAuth 2.0 / OIDC 1.0 Core IdP）无库协议执行切片，装配于单体壳（`bootstrap`）与无库认证壳（`cloud-auth`），严禁引入任何数据库、ORM、Flyway、私钥 PEM 或客户端密钥哈希。

## Core Terms
- **两阶段授权请求（`req1` / `req2`）**：匿名 `GET /oauth2/authorize` 仅暂存未绑定主体的 `req1`（`subjectId=null`）并重定向至 SPA `/sso/consent`；登录后 `inspect` 校验租户准入与 `prompt=login`/`max_age` 通过后，原子消费 `req1` 并签发绑定当前主体的 `req2`，保障页面刷新幂等且阻断跨账号确认。
- **纯匿名协议通道（`anonymous-only-paths`）**：`/.well-known/*` 与 `/oauth2/*` 在网关层显式走纯匿名清洗通道（剥离入站 `satoken-admin` 令牌头），严禁放入 `exclude-paths` 以防向协议端点泄漏管理端会话上下文。
- **无 Cookie `prompt=none` 边界**：因平台采用 `localStorage` `satoken-admin` 而非后端 `HttpOnly` SSO Cookie，顶层 `GET /oauth2/authorize` 始终视作未登录匿名入口；`prompt=none` 恒直接回跳 `error=login_required`，并保持 `X-Frame-Options: SAMEORIGIN`。
