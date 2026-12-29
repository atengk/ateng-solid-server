# ADR-0015: 社交登录扩展 (`ext-auth-social`) 三切片跨壳拆分、7 平台身份归一与安全绑定架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-08`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system`、`ateng-solid-ext-auth-social-api`、`ateng-solid-ext-auth-social-auth`、`ateng-solid-ext-auth-social-storage`、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`ADR-0013`（认证共享内核深接缝）](./0013-auth-kernel-seam-and-ext-auth-otp-store.md) · [`phase2-wave2-spec7c-auth-social.md`](../../../docs/specs/phase2-wave2-spec7c-auth-social.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#163`](https://github.com/atengk/ateng-solid/issues/163) · [`atengk/ateng-boot#1207` (`B39`)](https://github.com/atengk/ateng-boot/issues/1207)

---

## 1. 背景与难以逆转的约束

在设计 Wave 2 第三方 OAuth2 / OIDC 社交登录与绑定扩展 `ext-auth-social`（接入已去重依赖重构的 `ateng-boot-social` `B39` 底座）时，一手源码与架构守卫交叉核查暴露出四类具有长期结构性影响的设计张力，若按表面直觉拼装将直接违背微服务无库红线、引发多租户与跨平台断绑、或造成认证绕过与运维死锁：

1. **`cloud-auth` 绝对无库红线 vs 登录前零跨服 RPC vs `ext_user_social` 持久化需求**：
   - `CloudExtensionCatalogProvider#listBeforeLoginDescriptors` 强制规定登录前能力曝光（`/admin/auth/login-config`）与 `AuthGrantHandler` 必须装配于 `ateng-solid-cloud-auth` 本进程内（零跨服 RPC）；
   - 然而 `CloudAuthArchitectureGuardTest` 严禁 `cloud-auth` 引入任何 JDBC、MyBatis-Plus、Flyway 或 `Mapper` 持久化实现，而 `CloudSystemArchitectureGuardTest` 又强制 `cloud-system` 的 `@DubboService` 门面必须与 `system-api` 远程接口保持 `1:1` 严格对齐。若把含 `ext_user_social` 的单模块直接塞入 `cloud-auth`，或把扩展接口硬塞进核心 `system-api`，将破坏无库红线或削弱 `--mode full` 物理裁剪的洁净度。
2. **`B39` 一手源码与 7 平台协议的隐蔽差异及静态 `redirect_uri` 瓶颈**：
   - `B39` 中 `WechatOpenOAuthProvider` 将 `SocialUser.providerUserId` 设为应用内 `openId` 并单独填写 `unionId`，与企业微信/钉钉/飞书优先跨应用标识的口径不对称；同时 `FeishuOAuthProvider` 恒填 `tenantScopeId = tenant_key`，而 `DingtalkOAuthProvider` 仅当配置 `corpId` 或申请 `corpid` Scope 时才填 `tenantScopeId`（否则为 `null`），若盲目透传 `tenantScopeId`，运维日后增减 `corpid` Scope 将直接打断钉钉历史绑定记录；
   - `B39` 全部 7 个内置 `SocialOAuthProvider` 在 `buildAuthorizeUrl` 与 `exchangeUser` 均硬读取静态 `appConfig.getRedirectUri()`（`StateContext.redirectUrl` 仅表示授权完成后的站内深链），导致同时运行的双轨管理端（自研端 `28000` 与 VBen 端 `28001`）或多域名部署无法共享同一渠道标识。
3. **首次未绑定引导如何零扩展耦合兼容账密与 OTP 登录**：
   - 红线严禁 `/admin/**` 通过社交登录自动新建 `sys_user`，也不允许仅凭第三方邮箱/手机号未经核验静默接管高权限后台账号；
   - 若直接在 `/auth/social/callback` 自绘绑定表单，则无法复用 `ext-auth-otp`（短信/邮箱验证码登录）、图形验证码与 `101004` 防爆破倒计时，或者会在前端造成扩展间静态耦合。
4. **零管理菜单下的删人孤立绑定死锁与测试后门治理**：
   - `ext-auth-social` 定位零 `sys_menu` 种子且仅在个人中心提供自助绑定/解绑；若管理员在系统用户管理软删了某 `sys_user`，其 `ext_user_social` 保持未删除将触发唯一索引永久占坑，使该第三方账号再也无法绑定其他或重建账号。同时，E2E 验证必须穿透真实密码学与协议栈，不能在正式业务代码中塞入测试后门或 `!prod` Mock 适配器。

---

## 2. 核心架构决策

### 2.1 三切片跨壳拆分、`cloud-system` 零密钥边界与动态 ArchUnit 守卫

- **决策**：
  1. **三切片物理拆分与统一根包**：模块统一命名 `ateng-solid-ext-auth-social-{api,auth,storage}`，根包对齐 `ADR-0005` 规范收口为 `io.github.atengk.solid.ext.auth.social.{api,auth,storage}`（修正总蓝图笔误的 `ext.social.api`）：
     - `api`：仅定义纯 Java 契约 `RemoteSocialBindingService`（仅 3 个跨壳方法：`findByIdentity`、`bind`、`touchLoginSnapshot`）与不可变/可序列化 DTO/Command，零 Web/ORM/Dubbo 依赖；
     - `auth`：无库认证协议侧（依赖 `ateng-boot-social`、`common`、`system-api`、`ext-auth-social-api`），承载 `SocialAuthGrantHandler`、`SocialBindPostAuthenticateHook`、`/admin/ext/auth-social/{authorize,callback}`、`SocialTicketStore`、`SolidExtensionDescriptor` 与 `prod` 熔断；单体挂 `bootstrap`，Cloud 挂 `ateng-solid-cloud-auth`；
     - `storage`：持久化与绑定管理侧（承载 `ext_user_social` 独立双库 Flyway `ext_auth_social/{vendor}` `order = 130`、Mapper、`RemoteSocialBindingService` 本地实现、个人中心 `/admin/ext/auth-social/bindings/**` 及用户删除联动监听）；单体挂 `bootstrap`，Cloud 挂 `ateng-solid-cloud-system`。
  2. **2 个可整文件裁剪 Cloud 薄桥接与漂移容错**：在 `cloud-auth` 置独立配置类 `ExtAuthSocialDubboReferenceConfiguration`（`@ConditionalOnClass` 注册 `@Bean ReferenceBean<RemoteSocialBindingService>`），在 `cloud-system` 置 `RemoteSocialBindingDubboFacade`（通过 `ObjectProvider<RemoteSocialBindingService>` 弱注入，若遇跨壳单边关闭配置漂移，Facade 显式抛出 `113001` Fail-Closed，确保系统壳自身仍可正常启动）；两文件同步登记进 `extensions-manifest.mjs` `extraPaths` 实现零残留整文件裁剪。
  3. **网关优先级路由与 `cloud-system` 零 OAuth 密钥边界**：网关配置 `solid-ext-auth-social-bindings`（`/admin/ext/auth-social/bindings/** -> lb://ateng-solid-cloud-system`，`order = -10`，严禁入白名单）优先于 `solid-ext-auth-social`（`/admin/ext/auth-social/** -> lb://ateng-solid-cloud-auth`，`order = 0`，`exclude-paths` 仅放行 `/authorize` 与 `/callback`）；个人中心前端并行消费 `GET /admin/ext/auth-social/bindings` 与 `GET /admin/auth/login-config`，使 `cloud-system` **完全不持有任何 OAuth2 `clientId`/`clientSecret` 或渠道清单**，也无需反向 RPC 探测 `cloud-auth`。
  4. **双层 ArchUnit 守卫升级**：升级 `CloudSystemArchitectureGuardTest` 规则 4 动态扫描 `system.api.service.Remote*Service` + 类路径可选的 `ext..api..Remote*Service` 的 `1:1` 覆盖，并在 `ArchitectureGuardTest` 同步将 `io.github.atengk.solid.ext..api..` 纳入零 Web/ORM/Redis/Dubbo/`Result<T>` 及 DTO `Serializable` 约束。

### 2.2 领域术语分离与 7 平台 `(external_scope, external_user_id)` 归一不变量

- **决策**：
  1. **术语与索引锚定分离**：明确区分**社交渠道标识 (`providerKey`)**（YAML 配置的部署实例键，如 `github`、`wecom-main`、`oidc-keycloak`，映射底座 `appKey`，支持同平台多实例）与**社交平台类型 (`providerType`)**（底层协议枚举 `SocialProviderType`）；`ext_user_social` 两张复合唯一索引 `uk_ext_user_social_identity_deleted (tenant_id, provider_key, external_scope, external_user_id, deleted)`（MySQL `utf8mb4` 索引键长 `2062B <= 3072B` 安全上限）与 `uk_ext_user_social_user_provider_deleted (tenant_id, user_id, provider_key, deleted)` 均锚定 `provider_key`（同步冗余落 `provider_type`、`external_union_id`、`external_open_id`）。
  2. **7 大平台身份键显式归一规则**：
     - `external_user_id`：`WECHAT_OPEN` 显式按 `firstNonBlank(unionId, providerUserId)` 取值（优先跨应用 `unionid`，未认证回退 `openid`，并在表内留存两列便于审计溯源），其余 6 平台取底座归一后的 `SocialUser.providerUserId`；
     - `external_scope`：按 `providerType` 显式收敛，不再盲目透传 `tenantScopeId`——`WECOM` 取 `corpid`、`OIDC` 取 `iss`、`FEISHU` 取 `tenant_key`，而 `DINGTALK` / `WECHAT_OPEN` / `GITHUB` / `GITEE` 强制归一化为空串 `""`（因钉钉 `unionId` 已在开发者主体内全局唯一，避免运维增减 `corpid` Scope 造成历史绑定全部失效）。

### 2.3 配置单源桥接、底座增强 `B50` 动态回调与 `prod` 六重熔断

- **决策**：
  1. **单源收口与非侵入式开关**：全部管理端渠道配置与前端展示元数据统一收口在 `ateng.solid.ext.auth-social.providers.<providerKey>.*`（直接复用底座 `WecomAppConfig`/`DingtalkAppConfig`/`GithubAppConfig`/`GiteeAppConfig`/`OidcAppConfig` 嵌套类型），经 `SocialAppConfigProvider` SPI 动态桥接给 `SocialAppFactory`；对齐 `ADR-0013` 保护下游 `biz-*` 策略，不使用高优先级 `EnvironmentPostProcessor` 锁死底座，而是在 `EXT:AUTH_SOCIAL_CFG` YAML 围栏默认声明 `ateng.boot.social.enabled: ${SOLID_SOCIAL_BOOT_ENABLED:false}`；后台默认设置 `rejectSnapshotUser = true`。
  2. **登记底座增强 `B50` 支持按次 `callbackRedirectUri` 覆写与回放**：严格遵循 [底层零补丁 SOP](../../../docs/agents/foundation-first-gate.md)，禁止在上层通过 `ThreadLocal` 污染 `SocialAppConfigProvider` 绕过；向 `ateng-boot-social` 提报 `B50`（[`atengk/ateng-boot#1217`](https://github.com/atengk/ateng-boot/issues/1217)）通用增强，允许 `SocialAuthorizeContext` / `StateContext` / `SocialExchangeContext` 携带可选 `callbackRedirectUri`（缺省回退 `appConfig.getRedirectUri()`，通过 `validateAbsoluteCallbackUri` 强校绝对 URL），由 7 大适配器在生成授权链接与换取 Token 时一致回放；上层 `/authorize` 强校前端传入的动态 `redirectUri` 必须命中 `allowed-redirect-origins` 且路径精确为 `/auth/social/callback`。
  3. **`prod` 启动期 6 项 Fail-Fast 熔断**：在 `prod`/`production`/`prod-*`/`prod_*` Profile 开启扩展时，若缺失 `StringRedisTemplate`、`allowed-redirect-origins` 为空或含 `*`/非 `http(s)`、缺失 `SocialAuthTemplate`、任一启用渠道缺必填项（如 `WECOM` 缺 `agentId`、`OIDC` 既缺 `issuerUri` 又缺静态四端点）、开启 `allow-insecure-http=true`、或开启 `ignore-check-state=true`/`session.auto-issue=true`/`controller.enabled=true`，启动期直接抛出 `IllegalStateException` 阻断运行。

### 2.4 双票据 `SocialTicketStore`、`sessionStorage` 回流 `/login` 与钩子绑定闭环

- **决策**：
  1. **独立强类型双票据存储 `SocialTicketStore`**：复用底座 `SocialStateStore` 托管 OAuth `state` + PKCE + `nonce`（封装 Redis 异常映射 `113010` Fail-Closed），在 `ext-auth-social-auth` 自建领域内聚 `SocialTicketStore`（Redis Lua `GETDEL` + 非 `prod` 有界内存，Redis 异常严格抛 `113010`），分别承载 `socialLoginTicket`（`60s`）与 `socialBindTicket`（`10m`，原生携带 `tenantId`/`tenantCode` 与归一化身份三元组，避免污染底座 `SocialUser`）。
  2. **停用校验与全通道审计口径统一**：`/callback` 命中绑定记录后签发 `socialLoginTicket`；**将 `sys_user` 在职/停用核验（`101003`）、通道隔离防爆破锁定（`social:<providerKey>:<externalUserId>`）与登录成功快照刷新留置在 `SocialAuthGrantHandler#authenticate`**，与账密/OTP 共享同一 `AuthService#login` 失败/成功审计管道。
  3. **极薄登录覆盖层 + `AuthPostAuthenticateHook` 原子核销**：`/callback` 遇到 `BIND_REQUIRED` 时仅将预览与 `bindTicket` 写入 `sessionStorage`（严禁进 URL Query）并跳回 `/login`；双轨登录页仅向 `login-extra` 暴露扩展无关的 `setLoginOverlay`/`clearLoginOverlay` 轻接缝（横幅提示、锁定目标 `tenantCode`、自动合入 `extras`、`clearOnErrorCodes` 自动撤回），从而零耦合兼容账密与短信/邮箱 OTP 登录。`SocialBindPostAuthenticateHook` 拒绝 `grantType = "social"` 链式绑定；主凭据失败时不触发 Hook 以保留票据供重试；主凭据通过后先执行 `GETDEL` 原子消费 `socialBindTicket`，校验 `ticket.tenantId == principal.tenantId` 并处理同身份幂等刷新及抢绑（`113006`）/同渠道已绑他人账号（`113007`）拦截。

### 2.5 数据最小化、同库 `UserDeletedEvent` 自动清理与零服务端测试后门

- **决策**：
  1. **数据最小化**：`ext_user_social` 仅存身份键、展示快照（`external_nickname`、`external_username`、`external_avatar` 且仅接收 `http(s)` URL）与绑定/最近登录时间，**绝不持久化**任何第三方 `access_token`、`refresh_token`、`id_token`、`rawAttributes` 及 `email`/`phone`（零额外 PII 加密面）。
  2. **同库领域事件消除删人占坑死锁**：在 `ateng-solid-common` 新增 `UserDeletedEvent(tenantId, userIds)`，由 `SysUserService#deleteUsers` 在同物理事务内发布、`ext-auth-social-storage` 监听并同库逻辑软删关联 `ext_user_social`（单体同进程、Cloud 下 `SysUserService` 与 `ext-auth-social-storage` 同驻 `cloud-system` 同进程同库，零跨服 RPC，未装配扩展时零副作用）。
  3. **零服务端后门 E2E**：生产代码绝不内置 Mock 适配器或 `!prod` 测试端点；单测使用 OkHttp `MockWebServer` 离线验证 7 平台协议，全栈 `e2e/` 自起本地轻量 Node RS256 OIDC Mock IdP，通过标准 `OIDC` 渠道配置穿透真实生产代码完成双态双端全链路验收。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **模块部署形态** | 单模块携带 Mapper/Flyway 直接挂进 `cloud-auth` | 直接违反 `CloudAuthArchitectureGuardTest` 无库硬红线 |
| **个人中心渠道元数据** | 在 `cloud-system` 再配一份完整渠道清单或反向 Dubbo 查 `cloud-auth` | 造成双处配置漂移或双向循环依赖，`cloud-system` 被迫接触认证配置 |
| **配置来源** | 凭据放 `ateng.boot.social.apps.*`，上层仅配展示覆盖 | 违背 `contracts.md` 配置收口于 `ateng.solid.*` 规范，运维需维护两处 YAML |
| **多端动态回调地址** | 上层用 `ThreadLocal` 包装 `SocialAppConfigProvider` 篡改 `redirectUri` | 违背 `ADR-0004` 与底层零补丁红线，污染缓存指纹且多线程极易泄漏 |
| **钉钉 `external_scope`** | 盲目透传底座 `SocialUser.tenantScopeId` | 运维后期增删 `corpid` Scope 会导致新旧 `external_scope` 不一致从而断绑 |
| **首次绑定页面** | 在 `/auth/social/callback` 自绘仅支持账密的绑定表单 | 无法复用 `ext-auth-otp`（短信/邮箱登录）与图形验证码/锁定倒计时，或导致前端扩展强耦合 |
| **用户删除联动** | 不处理 `SysUserService#deleteUsers` 对 `ext_user_social` 的影响 | 零管理菜单下被删用户的第三方账号将在同租户永久被唯一索引锁死，只能手工改库 |
| **E2E 验证替身** | 在 `ext-auth-social-auth` 源码中内置 `@Profile("!prod")` Mock 平台 | 生产镜像携带非业务测试代码并增加裁剪清理风险 |

---

## 4. 关联后果与约束

1. **对共享内核与底座准入**：`ateng-solid-common` 新增极简 `UserDeletedEvent` 对所有现有模块 100% 向后兼容；`Spec 7C` 联调依赖上游 `ateng-boot-social` 完成 `B50` 改造并刷新本地 `1.2.2-SNAPSHOT`，合入 `main` 与正式发版前仍须锁回正式版本号。
2. **对双端与脚手架裁剪**：双轨前端对称通过 `login-extra` 覆盖层接缝、公开静态回调 `/auth/social/callback` 与个人中心 `profile-tab` 接入，零跨端共享源码包；三切片、2 个 Cloud 薄桥接、双路由、`AUTH_SOCIAL_*` 围栏及前端模块全部纳入 `extensions-manifest.mjs` 统一支持 `--mode full` 零残留物理裁剪。

---

## 5. 演进注记（2026-12-28 · 第四阶段 `Spec 12A` 共享 `ateng-boot-social`）

第四阶段为跨平台原生 App 补齐微信 App 登录与 Sign in with Apple（基于 [`atengk/ateng-boot#1292` (`B93`)](https://github.com/atengk/ateng-boot/issues/1292)）后，`ateng-boot-social` 不再由 `ext-auth-social` 独占，而是由 B 端 `ext-auth-social-auth`（部署于 `bootstrap` / `cloud-auth`）与 C 端 `ext-member-storage`（部署于 `bootstrap` / `cloud-system`）共享消费，据此对第 2.1 / 2.3 节作出三项向后兼容演进：

1. **低优先级对称布尔 OR 开关推导**：由于 `AtengSocialAutoConfiguration` 声明 `matchIfMissing = true`，为避免 `cloud-system` 在关闭扩展时误装配底座并消除双开关运维心智，由 `ExtMemberEnvironmentPostProcessor` 与 `ext-auth-social-api` 侧对称维护最低优先级默认属性源 `atengSolidSharedSocialDefaults`——按 `ext-member.enabled || ext-auth-social.enabled` 自动推导 `ateng.boot.social.enabled` 并默认锁定 `controller.enabled = false`、`session.auto-issue = false`（下游 `biz-*` 仍可随时通过显式 YAML 或环境变量高优先级覆写，保留原保护 `biz-*` 意图）。
2. **链式供给器命名空间隔离**：依托 `B93` 的 `SocialAppFactory` 链式 `ObjectProvider<SocialAppConfigProvider>`，B 端 `SolidSocialAppConfigProvider` 与 C 端 `DbMemberSocialAppConfigProvider`（逻辑键前缀 `extmember_social_t{tenantId}_{channel}_{appId}`）按 `@Order` 协同工作，未命中即返回 `null` 交由链条下一供给器，零冲突共存。
3. **`cloud-system` 零 B 端密钥边界精化**：`cloud-system` 仍严禁出现任何 B 端 `ext-auth-social` 静态 OAuth 凭据与 `ateng.boot.social.apps.*` 静态密钥配置，且由 `ExtMemberStorageProdFailFastGuard` 在 `cloud-system` 侧同步补齐 `prod` 禁止开启 `ateng.boot.social.{controller.enabled,session.auto-issue,oidc.allow-insecure-http}` 的启动期熔断。
