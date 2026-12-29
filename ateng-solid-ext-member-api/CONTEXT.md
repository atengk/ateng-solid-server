# ateng-solid-ext-member-api 领域词汇表

本模块定义 C 端会员底座（`ext-member`）的零密钥纯 Java 跨切片契约、错误码（`127001 ~ 127999` 号段）、强类型配置、短信存储抽象与前置环境联动处理器。

## 核心术语

- **零密钥跨服契约（Zero-Secret Cross-Slice Contract）**：`RemoteMemberAuthService` 与 `RemoteMemberService` 及其全部 `Serializable` 命令/DTO 严禁携带微信 `appSecret`、Apple `.p8` 私钥、瞬时 `session_key` 或 `revoke_token`；第三方协议交换、验签与令牌吊销完全限定在 `ext-member-storage` 进程内执行，确保认证切片被部署于边缘壳时零密钥暴露。
- **双锁模拟登录（Dual-Lock Mock Login）**：同时声明 `mock-login-enabled` 与 `allow-mock-in-prod` 两项默认 `false` 的开关；生产环境启用任意一项即触发启动期 Fail-Fast 阻断，防止演示登录入口误入生产。
- **公开门店列表防枚举（Public Tenant List Gate）**：`allow-public-tenant-list` 默认关闭（`false`），避免匿名调用 `GET /app/auth/tenants` 枚举 SaaS 客户租户清单，未启用时固定返回 `127022`。
- **三方对称发信与双扩展社交推导（Symmetric Messaging & Social OR Derivation）**：`ExtMemberEnvironmentPostProcessor` 以纯字符串键参与 `atengSolidSharedMessagingDefaults`（与 `ext-auth-otp`、`ext-message` 执行 `ateng.boot.sms.enabled` 三方布尔 OR 推导）及 `atengSolidSharedSocialDefaults`（与 `ext-auth-social` 执行 `ateng.boot.social.enabled` 双扩展布尔 OR 推导并默认关闭内置控制器与自动签发），同时独立写入 `atengSolidExtMemberWechatDefaults` 压制底座 `ateng.boot.wechat.mp.enabled`（`matchIfMissing = true`）。
