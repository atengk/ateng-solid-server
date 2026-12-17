# ateng-solid-ext-i18n-runtime

企业动态多语言国际化无库运行时切片（`extensionId = "i18n"`，严格零数据库、零 MyBatis-Plus、零 Flyway、零 Dubbo、零 Servlet 依赖）。向上服务 `ateng-solid-bootstrap`、`ateng-solid-ext-i18n` 与无库微服务壳 `ateng-solid-cloud-auth`，统一收敛单开关联动 `ExtI18nEnvironmentPostProcessor`、租户-平台双层作用域解析 `TenantAwareI18nScopeResolver`、只读 Redis L2 缓存防投毒适配器 `ReadOnlyRedisI18nL2CacheStore` 与生产环境 Fail-Fast 守卫 `ExtI18nProdFailFastGuard`。

## Language

- **动态翻译主线（Dynamic Solid I18n Translator）**：以 `@Primary` 注册于共享核心层的运行时翻译实现 [`DynamicSolidI18nTranslator`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/translator/DynamicSolidI18nTranslator.java)，内部通过 `getEffectiveMessages` 一次性批量拉取作用域叠加后的词条快照并渲染，彻底杜绝列表/字典逐项渲染下的 N+1 查库开销，并保留自定义动态 `BusinessException` 原始文本。
  _Avoid_：在 `DynamicSolidI18nTranslator` 或业务循环体内逐 key 单查缓存、或盲目覆盖非标准参数化业务异常文案。

- **双层叠加作用域（Tenant-Aware Overlay Scope）**：[`TenantAwareI18nScopeResolver`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/scope/TenantAwareI18nScopeResolver.java) 按当前上下文解析读取叠加优先级链——当租户大于 `"0"` 时按 `[tenantId, "0"]` 查找（租户覆写优先，缺省回退平台 `"0"` 基线），否则仅读取 `["0"]`。
  _Avoid_：允许普通租户修改平台 `"0"` 基线数据，或将跨租户作用域数据混入 `"0"` 全局前缀。

- **只读 L2 防空哨兵投毒（Read-Only L2 Sentinel Guard）**：无业务 DB 加载器的认证壳专用的缓存适配器 [`ReadOnlyRedisI18nL2CacheStore`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/cache/ReadOnlyRedisI18nL2CacheStore.java)，允许读取共享 Redis 语言缓存，但静默忽略所有 `put` 与 `evict*` 操作，彻底阻断无库节点回写 `__ATENG_I18N_EMPTY__` 占位哨兵污染集群公共缓存。
  _Avoid_：在无数据库连接的 Cloud Auth 壳挂载可写 L2 缓存，或在正常运行时绕开集群失效主题做手工孤立写缓存。

- **单开关双驱动与不锁白名单（Single Switch & Dynamic Supported Locales）**：[`ExtI18nEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/env/ExtI18nEnvironmentPostProcessor.java) 单一收敛 `ateng.solid.ext.i18n.enabled -> ateng.boot.i18n.enabled`，并刻意不向配置文件写入静态 `supported-locales`，确保运营期新增小语种即时生效无需重启。
  _Avoid_：在配置中心或环境处理器中硬编码写死有限静态语种白名单、或同时暴露双重人工同步开关。

## Boundaries

- **向内允许依赖**：[`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)、`ateng-boot-i18n` 与可选 `ateng-boot-redis`（`prod` 分布式态强制就绪）。
- **绝对禁止依赖**：`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-solid-system`、`ateng-solid-system-api`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任意 Servlet/WebFlux API 及其它 `ext-*` 模块。
- **扩展能力矩阵**：`exposeBeforeLogin = true` 保证未登录态语言下拉可用；`isMonolithOnlyForFrontend = false` 实现单体与 Cloud 双态能力同构；`isTenantPackageGated = false` 对全部租户套餐无条件免门控放行界面多语言能力（仅后台“语种管理”按钮 `64002` `platform_only = 1` 保持平台独占）。
