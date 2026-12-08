# ateng-solid-ext-auth-social-api

第三方社交登录扩展纯契约边界层，独占错误码段 `113000 ~ 113999`（已使用 `113001 ~ 113012`），严格零 Web / ORM / Redis / Dubbo 依赖，作为认证协议切片与持久化存储切片之间同源双装配跨壳解耦的唯一契约锚点。

## Language

**社交渠道标识 (providerKey)**:
运维在扩展配置中声明的第三方渠道实例唯一键（小写，如 `github`、`wecom-main`、`oidc-keycloak`），映射底座 `appKey`，用于支持同平台多实例接入并作为 `ext_user_social` 唯一索引锚点。
_Avoid_: 将配置实例键与底层协议枚举混称，或写死每平台仅允许单实例

**社交平台类型 (providerType)**:
底层 OAuth2 / OIDC 协议适配器的强类型枚举（`WECOM`、`DINGTALK`、`FEISHU`、`WECHAT_OPEN`、`GITHUB`、`GITEE`、`OIDC`），决定协议换码报文与外部身份字段归一规则。
_Avoid_: 用平台枚举代替渠道配置键，导致无法同时接入多个 OIDC IdP

**纯契约边界 (Pure API Contract Seam)**:
仅包含 `RemoteSocialBindingService`（3 个跨壳方法）、`ExtAuthSocialResultCode` 枚举及可序列化的 DTO / Command 模型，同时承载单体直连与微服务 `cloud-auth` 经 `@DubboReference` 消费 `cloud-system` 薄门面的对称契约。
_Avoid_: 在 `-api` 模块引入 MyBatis 实体、`Result<T>` 包装、HTTP 控制器或 Dubbo RPC 注解
