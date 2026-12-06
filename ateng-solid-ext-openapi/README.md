# ateng-solid-ext-openapi 开发期接口文档开关扩展模块

> 一句话定位：Wave 1 开发期可插拔接口文档开关扩展（零数据表、零 Flyway 迁移、零菜单种子、零业务错误码），通过 `ateng.solid.ext.openapi.enabled`（默认 `false`）单开关收敛联动 `ateng-boot-openapi`、`springdoc` 与 `satoken-admin` 安全契约，提供 `prod` 三重物理熔断、按进程控制面包自动隐藏空白分组（`01-auth` / `02-system` / `03-extensions`），以及“单体 B1 同源内嵌 + Cloud 双壳直连零网关聚合”安全边界。

---

## 0. 对外契约、安全引擎与能力全景速查

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 前置环境收敛与 `prod` 三重物理熔断 | [`ExtOpenApiEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/openapi/env/ExtOpenApiEnvironmentPostProcessor.java) | `ateng.solid.ext.openapi.enabled`<br/>`ateng.boot.openapi.enabled`<br/>`springdoc.api-docs.enabled`<br/>`springdoc.swagger-ui.enabled` | 执行顺序严格早于底座 `OpenApiEnvironmentPostProcessor`（`ORDER = OpenApiEnvironmentPostProcessor.ORDER - 10`）；关闭态强置底座与原生 springdoc 全关闭；激活 `prod`/`production`/`prod-*`/`prod_*` Profile 时任一文档开关为 `true` 即刻抛 `IllegalStateException` 阻断启动 | [`ExtOpenApiEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/openapi/ExtOpenApiEnvironmentPostProcessorTest.java)<br/>[`ExtOpenApiLifecycleAndGuardIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtOpenApiLifecycleAndGuardIntegrationTest.java) |
| 扩展能力描述符与安全方案对齐 | [`ExtOpenApiAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/openapi/autoconfigure/ExtOpenApiAutoConfiguration.java)<br/>[`SolidExtOpenApiProperties`](./src/main/java/io/github/atengk/solid/ext/openapi/properties/SolidExtOpenApiProperties.java) | `SolidExtensionDescriptor` (`openapi`)<br/>`ateng.boot.openapi.satoken.*`<br/>`ateng.boot.openapi.guard.mode` | 注册 `extensionId = "openapi"`（`exposeBeforeLogin = false`、`isMonolithOnlyForFrontend = true`、`isTenantPackageGated = false`）；仅单体非生产态通过 `GET /admin/auth/info` 的 `enabledExtensions` 向前端返回 `"openapi"`，Cloud 态自动剔除；对齐 `satoken-admin` 请求头、`auto-whitelist=true` 与 `NONE` 放行文档静态资产 | [`ExtOpenApiLifecycleAndGuardIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtOpenApiLifecycleAndGuardIntegrationTest.java)<br/>[`CloudAuthExtOpenApiIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtOpenApiIntegrationTest.java) |
| 非空动态三分组装配 | [`ExtOpenApiGroupedOpenApiPostProcessor`](./src/main/java/io/github/atengk/solid/ext/openapi/group/ExtOpenApiGroupedOpenApiPostProcessor.java) | `01-auth`（`01-认证中心`）<br/>`02-system`（`02-系统管理`）<br/>`03-extensions`（`03-可插拔扩展`） | 移除空白 `defaultGroupedOpenApi`，扫描容器内 `@Controller`/`@RestController` 包归属按需生成非空分组；支持用户显式配置 `ateng.boot.openapi.groups` 时完全让位，通过 `hide-empty-groups`（默认 `true`）控制零接口空白分组隐藏 | [`ExtOpenApiLifecycleAndGuardIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtOpenApiLifecycleAndGuardIntegrationTest.java)<br/>[`CloudAuthExtOpenApiIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtOpenApiIntegrationTest.java)<br/>[`CloudSystemExtOpenApiIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtOpenApiIntegrationTest.java) |
| Cloud 双壳直连白名单与零网关聚合边界 | `ateng-solid-cloud-auth` (`:28101`)<br/>`ateng-solid-cloud-system` (`:28102`)<br/>`ateng-solid-cloud-gateway` (`:28100`) | `ateng.boot.satoken.same-token.excludes`（仅 `dev`）<br/>`ateng.cloud.gateway.openapi.{enabled,guard-mode}` | 网关维持 `openapi.enabled=false` + `guard-mode=DISABLED` 且零文档路由（`404`）；认证壳与系统壳仅在 `application-dev.yml` 的 `EXT:OPENAPI_CFG` 围栏内为文档静态路径放行 `Same-Token`，业务端点 `/admin/**` 保持 `global-check` 零信任强检验 | [`CloudAuthExtOpenApiIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthExtOpenApiIntegrationTest.java)<br/>[`CloudSystemExtOpenApiIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtOpenApiIntegrationTest.java)<br/>[`CloudGatewayExtOpenApiContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtOpenApiContractTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离**：本模块仅依赖 `ateng-solid-common` 与 `ateng-boot-openapi`，**零数据库依赖、零持久化实体、零 Flyway 迁移、零菜单种子与零业务错误码**，严禁反向依赖 `ateng-solid-auth`、`ateng-solid-system`、`ateng-solid-security` 或任何启动宿主与 Cloud/Reactive 组件（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 18 守卫）。
- **双态同源与围栏可裁剪**：
  - 同时挂载于单体宿主 [`ateng-solid-bootstrap`](../ateng-solid-bootstrap/pom.xml) 与微服务认证壳 [`ateng-solid-cloud-auth`](../ateng-solid-cloud/ateng-solid-cloud-auth/pom.xml)、系统壳 [`ateng-solid-cloud-system`](../ateng-solid-cloud/ateng-solid-cloud-system/pom.xml)；
  - 通过 `EXT:OPENAPI_DEP`、`EXT:OPENAPI_CFG`、`EXT:OPENAPI_COMPOSE` 与前端 `EXT:OPENAPI_PROXY` 注释围栏纳入一键裁剪体系（如 `customize.sh --extensions none` 可整模块无痕剥离）。

---

## 2. 核心架构与双态守卫流转

```mermaid
flowchart TD
    ENV["应用启动 EnvironmentPostProcessor 阶段<br/>ExtOpenApiEnvironmentPostProcessor (早于底座)"] --> ISPROD{"是否激活 prod / production / prod-* ?"}

    ISPROD -->|"是"| CHECKPROD{"四开关任一为 true?<br/>ext.openapi / boot.openapi / springdoc.*"}
    CHECKPROD -->|"是"| FAILFAST["Fail-Fast 抛 IllegalStateException 阻断启动"]
    CHECKPROD -->|"全 false"| FORCEDISABLE["高优先级强置底座与原生 springdoc 关闭<br/>/swagger-ui/*, /v3/api-docs/* ➔ 404"]

    ISPROD -->|"否 (dev / test / local)"| CHECKEXT{"ateng.solid.ext.openapi.enabled == true ?"}
    CHECKEXT -->|"否 (默认)"| FORCEDISABLE
    CHECKEXT -->|"是"| ENABLE["注入 satoken-admin + auto-whitelist=true + GuardMode.NONE<br/>注册非空动态分组 (01-auth / 02-system / 03-extensions)"]

    ENABLE --> SHELL{"运行拓扑形态"}
    SHELL -->|"单体 bootstrap"| MONO["/admin/auth/info 返回 openapi 能力<br/>管理端超管显示同源 B1 内嵌页签 (/ext/openapi)"]
    SHELL -->|"Cloud 微服务三壳"| CLOUD["gateway (:28100) 文档路径 404 + 无 openapi 能力标记<br/>直连 :28101 (仅 01-auth) / :28102 (仅 02-system, 03-extensions)<br/>dev 文档静态路径豁免 Same-Token · /admin/** 仍强拦截"]
```

---

## 3. 核心能力实现（配置 · 调用 · 边界闭环）

### 3.1 单开关收敛联动与 `prod` 三重物理熔断

1. **五档分层配置基线（`EXT:OPENAPI_CFG` 围栏）**：

```yaml
# application.yml / application-local.example.yml / Nacos 模板（默认关闭）
ateng:
  solid:
    ext:
      # === EXT:OPENAPI_CFG:START ===
      openapi:
        enabled: ${SOLID_EXT_OPENAPI_ENABLED:false}
      # === EXT:OPENAPI_CFG:END ===
```

```yaml
# application-dev.yml（仅 dev 默认开启，保留 SOLID_EXT_OPENAPI_ENABLED 覆盖口）
ateng:
  solid:
    ext:
      # === EXT:OPENAPI_CFG:START ===
      openapi:
        enabled: ${SOLID_EXT_OPENAPI_ENABLED:true}
      # === EXT:OPENAPI_CFG:END ===
```

```yaml
# application-prod.yml（生产零占位符硬锁 false，并叠加 springdoc/knife4j/boot.openapi 物理锁）
ateng:
  boot:
    # === EXT:OPENAPI_CFG:START ===
    openapi:
      enabled: false
    # === EXT:OPENAPI_CFG:END ===
  solid:
    ext:
      # === EXT:OPENAPI_CFG:START ===
      openapi:
        enabled: false
      # === EXT:OPENAPI_CFG:END ===
```

2. **真实开关与阻断验证**：
   - 关闭态（`enabled=false`）：`ateng.boot.openapi.enabled`、`springdoc.api-docs.enabled`、`springdoc.swagger-ui.enabled`、`ateng.boot.satoken.openapi.enabled` 均被 `atengSolidExtOpenApiOverride` 强置为 `false`，访问 `GET /swagger-ui/index.html`、`GET /v3/api-docs`、`GET /docs` 返回 `404`；
   - 生产强开熔断：当激活 `prod`（含 `production`、`prod-cn`、`prod_k8s`）且任意上述开关解析为 `true` 时，`ExtOpenApiEnvironmentPostProcessor` 在 Spring 上下文创建前直接抛出 `IllegalStateException` 中止进程启动。
3. **边界与防御**：
   - 严禁在 `application-prod.yml` 使用 `${SOLID_EXT_OPENAPI_ENABLED:...}` 环境变量占位符；
   - 业务接口鉴权与文档展示静态端点完全解耦：文档开启时强制锁定 `ateng.boot.satoken.openapi.enabled=false`，防止底座旧版通用 `satoken` 拦截器覆盖项目自身的 `satoken-admin` 多账号登录体系。

### 3.2 非空动态三分组与 `satoken-admin` 自动对齐

1. **专属属性与自动对齐注入**：

```yaml
ateng:
  solid:
    ext:
      openapi:
        enabled: true
        title: 企业管理后台接口文档
        description: 管理端认证、系统管理与可插拔扩展接口契约（仅限开发与测试环境启用）
        version: v1
        hide-empty-groups: true
```

2. **分组输出与契约对齐**：
   - **单体无业务扩展开启时**：`GET /v3/api-docs/swagger-config` 仅呈现 `01-auth`（`01-认证中心`）与 `02-system`（`02-系统管理`），自动隐藏空的 `03-extensions` 与空白 `default` 分组；开启如 `ext-file` 或 `ext-notice` 时自动激活 `03-extensions`（`03-可插拔扩展`）；
   - **安全方案与头透传**：OpenAPI `components.securitySchemes` 自动装配 `satoken-admin` 请求头，并开启 `ateng.boot.openapi.headers.{tenant-id,trace-id}=true`；访问 `GET /v3/api-docs/swagger-config` 或 `GET /v3/api-docs/01-auth` 允许匿名读取以保障前端同源 B1 `<iframe />` 零二次口令渲染，而调试调用 `GET /admin/system/user/page` 未携带有效 `satoken-admin` 令牌时仍被业务拦截器返回 `Code = 401` 拒绝。
3. **边界与防御**：
   - `ExtOpenApiGroupedOpenApiPostProcessor` 在 `openApiProps.getGroups()` 非空时无条件让位，允许下游定制专属分组列表；
   - 非扩展业务模块即使未启用其他扩展也不会生成空白分组选项卡。

### 3.3 Cloud 双壳直连边界与 `dev` 静态白名单收敛

1. **Cloud 三壳 `dev` 与网关配置碎片**：

```yaml
# ateng-solid-cloud-auth 与 ateng-solid-cloud-system 的 application-dev.yml
ateng:
  boot:
    satoken:
      # === EXT:OPENAPI_CFG:START ===
      same-token:
        excludes:
          - /actuator/**
          - /error
          - /favicon.ico
          - /docs
          - /doc
          - /swagger-ui.html
          - /swagger-ui/**
          - /v3/api-docs/**
          - /webjars/**
          - /swagger-resources/**
      # === EXT:OPENAPI_CFG:END ===
```

```yaml
# ateng-solid-cloud-gateway 的 application.yml / application-prod.yml / deploy/nacos/ateng-solid-cloud-gateway.yaml
ateng:
  cloud:
    gateway:
      openapi:
        enabled: false
        guard-mode: DISABLED
```

2. **直连对比与双端联动结果**：
   - 直连认证壳 `:28101` 的 `GET /v3/api-docs/01-auth` 与直连系统壳 `:28102` 的 `GET /v3/api-docs/02-system` / `03-extensions` 在 `dev` 态无需网关 `SA-SAME-TOKEN` 即可浏览文档；
   - 直连认证壳或系统壳调用任何业务路径 `GET /admin/auth/info` 或 `GET /admin/system/user/page` 若缺失 `SA-SAME-TOKEN` 请求头，立即被 `SameTokenGlobalFilter` 拦截拒绝（`Code = 401`）；
   - 通过网关 `:28100` 登录后请求 `GET /admin/auth/info` 时，`AdminProfileVO.enabledExtensions` 因 `CloudExtensionCatalogProvider.isCloudMode() == true` 且扩展描述符 `isMonolithOnlyForFrontend() == true` 自动剔除 `"openapi"`；经网关访问 `/swagger-ui/index.html`、`/v3/api-docs`、`/docs` 恒返回 `404`。
3. **边界与防御**：
   - 在 `application-dev.yml` 声明 `ateng.boot.satoken.same-token.excludes` 时显式保留 `/actuator/**`、`/error` 与 `/favicon.ico`，防止覆盖底座 `SameTokenProperties` 初始白名单导致探针失效；
   - 严禁将任何文档路径写入网关路由表或 Nacos 模板，生产态与 Cloud 测试态均不开放 `Same-Token` 文档豁免。

---

## 4. 扩展点与非功能防线

- **能力声明 SPI**：[`ExtOpenApiAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/openapi/autoconfigure/ExtOpenApiAutoConfiguration.java) 注册 `SolidExtensionDescriptor`，其中 `getExtensionId() = "openapi"`、`exposeBeforeLogin() = false`（登录前零泄露）、`isMonolithOnlyForFrontend() = true`、`isTenantPackageGated() = false`。
- **端间与环境收敛**：
  - 单体开发态仅向具备 `super_admin` 角色的管理端会话开放同源 B1 `<iframe src="/swagger-ui/index.html">` 页签，Vite 代理通过 `EXT:OPENAPI_PROXY` 围栏转发文档资源，Nginx 生产配置零文档代理；
  - 全部 `application.yml`、Nacos 模板（`deploy/nacos/*.yaml`）及 `deploy/compose/.env.example` 保持默认关闭与零明文凭据。

---

## 5. 完整配置清单与关联文档

### 5.1 全量配置字典（`ateng.solid.ext.openapi.*`）

| 配置键 | 默认值 | 说明与边界约束 |
| :--- | :---: | :--- |
| `enabled` | `false` | 开发期接口文档扩展总开关（对应环境变量 `SOLID_EXT_OPENAPI_ENABLED`；`prod` 强制 `false`，仅 `dev` 默认 `true`） |
| `title` | `企业管理后台接口文档` | 文档主标题（纳入白标脱壳与多环境覆盖，映射至 `ateng.boot.openapi.title`） |
| `description` | `管理端认证、系统管理与可插拔扩展接口契约（仅限开发与测试环境启用）` | 文档说明摘要（映射至 `ateng.boot.openapi.description`） |
| `version` | `v1` | 接口文档逻辑版本号（映射至 `ateng.boot.openapi.version`） |
| `hide-empty-groups` | `true` | 是否按当前宿主已装配控制器包自动隐藏零接口的空白分组（未显式配置 `ateng.boot.openapi.groups` 时生效） |

### 5.2 关联文档与模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0012`](../docs/adr/0012-ext-openapi-b1-embed-and-prod-circuit-breaker.md)
- 单体本地敏感配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务本地共享配置模板：[`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- Nacos 配置模板：[`ateng-solid-cloud-auth.yaml`](../deploy/nacos/ateng-solid-cloud-auth.yaml) · [`ateng-solid-cloud-system.yaml`](../deploy/nacos/ateng-solid-cloud-system.yaml) · [`ateng-solid-cloud-gateway.yaml`](../deploy/nacos/ateng-solid-cloud-gateway.yaml)
- 服务端架构总览：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
