# ADR-0028: C 端会员底座 (`ext-member`) 三切片零密钥边界、无感租户路由与跨网关长会话架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-24`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-security`、`ateng-solid-system`、`ateng-solid-ext-member-{api,auth,storage}`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,auth,system}`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [根仓 ADR-0013（移动端小程序与 C 端双层扩展架构）](../../../docs/adr/0013-mobile-mini-program-and-c-end-extension-architecture.md) · [第三阶段总蓝图](../../../docs/specs/phase3-mobile-mini-program-blueprint.md) · [`Spec 11A` 详细实施规格](../../../docs/specs/phase3-spec11a-security-seam-and-member.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-boot#1285` (`B90`)](https://github.com/atengk/ateng-boot/issues/1285) · [`atengk/ateng-boot#1286` (`B91`)](https://github.com/atengk/ateng-boot/issues/1286) · [`atengk/ateng-cloud#227` (`C26`)](https://github.com/atengk/ateng-cloud/issues/227)

---

## 1. 背景与难以逆转的约束

在第三阶段启动 C 端移动消费端配套底座 **`ext-member`** 详规（`Spec 11A`）时，面临四项一旦定型便难以低成本逆转的架构张力：

1. **“一租户一小程序隔离”与“平台聚合多门店入口”的凭证矛盾**：独立部署或 SaaS 商家小程序要求 `app_secret` 严格私有且禁止跨租户窜用，而平台运营的聚合小程序又需要在选定商家租户后借用平台应用凭证完成微信换码，同时将产生的会员数据落入目标商家租户。若无清晰的共享开关与唯一性边界，将引发 `X-Mp-App-Id` 路由歧义或跨租户密钥泄露。
2. **多渠道身份演进与手机号冲突裁决**：纯 `wx.login` 不强制用户首登提交手机号，同一消费者可能先经小程序静默建档，后续又在 H5 使用短信验证码登录产生两套档案；此外还需确保未来 `ateng-solid-app`（`WECHAT_APP` / `APPLE`）能复用同一套身份模型，且支持微信手机号换码与后台精确检索而不引入冗余哈希盐列。
3. **跨网关 C 端长会话与管理端严控会话并存陷阱**：核查 `sa-token-core:1.46.0` 证实，`StpLogic#getTokenUseActiveTimeout` 默认仅在 `sa-token.dynamic-active-timeout = true` 时才读取单 Token 覆盖值，否则静默回落至全局 `active-timeout: 30m`。若遗漏该配置，即便 `ext-member-auth` 签发时设置了 `-1`，小程序用户在静默 30 分钟后仍会被网关与下游误踢下线。
4. **C 端多租户匿名入口、套餐防枚举与下游弱耦合边界**：`/app/**` 需要匿名游客无感携带 `X-Tenant-Id` 而绝不放宽 `/admin/**` Fail-Closed 防线；匿名暴露租户清单有 SaaS 客户名单泄露风险；停用租户时反向全表强退百万级会员会触发长事务风险；同时下游精简商城（`ext-mall`）需无侵入获取会员摘要与 `openId`，且短信基础设施被三个互不依赖的扩展共同消费。

---

## 2. 核心架构决策

### 2.1 三切片零密钥边界、`platform_shared` 显式授权与微信底座配置防误装

- **决策**：
  1. **三切片物理分层**：拆分为 `ateng-solid-ext-member-api`（纯 Java 契约与配置）、`ateng-solid-ext-member-auth`（无 DB、无 ORM、无 `ateng-boot-wechat-mp`、无私钥，装配至 `bootstrap` + `cloud-auth`）与 `ateng-solid-ext-member-storage`（持库、托管私钥、装配至 `bootstrap` + `cloud-system` 并唯一注册 `SolidExtensionDescriptor`）。`app_secret` 与微信 `session_key` 永不离开 `cloud-system` 进程边界（`session_key` 永久禁止入库、入缓存、入响应体或入日志）。
  2. **全局 `(channel_type, app_id)` 唯一与平台受控共享**：`ext_member_client` 的 `channel_type` 与 `app_id` 创建后锁定不可变，并施加全局未删唯一索引 `uk_ext_mem_cli_ch_app_del(channel_type, app_id, deleted)` 消除路由歧义；默认严禁跨租户共享（`platform_shared = 0`），仅允许平台租户 `tenant_id = 0` 显式开启 `platform_shared = 1`。运行期独立小程序态强锁定归属租户（携带不一致 `X-Tenant-Id` 抛 `127008`）；平台聚合态采纳有效 `X-Tenant-Id` 并以平台凭证代为换码，但会员与身份绑定严格落入目标商家租户。逻辑应用键统一为 `extmember_t{tenantId}_{appId}`（因 `ateng-boot-wechat-mp` 禁止 `appKey` 含冒号 `:` 而采用下划线分隔）。
  3. **显式关闭自动装配默认启用风险**：因 `ateng-boot-wechat-mp` 的 `@ConfigurationProperties` 前缀为点分 `ateng.boot.wechat.mp` 且 `AtengWechatMpAutoConfiguration` 声明 `matchIfMissing = true`，由 `ExtMemberEnvironmentPostProcessor` 强制写入最低优先级默认值 `ateng.boot.wechat.mp.enabled = <ext.member.enabled>`（默认 `false`）、`fallback-to-default = false` 及环境隔离的 `token.key-prefix`。

### 2.2 会员物理隔离、无软删身份表、冲突拒绝不合并与确定性手机号加密

- **决策**：
  1. **会员主表与后台员工永久隔离**：`ext_member_user` 独立建表并携带 `tenant_id BIGINT NOT NULL DEFAULT 0`，与 `sys_user` 无同表混存与会话互通；C 端认证流量不写入 `sys_login_log`；后台禁止手工新建或删除会员。
  2. **无软删物理身份绑定表**：`ext_member_identity` 继承 `BaseEntity`（无 `deleted` 列），直接建立物理唯一索引 `uk_ext_mem_id_open(tenant_id, channel_type, app_id, open_id)` 与 `idx_ext_mem_id_union(tenant_id, union_id)`；被任意身份引用的 `ext_member_client` 禁止删除（抛 `127010`），仅允许停用。
  3. **自动归并但冲突拒绝不合并**：纯 `wx.login` 允许创建 `phone = NULL` 的会员档案；新渠道登录若命中同租户既有 `union_id` 或解密手机号，自动挂接至既有 `member_id`；已建档会员自助绑定或更换手机号（微信一键绑号与短信绑/换号）时，若目标手机号已归属同租户其他会员，**直接抛出 `127003` 拒绝自动合并实体**。
  4. **对齐内核确定性加密模型**：复用 `DeterministicEncryptTypeHandler` 加密 `ext_member_user.phone` 并建立联合唯一索引 `uk_ext_mem_user_phone_del(tenant_id, phone, deleted)`，不新增冗余 `phone_hash` 盲索引列；后台列表通过 `@FieldSensitive` 动态脱敏且筛选限定为**精确手机号查询**，后台详情按 `ADR-0007` 返回明文，C 端个人中心仅返回脱敏手机号与 `phoneBound` 状态位。

### 2.3 原生 `dynamic-active-timeout` 跨网关长会话、路径级匿名租户头与实时 `101005` 熔断

- **决策**：
  1. **零底座改动实现异构会话时长**：在 `bootstrap`、`cloud-auth`、`cloud-system`、`cloud-gateway` 四壳统一开启原生 `sa-token.dynamic-active-timeout: true`。管理端 `/admin/**` 继续默认执行全局 `24h / 30m` 严控；C 端 `/app/**`（`satoken-app`）由 `ext-member-auth` 签发时显式写入可配 `token-timeout`（默认 `7d`）与 `active-timeout`（默认 `-1`），支持小程序/H5/Mock 多端并发且停用/强退时一次性踢除该会员全部 `app` 设备。
  2. **双向路径级匿名租户放行**：基于 `B91`（`allow-anonymous-header-paths`）与 `C26`（`allow-header-paths`），四壳仅对 `/app/**` 放行匿名游客携带合法 `X-Tenant-Id`，全局 `allow-anonymous-header` / `allow-header` 保持 `false`；已登录态强制锁死会员归属租户。`TenantHeaderSwitchValidatorImpl` 仅在 `anonymous == true && "app".equals(loginType)` 分支放行校验并统一抛 `101005`，其余体系维持 `100002` 硬拒绝。
  3. **在途请求实时熔断替代反扫强退**：升级 `TenantAvailabilityInterceptor` 覆盖 `/app/**` 已登录 `satoken-app` 会话，当租户被停用、过期或关闭多租户时立即注销会话并返回 `101005`；后台停用/删除租户时不在 `SysTenantService` 中反向耦合全表扫描海量 C 端会员。

### 2.4 纯 Java 会员只读契约、防枚举公开清单与 `sms-mail` 三方对称裁剪

- **决策**：
  1. **面向下游商城的纯 Java 契约**：`ext-member-api` 提供 `RemoteMemberService`（`getMemberById`、`listMembersByIds`、`findMemberOpenId`、`listMemberIdentities`），确保 `ext-mall` 无需编译依赖 `ext-member-storage` 即可完成买家信息批量回填与微信 `JSAPI` `openId` 查询。
  2. **租户套餐门禁与防枚举默认关闭**：`SolidExtensionDescriptor#isTenantPackageGated()` 设为 `true`，多租户下 `boot-config` 与全部登录入口强校验目标租户套餐是否授权 `member` 扩展；`GET /app/auth/tenants` 仅暴露 `TenantSummaryDTO`（`tenantId`/`tenantCode`/`tenantName`）且受 `allow-public-tenant-list` 门控（默认 `false`），防范 SaaS 客户名单枚举泄露。
  3. **三方对称短信推导与引用计数裁剪**：`ext-member-auth` 独立维护 `MemberSmsOtpStore`（零依赖 `ext-auth-otp`），发码前调用 `isPhoneDisabled` 拦截已停用会员；`ExtMemberEnvironmentPostProcessor` 与 `ExtAuthOtp`/`ExtMessage` 处理器对称按纯字符串键执行 `ateng.boot.sms.enabled` 三方布尔 OR 推导，并将 `'member'` 纳入 `SHARED_FOUNDATION_ASSETS['sms-mail'].owners`（`['auth-otp', 'message', 'member']`）。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **聚合小程序凭证复用** | 彻底禁止平台租户 `0` 共享 `app_secret` | 会导致多商家聚合演示小程序无法在切换门店后完成微信登录，削弱 C 端无感多租户参考闭环完整性 |
| **手机号存储与索引** | 额外维护 `phone_hash` 盲索引列与独立盐值 | 仓库 `SysUser` 已成熟落地 `DeterministicEncryptTypeHandler`；新增冗余哈希列会引入密钥轮换与双列一致性维护负担 |
| **自助绑号冲突处理** | 静默自动合并两个已存在的会员实体 | 涉及订单、购物车、售后与地址归属重映射，极易在误操作或号码回收场景下引发跨人数据串账 |
| **C 端长会话实现** | 修改 `ateng-boot-satoken` 底座定制多套 `SaTokenConfig` 或强行拉长管理端 `active-timeout` | 拉长全局时长会削弱管理后台安全水位；原生 `sa-token.dynamic-active-timeout: true` 已能零补丁满足异构会话时长 |
| **租户停用 C 端踢除** | 在 `SysTenantService` 停用租户时全表游标扫描踢出所有 `ext_member_user` | 引入内核对扩展的反向耦合，且大商家百万级会员会拖垮管理端停用事务；拦截器实时 `101005` 熔断兼具零耦合与 0 秒生效 |
| **公开门店列表开关** | 在多租户开启时默认开放匿名 `GET /app/auth/tenants` | 在 SaaS 商业部署中会默认暴露全平台签约客户列表，须通过显式开关按需放行 |

---

## 4. 关联后果与约束

1. **共享核与配置联动增量**：`SolidConstants` 新增 `APP_LOGIN_TYPE`/`MP_APP_ID_HEADER_NAME`；`RemoteTenantService` 增量提供 `listAvailableTenants()`；四壳开启 `sa-token.dynamic-active-timeout: true` 与路径级 `/app/**` 匿名租户放行；三壳审计脱敏表增补 `jsCode`/`phoneCode`/`sessionKey`/`secretConfigJson`。
2. **数据与契约配额冻结**：`ext-member` 独占双库 Flyway `ext_member`（顺位 `260`、3 表）、确定性种子 `66000 ~ 66999`（2 页 8 按钮，全 `platform_only = 0`）、业务错码段 `127000 ~ 127999`（实际 `127001 ~ 127023`）；跨扩展共享资产 `sms-mail` 升级为三方引用计数。
3. **底座版本门禁**：本架构依赖 `B90`（`#1285`）、`B91`（`#1286`）与 `C26`（`#227`），本地 `-SNAPSHOT`（`ateng-boot:1.2.3-SNAPSHOT`、`ateng-cloud:1.2.1-SNAPSHOT`）已验真解锁 `dev` 联调；合入 `main` 与正式发版前须锁回双底座递进正式版本号。

---

## 5. 演进注记（2026-12-28 · 第四阶段 `Spec 12A` 原生 App 最小增量）

配合第四阶段跨平台原生 App 架构（[根仓 ADR-0014](../../../docs/adr/0014-cross-platform-native-app-architecture.md) · [`B93` `#1292`](https://github.com/atengk/ateng-boot/issues/1292)），在 100% 保持既有小程序 40 项 `/app/**` 契约与三切片零密钥边界不变的前提下，`ext-member` 执行五项增量演进：

1. **四渠道模型与无冲突多端标识头**：`ext_member_client.channel_type` 开放 `WECHAT_MP` / `WECHAT_APP` / `APPLE` / `MOBILE_APP` 四类枚举；`SolidConstants` 新增无冲突请求头 `X-Client-App-Id` / `X-Client-Channel`（避开网关开放平台已占用的 `X-App-Id` / `X-App-Key`，100% 兼容 `X-Mp-App-Id`）及可选 `X-App-Platform` / `X-App-Version`。其中 `MOBILE_APP` 为零密钥逻辑外壳，负责裁决 `STANDALONE` / `PLATFORM_AGGREGATED` 与版本归属；`WECHAT_APP` / `APPLE` 凭据按租户默认项解析，仅非 `STANDALONE` 聚合态允许回落平台租户 `0` 的 `platform_shared = 1` 共享凭据，独立品牌态严禁越界回落。
2. **微信 App 与 Sign in with Apple 登录及凭据托管**：`ext-member-storage` 接入 `ateng-boot-social`（详见 [`ADR-0015`](./0015-ext-auth-social-three-slice-and-identity-architecture.md) 第 5 节）并保持 `cloud-auth` 绝对无库零密钥；微信 App 与微信小程序同租户下经 `union_id` 自动归并至同一 `member_id`；`APPLE` 客户端采用结构化公开字段（`appleTeamId` / `appleKeyId`）与严格加密私钥（`applePrivateKeyPem`），仅允许全空或三项全填（禁止半成品），并新增加密列 `ext_member_identity.revoke_token`（仅存 Apple `refresh_token`，严禁落盘微信 `session_key`）。
3. **C 端身份管理与即时自助注销闭环**：新增第三方身份查询/绑定/解绑（延续冲突拒绝不合并，强制最后可用登录凭证底线，解绑 Apple 时事务后尽力调用 `auth/revoke`）；在 `ateng-solid-common` 新增纯 Java SPI `MemberAccountDeletionGuard` 供 `ext-mall` 零耦合阻断在途订单与售后；注销二次校验区分已绑手机（强制登录态本人手机号 `DELETE_ACCOUNT` 短信码）与纯三方未绑手机（校验当前设备 Token 的 `loginAtEpochSec <= 15 分钟` 近期重认证），单事务匿名化软删主表并物理清空全部身份，事务后全端强退、清理旧头像并尽力吊销 Apple 令牌。
4. **三态版本发布归口 `ext-member`（Flyway `V1.0.2`）**：因 `V1.0.1` 已被菜单图标修正占用，增量脚本顺延为 `V1.0.2__ext_member_native_app.sql`，新增 `ext_member_app_version`、`revoke_token` 列与菜单种子 `66300 ~ 66304`（`ext:member:version:*`，`platform_only = 0`）；`GET /app/auth/app-version/check` 按独立品牌租户或聚合态固定平台租户 `0` 裁决 `UP_TO_DATE` / `OPTIONAL` / `FORCE`，下载链接限白名单协议且仅允许删除下线态版本。
5. **非生产离线替身接缝与 `prod` 强熔断**：`SolidExtMemberProperties` 提供仅供非生产联调与根仓 `e2e/` 使用的 `wechat-open-base-url`（按精准前缀注入 `SocialHttpClient#setUrlRewriter`）与 `apple.*` 端点覆写项，并由 `ExtMemberStorageProdFailFastGuard` 在 `prod` Profile 强制启动熔断拦截所有测试覆写与底座高危社交开关。
