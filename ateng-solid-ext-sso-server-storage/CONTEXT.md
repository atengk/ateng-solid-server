# ateng-solid-ext-sso-server-storage 领域词汇表

本模块负责企业统一身份源的三表持久化、进程内 `RS256` 签名与 PBKDF2 慢哈希核验、管理台三域治理及个人自助撤权闭环。

## 核心术语

- **主副双密钥宽限轮换（Dual-Secret Grace Rotation）**：机密客户端（`CONFIDENTIAL`）生成 `ssosec_` 一次性明文密钥并以 `PasswordUtil.hash`（PBKDF2）慢哈希落库；轮换时允许配置 `0/1/6/24/72` 小时（默认 `24` 小时）宽限期，旧主哈希平滑迁入 `secondary_secret_hash` 并在到期前维持恒定时间校验兼容，同时支持管理员一键立即作废副密钥。
- **平台托管 JWK 生命周期（Platform-Managed JWK Lifecycle）**：`ext_sso_jwk_key` 为无 `tenant_id` 且无软删除的平台全局表（通过 `TenantIgnoreTableProvider` 注册豁免），私钥使用 `StrictEncryptTypeHandler` 加密且永不出进程；状态依次为 `ACTIVE`（全库至多 1 把，Redisson 分布式锁幂等自生 RSA-2048 与 RFC 7638 `kid`）➔ `RETIRED_VERIFY_ONLY`（默认 7 天宽限验签，仅平台超管可提前退役）➔ `EXPIRED`（移出 JWKS）。
- **启用客户端来源投影（Redis Set Allowed-Origins Projection）**：汇总全库启用且未删除客户端（`deleted=0 AND status=0`）规范化 `allowed_origins` 的并集，原子投影至 Redis Set `solid:ext:sso-server:cors:origins` 并广播 `CORS_REFRESH`，供网关 `[C21]` 与单体路径级 `CorsFilter` 消费且不污染 `/admin/**`。
