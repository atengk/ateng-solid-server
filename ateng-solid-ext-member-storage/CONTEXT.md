# ateng-solid-ext-member-storage 领域词汇表

本模块承载 `ext-member` 的三表持久化模型（Flyway 顺位 `260`）、微信小程序动态配置托管、C 端个人中心（`/app/member/**`）与后台治理台（`/admin/ext/member/**`）。

## 核心术语

- **无软删物理身份表（`ext_member_identity`）**：外部渠道身份绑定（OpenID/UnionID）采用无 `deleted` 物理表管理，避免逻辑删残留占位冲突；严禁落盘微信瞬时 `session_key`。
- **冲突拒绝不合并（Reject-Conflict Without Merge）**：C 端会员自助绑定或授权微信手机号时，若该手机号已被同租户其他会员占用，固定返回 `127003`，严禁静默合并会员主记录或转移订单资产。
- **确定性手机号密文检索**：`ext_member_user.phone` 与 `sys_user` 对齐使用确定性加密，允许同一租户多条 `phone = NULL` 不撞唯一约束；后台检索仅支持精确手机号匹配。
- **平台聚合共享应用（`platform_shared = 1`）**：仅平台租户 `0` 允许将 `ext_member_client` 设为跨租户共享应用，用于多门店统一小程序入口配合 `X-Tenant-Id` 路由切换；独立小程序严禁串租户访问（`127008`）。
- **只读共享核销存储（`RedisReadOnlyMemberSmsOtpStore`）**：Cloud 态 `cloud-system` 不挂载 `ext-member-auth` 时自动装配该只读 Redis 核销 Bean，支撑 `/app/member/bind-phone` 验证由 `cloud-auth` 签发的短信验证码并严格拦截任何写入操作。
