# ateng-solid-ext-auth-social-auth

第三方社交登录（OAuth2 / OIDC）可插拔扩展认证协议切片（路由 `/admin/ext/auth-social/authorize` 与 `/admin/ext/auth-social/callback`，依赖 `common`、`system-api`、`ext-auth-social-api` 与 `ateng-boot-social`），在单体 `bootstrap` 与无数据库微服务认证壳 `cloud-auth` 中同源装配，严禁引入 JDBC / MyBatis-Plus / Flyway。

## Language

**社交渠道标识 (providerKey)**:
运维在扩展配置中声明的第三方渠道实例唯一键（小写，如 `github`、`wecom-main`、`oidc-keycloak`），映射底座 `appKey`，用于支持同平台多实例接入并作为 `ext_user_social` 唯一索引锚点。
_Avoid_: 将配置实例键与底层协议枚举混称，或写死每平台仅允许单实例

**社交平台类型 (providerType)**:
底层 OAuth2 / OIDC 协议适配器的强类型枚举（`WECOM`、`DINGTALK`、`FEISHU`、`WECHAT_OPEN`、`GITHUB`、`GITEE`、`OIDC`），决定协议换码报文与外部身份字段归一规则。
_Avoid_: 用平台枚举代替渠道配置键，导致无法同时接入多个 OIDC IdP

**外部身份三元组 (External Identity Tuple)**:
由 `(providerKey, externalScope, externalUserId)` 构成的同租户不可变外部身份联合键；其中 `externalScope` 按平台协议严格收敛（企微取 `corpid`、OIDC 取 `iss`、飞书取 `tenant_key`、其余固定空串 `""`），`externalUserId` 优先取跨应用不可变标识（微信开放平台优先 `unionid` 回退 `openid`）。
_Avoid_: 盲目透传可选 Scope 字段导致运维调整 Scope 后断绑，或直接以第三方可改名昵称/用户名作为唯一主键

**一次性社交票据 (Social Ticket)**:
由服务端 `SocialTicketStore` 基于 256-bit 随机熵签发并经原子 `GETDEL` 单次消费的短效凭证，严格区分为直登票据（`socialLoginTicket`，60 秒）与待绑定票据（`socialBindTicket`，10 分钟），绝不经过 URL Query 传输，遇 Redis 故障严格 Fail-Closed 抛 `113010`。
_Avoid_: 将一次性票据写入 URL 查询参数、复用同一票据同时充当登录与绑定凭证，或遇 Redis 异常降级内存

**实名核验绑定闭环 (Verified Bind Flow)**:
首次社交登录未命中绑定记录时，签发 `socialBindTicket` 引导用户通过已启用的内部账号凭据（账密或 OTP）完成身份核验后，由认证后置钩子 `SocialBindPostAuthenticateHook` 原子消费票据并调用契约建立绑定的安全闭环。
_Avoid_: 社交登录自动建号 `sys_user`、仅凭第三方未验证邮箱静默合并后台账号，或在回调页另造脱离核心认证体系的绑定旁路
