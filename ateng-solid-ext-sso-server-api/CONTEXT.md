# ateng-solid-ext-sso-server-api 领域词汇表

本模块定义企业统一身份源（`ext-sso-server`）的零私钥纯 Java 跨切片契约、错误码（`122001 ~ 122020`）、强类型配置与单开关联动环境处理器。

## 核心术语

- **零私钥跨服契约（Zero-Private-Key Runtime Contract）**：`RemoteSsoServerRuntimeService` 及其全部 `Serializable` DTO 严禁携带任何 RSA 私钥 PEM 或客户端密钥哈希；`RS256` 签名与 PBKDF2 慢哈希核验均通过远程委托在 `ext-sso-server-storage` 进程内完成，确保边缘认证节点即使被攻破亦无法伪造全局令牌。
- **单开关联动环境推导（Single-Toggle Environment Derivation）**：`ExtSsoServerEnvironmentPostProcessor` 以最低优先级（`addLast`）依据 `ateng.solid.ext.sso-server.enabled` 统一联动推导 `ateng.boot.oauth2.server.*`：关闭态强制压制底座开关为 `false`，开启态默认固化安全寿命、`ALL_CLIENTS` 吊销范围、`logout-primary-session=false`、`jwk.auto-generate-dev-key=false` 与 `openid` 自定义租户声明映射，且允许显式高优先级配置覆盖。
