# ateng-solid-ext-member-storage 领域词汇表

本模块承载 `ext-member` 的持久化模型（Flyway 顺位 `260`）、多渠道终端应用托管、C 端个人中心（`/app/member/**`）、三态版本发布与后台治理台（`/admin/ext/member/**`）。

## 核心术语

- **无软删物理身份表（`ext_member_identity`）**：外部渠道身份绑定（OpenID/UnionID）采用无 `deleted` 物理表管理，避免逻辑删残留占位冲突；严禁落盘微信瞬时 `session_key`，仅加密留存 Apple 注销吊销所需 `revoke_token`。
  _Avoid_：软删除外部身份、落盘微信 `session_key`。
- **冲突拒绝不合并（Reject-Conflict Without Merge）**：C 端会员自助绑定手机号或第三方身份（微信 App / Apple）时，若该手机号或外部身份已被同租户其他会员占用，固定拒绝并返回冲突错误码，严禁静默合并会员主记录或转移订单资产。
  _Avoid_：自动账号合并、覆盖原归属会员。
- **确定性手机号密文检索**：`ext_member_user.phone` 与 `sys_user` 对齐使用确定性加密，允许同一租户多条 `phone = NULL` 不撞唯一约束；后台检索仅支持精确手机号匹配。
- **平台聚合共享应用（`platform_shared = 1`）**：仅平台租户 `0` 允许将 `ext_member_client` 设为跨租户共享应用，用于多门店统一小程序或聚合原生 App 入口配合 `X-Tenant-Id` 路由切换与共享凭据兜底；独立品牌应用（`STANDALONE`）严禁串租户访问（`127008`）或越界回落平台共享凭据。
  _Avoid_：白标独立 App 借用平台微信/Apple 凭据。
- **逻辑应用外壳（`MOBILE_APP`）**：原生 App 在 `ext_member_client` 中的零密钥逻辑终端注册记录，专责裁决独立品牌态租户锁定、平台聚合态切店权限与版本发布归属范围，不承载第三方登录密钥。
  _Avoid_：在逻辑外壳中混存第三方私钥或硬编码伪外键引用登录凭据。
- **即时自助注销（Immediate Self-Service Deletion）**：经本人二次身份校验（已绑手机验本人登录态注销短信码，纯三方未绑手机验当前设备近期登录时效）与跨扩展在途单据阻断检查后，单事务内匿名化软删会员主表并物理清空全部外部身份、随后全端强退并尽力吊销 Apple 令牌的不可逆注销流程，不设延迟冷静期。
  _Avoid_：7/15 天冷静期注销、仅逻辑删主表而保留悬空外部身份行。
- **最后可用登录凭证底线（Last-Credential Floor）**：会员自助解绑第三方身份时必须至少保留一项正式可用登录凭证（已绑手机号或其余正式外部渠道，不计测试态 `MOCK`），否则硬拒绝解绑以防止账号自我锁死。
  _Avoid_：允许解绑唯一登录方式导致无法再次找回登录。
- **三态版本更新引导（Three-State Version Check）**：按 `ANDROID`/`IOS` 平台及独立品牌租户（或聚合态固定平台租户 `0`）最新已发布版本的 `version_code` 与 `min_supported_code`，面向客户端裁决 `UP_TO_DATE`（最新）、`OPTIONAL`（弱提示）与 `FORCE`（强制更新）的商店合规外链引导模型。
  _Avoid_：应用内静默热更新、私自下发覆盖安装 APK，或让聚合 App 版本随当前选定门店漂移。
- **只读共享核销存储（`RedisReadOnlyMemberSmsOtpStore`）**：Cloud 态 `cloud-system` 不挂载 `ext-member-auth` 时自动装配该只读 Redis 核销 Bean，支撑 `/app/member/bind-phone` 与 `/app/member/account/delete` 验证由 `cloud-auth` 签发的短信验证码并严格拦截任何写入操作。
