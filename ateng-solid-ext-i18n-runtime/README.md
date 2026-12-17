# ateng-solid-ext-i18n-runtime 动态多语言无库运行时切片

> 一句话定位：[`ateng-solid-ext-i18n-runtime`](./pom.xml)（详细术语边界见 [`CONTEXT.md`](./CONTEXT.md)，架构决策见 [`ADR-0026`](../docs/adr/0026-ext-i18n-dynamic-multilingual-architecture.md)）是动态多语言扩展的**绝对无库、零 ORM、零 Flyway、零 Dubbo、零 Servlet** 运行时切片，通过单开关联动、作用域叠加与只读 Redis L2 防空哨兵投毒保护，为单体宿主及无库微服务壳（如 `ateng-solid-cloud-auth`）提供正交且轻量可裁剪的动态翻译执行引擎。

---

## 0. 对外契约与能力全景速查矩阵

| 组件 / 配置项 | 装配时机与职责边界 | 核心契约 / 约束 | 关键实现载体 |
| :--- | :--- | :--- | :--- |
| 单开关联动处理器 | `EnvironmentPostProcessor` (`ORDER = LOWEST_PRECEDENCE - 17`) | 将 `ateng.solid.ext.i18n.enabled` 自动联动至 `ateng.boot.i18n.enabled`、隔离 Redis 前缀与失效主题，刻意不注入静态 `supported-locales` 白名单 | [`ExtI18nEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/env/ExtI18nEnvironmentPostProcessor.java) |
| 运行时前置装配 | 先于底座 `AtengI18nAutoConfiguration` 注册条件 Bean | 暴露 `SolidI18nExtensionDescriptor`（登录前开放、跨套餐豁免）、`TenantAwareI18nScopeResolver` 与缺省只读 L2 存储 | [`ExtI18nRuntimePreAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/autoconfigure/ExtI18nRuntimePreAutoConfiguration.java) |
| 动态批量译文器 | 后于底座 L1/L2 组装并前置覆盖公共层默认实现 | `@Primary` 实现 [`ateng-solid-common`](../ateng-solid-common/CONTEXT.md) 语义翻译口，内部走 `getEffectiveMessages` 批量加载保证零 N+1 | [`DynamicSolidI18nTranslator`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/translator/DynamicSolidI18nTranslator.java) |
| 只读防投毒 L2 | 无 DB 加载器（如 `cloud-auth`）且启用扩展时条件注册 | `get(...)` 正常读 Redis 共享译文；全部 `put`/`evict*` 严格空操作（No-op），杜绝反向写入 `__ATENG_I18N_EMPTY__` 污染全局基线 | [`ReadOnlyRedisI18nL2CacheStore`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/cache/ReadOnlyRedisI18nL2CacheStore.java) |
| 生产环境守卫 | `SmartInitializingSingleton` 启动收口核验 | `prod*` 且 `enabled=true` 下：Cloud 壳缺 Redis 分布/集群发布即快速失败（Fail-Fast），单体壳告警并退化 L1+DB | [`ExtI18nProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/guard/ExtI18nProdFailFastGuard.java) |

---

## 1. 模块定位与依赖边界

- **无状态无库隔离**：仅允许依赖 [`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)、`ateng-boot-i18n` 与可选 `ateng-boot-redis`（具体版本由父 POM [`pom.xml`](../pom.xml) 统一锁定），**严禁引入** `ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-solid-system*`、`ateng-cloud-*` 与 `jakarta.servlet..`。
- **前后端双态一致注册**：[`SolidI18nExtensionDescriptor`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/descriptor/SolidI18nExtensionDescriptor.java) 在扩展启用态注册核心元数据：
  - `extensionId = "i18n"`、`exposeBeforeLogin = true`（驱动未登录期登录页语种下拉）、`isMonolithOnlyForFrontend = false`（单体与 Cloud 双态对称开放）、`isTenantPackageGated = false`（跨租户全套餐免疫门控）；
  - 元数据字段固定输出 `defaultLocale`、`languagesPath = "/public/ext/i18n/languages"`、`bundlePath = "/public/ext/i18n/bundle"`。
- **双栈开关收口**：[`ExtI18nEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/env/ExtI18nEnvironmentPostProcessor.java) 注入属性源 `atengSolidExtI18nDefaults`，默认关闭总开关并推导：
  - `ateng.boot.i18n.enabled = <ateng.solid.ext.i18n.enabled>`
  - `ateng.boot.i18n.default-scope = "0"`、`ateng.boot.i18n.default-locale = ${ateng.solid.ext.i18n.default-locale:zh-CN}`
  - Redis 隔离键空间 `${SOLID_REDIS_KEY_PREFIX:solid:}i18n:` 与集群失效主题 `${SOLID_REDIS_KEY_PREFIX:solid:}i18n:cache:invalidate`。

---

## 2. 核心机制：作用域叠加、只读 L2 与生产 Fail-Fast

```mermaid
flowchart LR
    REQ["请求线程 Locale + TenantContext"] --> SCOPE["TenantAwareI18nScopeResolver<br/>tenantId > 0 ➔ [tenantId, '0'] / 否则 ['0']"]
    SCOPE --> TRANS["DynamicSolidI18nTranslator<br/>getEffectiveMessages 批量读取"]
    TRANS --> BOOT_I18N["ateng-boot-i18n L1"]
    BOOT_I18N -->|L1 未命中| L2{"部署拓扑探测"}
    L2 -->|主模块 / 系统壳 / 单体| RW["读写 Redis L2 + DbI18nMessageLoader"]
    L2 -->|cloud-auth 无库壳| RO["ReadOnlyRedisI18nL2CacheStore<br/>读穿透 Redis · put/evict 严禁回写空哨兵"]
```

### 2.1 只读 Redis L2 防空哨兵投毒机制

1. 在 Cloud 架构中，`cloud-auth` 挂载本无库运行时切片，不连接业务库、未注册 `I18nMessageLoader`；
2. 若使用底座默认读写 L2 存储，无库壳在查得某语种或词条缺失时会回写 `__ATENG_I18N_EMPTY__` 占位哨兵，反向污染 `cloud-system` 与集群共享的 Redis L2；
3. [`ExtI18nRuntimePreAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/autoconfigure/ExtI18nRuntimePreAutoConfiguration.java) 通过缺失条件同时检测 `I18nMessageLoader` 与 `I18nL2CacheStore` 均未注册时，注入 [`ReadOnlyRedisI18nL2CacheStore`](./src/main/java/io/github/atengk/solid/ext/i18n/runtime/cache/ReadOnlyRedisI18nL2CacheStore.java)：仅保留 `get` 读穿透（异常记录警告并安全返回空结果），屏蔽所有写与驱逐动作。

### 2.2 `SolidExtI18nProperties` 全量配置项（前缀 `ateng.solid.ext.i18n`）

| 属性名 | 类型 | 默认值 | 核心职责与安全护栏 |
| :--- | :--- | :--- | :--- |
| `enabled` | `boolean` | `false` | 扩展总开关，关闭态零拦截、零路由与零公开契约暴露 |
| `default-locale` | `String` | `zh-CN` | 系统初始兜底 BCP-47 语种标签 |
| `max-json-import-bytes` | `int` | `2097152` (`2MB`) | JSON 导入文本及上传文件最大字节上限 |
| `max-json-import-depth` | `int` | `10` | 嵌套 JSON 最大层级深度阈值，防深度递归攻击 |
| `max-import-rows` | `int` | `5000` | 单次 JSON / Excel 批量导入最大有效词条行数上限 |
| `max-excel-import-bytes` | `int` | `5242880` (`5MB`) | Excel 导入文件最大字节上限 |
| `max-key-length` | `int` | `191` | 单条词条键名长度物理上限（适配 utf8mb4 唯一索引） |
| `max-value-length` | `int` | `4000` | 单条译文正文最大字符长度上限 |
| `warmup-on-startup` | `boolean` | `true` | 应用就绪后是否后台异步预热启用态全量语种与租户基线 |

### 2.3 `ExtI18nProdFailFastGuard` 生产环境决策矩阵

| 活跃 Profile | 扩展开关 `enabled` | 运行态判定 (`Cloud` vs `单体`) | `StringRedisTemplate` / Redis / 集群广播就绪度 | 行为结果 |
| :--- | :--- | :--- | :--- | :--- |
| 非 `prod*` | `true` / `false` | 任意 | 任意 | 静默放行 |
| `prod*` | `false` | 任意 | 任意 | 静默放行 |
| `prod*` | `true` | Cloud 分布式态（命中 `spring.cloud.nacos.discovery.enabled`、`ateng.solid.cloud.dubbo.{consumer-enabled,provider-enabled}` 或 `dubbo.registry.address`） | 任一缺失（`!bootEnabled` 或无 `StringRedisTemplate` / Redis / 集群开关） | **启动阻断抛 `IllegalStateException`（Fail-Fast）** |
| `prod*` | `true` | 单体运行态（非 Cloud 分布式） | 缺失 Redis 或未开集群同步 | 打印清晰结构化告警并退化至本地 L1 + DB 直查运行 |

---

## 3. 自测验证锚点与运行指令

- **模块内单元测试（5 套件）**：[`ExtI18nEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/i18n/runtime/env/ExtI18nEnvironmentPostProcessorTest.java)、[`ReadOnlyRedisI18nL2CacheStoreTest`](./src/test/java/io/github/atengk/solid/ext/i18n/runtime/cache/ReadOnlyRedisI18nL2CacheStoreTest.java)、[`TenantAwareI18nScopeResolverAndTranslatorTest`](./src/test/java/io/github/atengk/solid/ext/i18n/runtime/translator/TenantAwareI18nScopeResolverAndTranslatorTest.java)、[`ExtI18nProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/i18n/runtime/guard/ExtI18nProdFailFastGuardTest.java)、[`ExtI18nRuntimeAutoConfigurationTest`](./src/test/java/io/github/atengk/solid/ext/i18n/runtime/autoconfigure/ExtI18nRuntimeAutoConfigurationTest.java)；
- **跨模块联调锚点**：[`I18nCommonSpiTest`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/i18n/I18nCommonSpiTest.java)（公共 SPI 零污染契约）、[`CloudAuthExtI18nIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtI18nIntegrationTest.java)（无库认证壳只读 L2 零空哨兵写入验证）。

```bash
# 仅运行运行时切片离线测试（ateng-solid-server 目录）
mvn test -pl ateng-solid-ext-i18n-runtime -Dtest=ExtI18nEnvironmentPostProcessorTest,ReadOnlyRedisI18nL2CacheStoreTest,TenantAwareI18nScopeResolverAndTranslatorTest,ExtI18nProdFailFastGuardTest,ExtI18nRuntimeAutoConfigurationTest
```
