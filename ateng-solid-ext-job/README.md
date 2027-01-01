# ateng-solid-ext-job 分布式任务调度中心扩展模块

> 一句话定位：官方第 24 项可插拔扩展（扩展 ID `job`，路由前缀 `/admin/ext/job/**`，业务错误码段 `132000 ~ 132999`，独立双库 Flyway 模块 `ext_job` 顺位 `310` 仅写菜单种子，菜单确定性种子 `71000 ~ 71006` 全量 `platform_only = 0` 且受租户套餐门控 `isTenantPackageGated = true`），原生支持 **`embedded`（默认内嵌单进程，复用宿主数据源并直挂单 Jar 控制台）与 `remote`（外接独立 [`ateng-job-server`](https://github.com/atengk/ateng-job) + 零库远程执行器 + 同源 BFF 反代）双模式切换**，向单体与 Cloud 双态后端及双轨 PC 管理端提供高阶分布式任务调度、动态切片（`DynamicSharding`）、工作流 DAG 与实时 SSE 日志能力，并与 [`ateng-solid-ext-job-local`](../ateng-solid-ext-job-local/README.md) 长期独立并存、零横向耦合。

---

## 界面预览（外接独立服务端 vs 内嵌单进程双模式实拍）

> 基于 `1440×900` 桌面视口、浅色模式与多租户开启态实拍，两端（自研 `admin-web` 与 VBen `admin-web-vben`）通过统一同源入口 `/admin/ext/job/console/ateng-job/` 无缝切换双模式。

| 外接独立服务端 · 运行大盘（`mode=remote`） | 外接独立服务端 · 任务定义（`mode=remote`） |
| :---: | :---: |
| ![外接模式运行大盘](./assets/ext-job-remote-overview.webp) | ![外接模式任务定义](./assets/ext-job-remote-definitions.webp) |
| **内嵌单进程模式 · 运行大盘（`mode=embedded`）** | **内嵌单进程模式 · 任务定义（`mode=embedded`）** |
| ![内嵌模式运行大盘](./assets/ext-job-embedded-overview.webp) | ![内嵌模式任务定义](./assets/ext-job-embedded-definitions.webp) |

---

## 0. 对外契约、核心组件与端点全景速查

| 能力域 | 核心类 / 产物 | 端点 / SPI / 权限码 | 关键配置键 (`ateng.solid.ext.job.*`) | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 前端嵌入元数据与节点执行器摘要 | [`ExtJobMetaController`](./src/main/java/io/github/atengk/solid/ext/job/controller/ExtJobMetaController.java)<br/>[`ExtJobMetaVO`](./src/main/java/io/github/atengk/solid/ext/job/vo/ExtJobMetaVO.java) | `GET /admin/ext/job/meta`<br/>`@SaCheckPermission(value = "ext:job:read", type = "admin")` | `enabled`<br/>`worker-enabled`<br/>`worker-group`<br/>`worker-auth-mode`<br/>`console.{auth-header-name,auth-header-prefix,tenant-header-name}` | 返回 `Result<ExtJobMetaVO>`（同源控制台入口 `/admin/ext/job/console/ateng-job/`、认证/租户头名、多租户态、推荐初始调度域、`canSwitchTenant`、本节点 Worker 运行态、已授权限列表与允许工作组）；实时核验业务租户可用性与租户套餐授权（未开通抛 `132005`） | [`ExtJobEnvironmentAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/job/env/ExtJobEnvironmentAndGuardTest.java) |
| 受权控制台静态资源同源代理 | [`ExtJobConsoleProxyController`](./src/main/java/io/github/atengk/solid/ext/job/controller/ExtJobConsoleProxyController.java)<br/>[`ExtJobConsoleProxyService`](./src/main/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyService.java) | `@Anonymous` `GET`/`HEAD`<br/>`/admin/ext/job/console/ateng-job`<br/>`/admin/ext/job/console/ateng-job/`<br/>`/admin/ext/job/console/ateng-job/index.html`<br/>`/admin/ext/job/console/ateng-job/favicon.svg`<br/>`/admin/ext/job/console/ateng-job/embed-sdk.js`<br/>`/admin/ext/job/console/ateng-job/assets/**` | `console.upstream-url`<br/>`console.upstream-base-path`<br/>`console.connect-timeout`<br/>`console.request-timeout` | 仅放行 6 项只读白名单静态路径，拒绝非 `GET`/`HEAD`（`132009`）与路径穿越/非法编码（`132004`）；转发时注入 `X-Forwarded-Prefix: /admin/ext/job/console` 且**零身份头、零共享密钥**；仅改写落在同源代理前缀内的相对 `Location` 防开放重定向 | [`ExtJobConsoleProxyServiceTest`](./src/test/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyServiceTest.java)<br/>[`CloudGatewayExtJobContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtJobContractTest.java)<br/>[`CloudGatewayExtJobRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtJobRouteIntegrationTest.java) |
| 受权控制台控制面 API 与 SSE 零缓冲代理 | [`ExtJobConsoleProxyController`](./src/main/java/io/github/atengk/solid/ext/job/controller/ExtJobConsoleProxyController.java)<br/>[`ExtJobConsoleProxyService`](./src/main/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyService.java) | `@SaCheckLogin(type = "admin")`<br/>`GET`/`POST`/`PUT`/`PATCH`/`DELETE`<br/>`/admin/ext/job/console/ateng-job/api/v1/**`（含 `/executions/{id}/logs/stream` SSE） | `console.proxy-shared-secret-header`<br/>`console.proxy-shared-secret`<br/>`console.sse-read-timeout`<br/>`console.tenant-allowed-worker-groups`<br/>`console.platform-allowed-worker-groups` | 走纯 JDK 21 `HttpClient`（固定 HTTP/1.1 + 禁止自动重定向 + 2MB 请求体上限）；请求线程内同步完成租户、套餐与六项权限核验；剥离全部入站伪造头、令牌头及 `?tenantId=` 参数后注入权威 `X-Forwarded-*` 与 `X-Ateng-Job-Proxy-Secret`；SSE 路径按块 `flush()` 并追加 `X-Accel-Buffering: no` | [`ExtJobConsoleProxyServiceTest`](./src/test/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyServiceTest.java)<br/>[`CloudGatewayExtJobRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtJobRouteIntegrationTest.java) |
| 二维隔离裁决与六项权限映射 | [`ExtJobAccessResolver`](./src/main/java/io/github/atengk/solid/ext/job/support/ExtJobAccessResolver.java)<br/>[`ExtJobPermissionMapping`](./src/main/java/io/github/atengk/solid/ext/job/support/ExtJobPermissionMapping.java) | `ext:job:read` → `ateng-job:read`<br/>`ext:job:log:read` → `ateng-job:log:read`<br/>`ext:job:definition:write` → `ateng-job:definition:write`<br/>`ext:job:execution:trigger` → `ateng-job:execution:trigger`<br/>`ext:job:execution:cancel` → `ateng-job:execution:cancel`<br/>`ext:job:tenant:admin` → `ateng-job:tenant:admin` | `ateng.solid.tenant.enabled`<br/>`worker-group`<br/>`console.tenant-allowed-worker-groups`<br/>`console.platform-allowed-worker-groups` | 零 Servlet 依赖纯业务裁决；无任意 `ext:job:*` 权限抛 `132008`；普通租户锁定归属租户并剥离 `ateng-job:tenant:admin`（越权切换抛 `132006`）；平台管理员切换目标租户须经 `RemoteTenantService#isTenantAvailable` 核验（不可用抛 `132007`），并按 `#167` 动态组装最多 500 条 `X-Forwarded-Available-Tenants` | [`ExtJobConsoleProxyServiceTest`](./src/test/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyServiceTest.java) |
| 内嵌模式安全与多租户桥接 | [`ExtJobEmbeddedSecurityBridge`](./src/main/java/io/github/atengk/solid/ext/job/controller/ExtJobEmbeddedSecurityBridge.java)<br/>[`ExtJobMode`](./src/main/java/io/github/atengk/solid/ext/job/enums/ExtJobMode.java) | `AtengJobAuthProvider` (`solid-satoken`)<br/>`TenantScopeResolver`<br/>`SaTokenWhitelistProvider`（仅 6 项只读静态资源） | `mode=embedded`（默认）<br/>`scheduler-enabled`<br/>`ateng.solid.tenant.enabled` | 复用 `ExtJobAccessResolver` 与宿主 Sa-Token 会话，直挂上游 `ateng-job-spring-boot-starter` 与 `ateng-job-ui` 到 `/admin/ext/job/console/ateng-job`，零反向代理、零额外进程，与 `remote` 模式路由与前端体验 100% 一致 | [`ExtJobAutoConfigurationAndDemoTest`](./src/test/java/io/github/atengk/solid/ext/job/autoconfigure/ExtJobAutoConfigurationAndDemoTest.java) |
| 单开关前置环境收敛与生产守卫 | [`ExtJobEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/job/env/ExtJobEnvironmentPostProcessor.java)<br/>[`ExtJobAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/job/autoconfigure/ExtJobAutoConfiguration.java)<br/>[`ExtJobProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/job/guard/ExtJobProdFailFastGuard.java) | `SolidExtensionDescriptor` (`job`)<br/>`FlywayModuleRegistration` (`ext_job`, order `310`)<br/>`SmartInitializingSingleton` | `enabled`（默认 `false`）<br/>`mode`（`embedded`/`remote`）<br/>`scheduler-enabled`<br/>`server-urls`<br/>`worker-auth-mode`<br/>`demo-handlers-enabled` | 关闭态高优先级压制 `ateng.job.enabled=false` 且零 Bean 装配（`/admin/ext/job/**` 返回 `404`）；开启态硬锁 `ateng.job.http-job.enabled=false` 与 `ateng.job.mode` 互斥切换并低优先级桥接 `ateng.job.*`；`prod*` Profile 按模式校验安全基线 | [`ExtJobEnvironmentAndGuardTest`](./src/test/java/io/github/atengk/solid/ext/job/env/ExtJobEnvironmentAndGuardTest.java)<br/>[`ExtJobAutoConfigurationAndDemoTest`](./src/test/java/io/github/atengk/solid/ext/job/autoconfigure/ExtJobAutoConfigurationAndDemoTest.java) |
| 零副作用示范任务处理器（仅非生产按需开启） | [`SolidJobDemoEchoHandler`](./src/main/java/io/github/atengk/solid/ext/job/handler/SolidJobDemoEchoHandler.java)<br/>[`SolidJobDemoShardingHandler`](./src/main/java/io/github/atengk/solid/ext/job/handler/SolidJobDemoShardingHandler.java)<br/>[`SolidJobDemoShowcaseHandlers`](./src/main/java/io/github/atengk/solid/ext/job/handler/SolidJobDemoShowcaseHandlers.java) | `@AtengJob("solid.demo.echo")`<br/>`DynamicSharding` (`solid.demo.sharding`)<br/>`@AtengJob("solid.demo.heartbeat.health")`（CRON 每 5 分）<br/>`@AtengJob("solid.demo.stream.progress")`（固定延迟流式日志）<br/>`@AtengJob("solid.demo.retry.reconcile")`（CRON 对账重试） | `demo-handlers-enabled`（默认 `false`，`prod*` 禁止为 `true`） | 启动即自动注册 5 项强类型 DTO 示范处理器与定时定义（含健康巡检、SSE 实时进度与协作取消、失败退避重试与动态切片），供本地与远端联调展示，零外部写副作用 | [`ExtJobAutoConfigurationAndDemoTest`](./src/test/java/io/github/atengk/solid/ext/job/autoconfigure/ExtJobAutoConfigurationAndDemoTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离与零业务表 Flyway（ArchUnit 规则 48）**：本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api`、上游 `ateng-job` 双模式组件（`ateng-job-spring-boot-starter` + `ateng-job-ui` 与 `ateng-job-worker-spring-boot-starter`，同类路径由 `ateng.job.mode=embedded|remote` 原生互斥激活）及必需的 `ateng-boot-{web,satoken,flyway}`，**严禁引入** `ateng-boot-mybatis-plus`、`mybatis-plus`、其他任何 `ext-*` 模块、`ateng-solid-{system,auth,security}` 实现包以及 Cloud/Dubbo/Reactive 依赖，且非 `controller` 包严禁依赖 `jakarta.servlet`（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 48 硬守卫）。
  - `mode=embedded`（默认）：由上游内嵌调度引擎自动维护自身 `ateng_job_*` 表，宿主 Flyway `ext_job` 仍仅写入 `sys_menu` 种子；
  - `mode=remote`：宿主侧彻底零调度库表，仅运行零库远程 Pull 执行器与同源受权 BFF 反代。
- **与 `ext-job-local` 长期并存**：`ateng-solid-ext-job-local` 继续承担 `ateng-boot-job-local` 底座试金石与平台轻量定时任务职责；`ext-job` 独立服务于需要外置分布式调度中心的高阶业务场景，两者菜单（`53000` vs `71000`）、错误码（`114xxx` vs `132xxx`）、路由（`/admin/ext/job-local/**` vs `/admin/ext/job/**`）与裁剪清单完全正交，且既有业务扩展内的 `@Scheduled` 维护任务保持不动。
- **双态同源装配**：通过 `<!-- === EXT:JOB_DEP:START/END === -->` 围栏同源装入单体壳 `ateng-solid-bootstrap` 与微服务业务壳 `ateng-solid-cloud-system`（不入 `cloud-auth`）；Cloud 边缘网关 `ateng-solid-cloud-gateway` 与 Nacos 模板配置双路由（`solid-ext-job-stream` `-10` / `1800000ms` 与 `solid-ext-job` `0` / `60000ms`）、6 项静态入口 `anonymous-only-paths`（零 `/api/**` 白名单）及 `crypto`/`sign` 排除 `/admin/ext/job/console/**`。

---

## 2. 核心架构与双模式运行流转

```mermaid
flowchart LR
    subgraph AdminFE["双轨 PC 管理端（28000 / 28001）"]
        VUE["自研 admin-web<br/>(@atengk/job-embed)"]
        VBEN["生态版 admin-web-vben<br/>(同源动态加载 embed-sdk.js)"]
    end

    subgraph SolidHost["ateng-solid-server（bootstrap / cloud-gateway -> cloud-system）"]
        GW["边缘网关 / MVC 安全拦截<br/>6 项静态匿名 · /api/v1/** 强验 satoken-admin"]
        EMB["embedded 模式（默认）<br/>ExtJobEmbeddedSecurityBridge<br/>直挂单 Jar 控制台 + 复用宿主库（零反代）"]
        BFF["remote 模式<br/>ExtJobConsoleProxyController & Service<br/>租户/套餐/六项权限核验 · 零缓冲 SSE"]
        WORKER["remote 模式<br/>ateng-job-worker-spring-boot-starter<br/>零库远程 Pull 执行器 (workerGroup=solid-server)"]
    end

    subgraph External["外置独立调度中心（仅 remote 模式，不随 Compose 捆绑）"]
        JOB_SRV["ateng-job-server<br/>TRUSTED_HEADER(_OR_ACCESS_TOKEN) + HMAC_SHA256"]
    end

    VUE & VBEN -->|"1. GET /admin/ext/job/meta"| GW
    VUE & VBEN -->|"2. 同源 iframe /api/v1/** (satoken-admin + X-Ateng-Job-Tenant)"| GW
    GW -->|"mode=embedded"| EMB
    GW -->|"mode=remote"| BFF
    BFF -->|"X-Forwarded-* + X-Ateng-Job-Proxy-Secret"| JOB_SRV
    WORKER <-->|"出站 HTTP 长轮询 /internal/worker/* (HMAC_SHA256)"| JOB_SRV
```

---

## 3. 核心能力实现（配置 · 调用 · 边界闭环）

### 3.1 单开关前置收敛、零业务表 Flyway 与菜单种子

- **配置片段（`application.yml` / `application-local.yml`）**：

```yaml
ateng:
  solid:
    ext:
      job:
        enabled: ${SOLID_EXT_JOB_ENABLED:false}
        # 运行模式：embedded（默认，复用宿主数据源并直挂单 Jar 控制台）| remote（外接独立 ateng-job-server）
        mode: ${SOLID_EXT_JOB_MODE:embedded}
        # 仅 embedded 模式生效：是否在本节点启动嵌入式调度器角色
        scheduler-enabled: ${SOLID_EXT_JOB_SCHEDULER_ENABLED:true}
        # 以下配置项仅在 mode=remote 时使用
        server-urls:
          - ${SOLID_EXT_JOB_SERVER_URLS:}
        worker-group: ${SOLID_EXT_JOB_WORKER_GROUP:solid-server}
        worker-enabled: ${SOLID_EXT_JOB_WORKER_ENABLED:true}
        worker-auth-mode: ${SOLID_EXT_JOB_WORKER_AUTH_MODE:HMAC_SHA256}
        worker-hmac-secret: ${SOLID_EXT_JOB_WORKER_HMAC_SECRET:}
        demo-handlers-enabled: ${SOLID_EXT_JOB_DEMO_HANDLERS_ENABLED:false}
        console:
          upstream-url: ${SOLID_EXT_JOB_CONSOLE_UPSTREAM_URL:}
          upstream-base-path: ${SOLID_EXT_JOB_CONSOLE_UPSTREAM_BASE_PATH:/ateng-job}
          proxy-shared-secret: ${SOLID_EXT_JOB_CONSOLE_PROXY_SECRET:}
```

- **真实行为与双库 Flyway 脚本**：
  - 未开启 `ateng.solid.ext.job.enabled=true` 时，[`ExtJobEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/job/env/ExtJobEnvironmentPostProcessor.java) 高优先级写入 `ateng.job.enabled=false`，避免拉起长轮询线程；开启时高优先级锁死 `ateng.job.http-job.enabled=false`（禁止持有业务库与密钥的业务节点直接承载无代码出网 `HttpJob`），并以低优先级桥接 `ateng.job.*` 参数（允许运维按需显式调优底层参数）。
  - 独立双库 Flyway `ext_job`（顺位 `310`，历史表 `flyway_schema_history_ext_job`）仅包含幂等菜单种子脚本 [`mysql/V1.0.0__ext_job_init.sql`](./src/main/resources/db/migration/ext_job/mysql/V1.0.0__ext_job_init.sql) 与 [`postgresql/V1.0.0__ext_job_init.sql`](./src/main/resources/db/migration/ext_job/postgresql/V1.0.0__ext_job_init.sql)，写入 1 条 `C` 菜单与 6 条 `F` 按钮权限（全部 `platform_only = 0` 进入租户套餐门控）：
    - `71000`：任务调度中心（`parent_id = 2000`，`/ext/job`，视图 `ext/job/index`，`keep_alive = 1`）
    - `71001`：`ext:job:read` · `71002`：`ext:job:log:read` · `71003`：`ext:job:definition:write` · `71004`：`ext:job:execution:trigger` · `71005`：`ext:job:execution:cancel` · `71006`：`ext:job:tenant:admin`

### 3.2 同源受权控制台 BFF 反向代理与零缓冲 SSE

- **元数据响应示例（`GET /admin/ext/job/meta`）**：

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "mode": "remote",
    "consoleUrl": "/admin/ext/job/console/ateng-job/",
    "authHeaderName": "satoken-admin",
    "authHeaderPrefix": "",
    "tenantHeaderName": "X-Ateng-Job-Tenant",
    "multiTenantEnabled": true,
    "initialTenantScope": "0",
    "canSwitchTenant": true,
    "workerEnabled": true,
    "workerGroup": "solid-server",
    "workerRunning": true,
    "workerAuthMode": "HMAC_SHA256",
    "upstreamConfigured": true,
    "grantedPermissions": [
      "ext:job:read",
      "ext:job:log:read",
      "ext:job:definition:write",
      "ext:job:execution:trigger",
      "ext:job:execution:cancel",
      "ext:job:tenant:admin"
    ],
    "allowedWorkerGroups": []
  },
  "success": true
}
```
> 注：`mode=embedded`（默认内嵌单进程模式）下，`mode` 为 `"embedded"`、`workerAuthMode` 为 `"EMBEDDED"`、`upstreamConfigured` 恒为 `true`。

- **安全与流式边界防御**：
  - **路径与请求体守卫**：[`ExtJobConsoleProxyService`](./src/main/java/io/github/atengk/solid/ext/job/service/ExtJobConsoleProxyService.java) 严禁 `..`、`\`、`//`、`%2e`/`%2f`/`%5c`/`%00` 与控制字符（违规抛 `132004`）；单次 API 请求体上限 `2 MiB`；上游 `3xx` 重定向 `Location` 仅允许改写落在 `/admin/ext/job/console/ateng-job` 内的相对路径。
  - **头白名单与防伪造清洗**：所有转发均走安全请求头白名单，彻底剥离客户端入站 `X-Forwarded-*`、`X-Ateng-Job-Proxy-Secret`、`Authorization`、`Cookie`、`satoken-admin`、`X-Tenant-Id` 与 `X-Ateng-Job-Tenant`，并剔除查询串中的 `tenantId` 参数；响应头白名单剔除 `Set-Cookie` 与 hop-by-hop 头。
  - **SSE 零缓冲直通**：识别 `/api/v1/executions/{id}/logs/stream` 或上游 `Content-Type: text/event-stream` 时切换 `sse-read-timeout`（默认 `30m`），控制器按块 `flush()` 并追加 `X-Accel-Buffering: no` 与 `Cache-Control: no-cache, no-store, no-transform`；配合网关 `solid-ext-job-stream`（`order: -10`）、Vite `proxy` 与 Nginx 嵌套 SSE `location`（`proxy_buffering off`）实现端到端实时推送。

### 3.3 二维数据域隔离（`TenantScope × WorkerGroup`）

- **单租户模式（`ateng.solid.tenant.enabled=false`）**：固定映射为上游 `default` 域，剥离 `ateng-job:tenant:admin`，拒绝任意跨租户切换请求（`132006`）。
- **多租户模式（`ateng.solid.tenant.enabled=true`）**：
  - **普通业务租户（`ownerTenantId != 0`）**：每次请求实时校验 `RemoteTenantService#isTenantAvailable` 与 `RemoteExtensionService#resolveTenantGrantedExtensions`（未开通 `job` 扩展抛 `132005`）；强制锁定 `X-Forwarded-Tenant = "<ownerTenantId>"`、剥离 `ateng-job:tenant:admin` 且拒绝任何跨租户切换（`132006`）；`X-Forwarded-Worker-Groups` 锁定为 `console.tenant-allowed-worker-groups`（留空则收敛为宿主自身 `worker-group`）。
  - **平台租户（`ownerTenantId == 0`）**：具备 `ext:job:tenant:admin`（或 `super_admin` `*:*:*`）时允许通过 `X-Ateng-Job-Tenant` 切换至 `"0"`、`"global"` 或经 `RemoteTenantService#isTenantAvailable` 核验可用的业务租户（不可用抛 `132007`），并经 `X-Forwarded-Available-Tenants` 动态透传最多 `500` 条有效租户列表（对齐上游 `#167`）；工作组白名单由 `console.platform-allowed-worker-groups` 控制（留空表示不限）。

### 3.4 生产环境双模式 Fail-Fast 守卫与业务编写示例

- **生产守卫（[`ExtJobProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/job/guard/ExtJobProdFailFastGuard.java)）**：在 `prod` / `production` / `prod-*` / `prod_*` Profile 下启用 `ext-job` 时，按运行模式执行启动期校验，任一违规即抛出 `IllegalStateException` 阻断启动：
  1. **双模式通用**：严禁 `demo-handlers-enabled = true`；
  2. **仅 `remote` 模式**：`server-urls` 必须非空且全部为合法 `http(s)://` 地址（若配置 `console.upstream-url` 同样强校验）；
  3. **仅 `remote` 模式**：严禁 `worker-auth-mode = NONE`，`HMAC_SHA256` 密钥或 `STATIC_TOKEN` 令牌长度须 `>= 16`；
  4. **仅 `remote` 模式**：`console.proxy-shared-secret` 必须非空且长度 `>= 16`（`embedded` 模式复用宿主数据源与进程内 Sa-Token 鉴权桥接，不要求配置外置地址与远程密钥）。
- **业务处理器声明示例**：

```java
@Component
public class OrderSettlementJobHandler {

    @AtengJob(value = "biz.order.settlement", description = "订单日终对账结算")
    public String execute(JobContext context, SettlementParams params) {
        context.info("开始执行日终对账: tenant={}, bizDate={}", context.tenantId(), params.bizDate());
        return "settled";
    }

    public record SettlementParams(String bizDate) {}
}
```

---

## 4. 扩展点、非功能防线与上游协同边界

- **标准扩展注册 SPI**：
  - `SolidExtensionDescriptor`：`extensionId = "job"`、`exposeBeforeLogin = false`、`isMonolithOnlyForFrontend = false`、`isTenantPackageGated = true`。
  - `FlywayModuleRegistration`：`moduleName = "ext_job"`、`historyTable = "flyway_schema_history_ext_job"`、Order `310`（`DEFAULT_MODULE_ORDER + 210`）。
- **XSS 与网关排除范围**：单体 `bootstrap` 与 Cloud `cloud-system` 在 `ateng.boot.web.xss.exclude-urls` 中排除 `/admin/ext/job/console/**`（避免误伤 `WorkflowDag` 条件表达式 `>=`/`<` 与 CEL 语法），网关 `crypto`/`sign` 同样排除 `/admin/ext/job/console/**`，但管理端 `/admin/ext/job/console/ateng-job/api/v1/**` 仍 100% 受 `SaTokenGatewayFilter` 与 `SA-SAME-TOKEN` 保护。
- **操作审计脱敏**：三壳 `ateng.boot.log.operate-log.default-exclude-params` 追加 `workerHmacSecret`、`workerStaticToken`、`proxySharedSecret` 等敏感键名；`SolidExtJobProperties#toString()` 仅输出布尔存在标记，零明文回显。
- **上游 `ateng-job` 协同与锁版状态**：
  - 集成期提报的 8 项上游工单均已合入 [`atengk/ateng-job`](https://github.com/atengk/ateng-job) 正式版 **`v1.0.0`** 并完成实机联调与全量单测验真：[`#165`](https://github.com/atengk/ateng-job/issues/165)（宿主 `Long -> String` 编解码隔离）、[`#166`](https://github.com/atengk/ateng-job/issues/166)（自定义认证/租户头名）、[`#167`](https://github.com/atengk/ateng-job/issues/167)（动态 `X-Forwarded-Available-Tenants`）、[`#168`](https://github.com/atengk/ateng-job/issues/168)（`TRUSTED_HEADER_OR_ACCESS_TOKEN` 复合鉴权）、[`#170`](https://github.com/atengk/ateng-job/issues/170)（Spring Boot `3.3.x` 组合条件装配兼容）、[`#171`](https://github.com/atengk/ateng-job/issues/171)（远程执行器冷启动断网容错与后台自动补报）、[`#173`](https://github.com/atengk/ateng-job/issues/173)（双 Starter 同类路径通过 `ateng.job.mode` 原生切换 `embedded`/`remote`）与 [`#175`](https://github.com/atengk/ateng-job/issues/175)（紧凑密度模式下左侧品牌头与右侧页头底线像素级对齐）。
  - 后端已锁定 Maven Central 正式版 `io.github.atengk:ateng-job-bom:1.0.0`，自研前端已锁定 npm 正式版 `@atengk/job-embed@^1.0.0`，完全满足 `ADR-0004` 主干锁版门禁。

---

## 5. 完整配置清单与错误码附录

### 5.1 全量配置字典（`ateng.solid.ext.job.*`）

| 配置键 | 默认值 | 对应环境变量 | 说明与校验边界 |
| :--- | :--- | :--- | :--- |
| `ateng.solid.ext.job.enabled` | `false` | `SOLID_EXT_JOB_ENABLED` | 扩展唯一主开关（关闭时零 Bean、零线程、`/admin/ext/job/**` 返回 `404`） |
| `ateng.solid.ext.job.mode` | `embedded` | `SOLID_EXT_JOB_MODE` | 运行模式：`embedded`（默认，复用宿主数据源并直挂单 Jar 控制台）或 `remote`（外接独立 `ateng-job-server` + BFF 反代） |
| `ateng.solid.ext.job.scheduler-enabled` | `true` | `SOLID_EXT_JOB_SCHEDULER_ENABLED` | 仅 `embedded` 模式生效：是否在本节点启动嵌入式调度器角色 |
| `ateng.solid.ext.job.server-urls` | `[]` | `SOLID_EXT_JOB_SERVER_URLS` | 仅 `remote` 模式使用：外置 `ateng-job-server` 地址列表（支持 YAML 列表或逗号分隔串；`remote` + `prod*` 必填） |
| `ateng.solid.ext.job.node-id` | `""` | `SOLID_EXT_JOB_NODE_ID` | 可选远程执行器节点标识（留空由上游自动生成） |
| `ateng.solid.ext.job.worker-group` | `solid-server` | `SOLID_EXT_JOB_WORKER_GROUP` | 宿主远程执行器注册工作组名称 |
| `ateng.solid.ext.job.worker-enabled` | `true` | `SOLID_EXT_JOB_WORKER_ENABLED` | 是否在本进程启动远程 Pull 执行器（`false` 时退化为纯远程客户端 + BFF 代理） |
| `ateng.solid.ext.job.worker-auth-mode` | `HMAC_SHA256` | `SOLID_EXT_JOB_WORKER_AUTH_MODE` | 机器鉴权模式（`HMAC_SHA256` / `STATIC_TOKEN` / `NONE`；`prod*` 禁止 `NONE`） |
| `ateng.solid.ext.job.worker-hmac-secret` | `""` | `SOLID_EXT_JOB_WORKER_HMAC_SECRET` | `HMAC_SHA256` 机器签名密钥（`prod*` 长度须 `>= 16`） |
| `ateng.solid.ext.job.worker-static-token` | `""` | `SOLID_EXT_JOB_WORKER_STATIC_TOKEN` | `STATIC_TOKEN` 机器令牌（`prod*` 长度须 `>= 16`） |
| `ateng.solid.ext.job.demo-handlers-enabled` | `false` | `SOLID_EXT_JOB_DEMO_HANDLERS_ENABLED` | 是否注册内置演示处理器 `solid.demo.echo` / `solid.demo.sharding`（`prod*` 禁开） |
| `ateng.solid.ext.job.console.upstream-url` | `""` | `SOLID_EXT_JOB_CONSOLE_UPSTREAM_URL` | 可选控制台独立上游基址覆盖（留空复用 `server-urls` 首项） |
| `ateng.solid.ext.job.console.upstream-base-path` | `/ateng-job` | `SOLID_EXT_JOB_CONSOLE_UPSTREAM_BASE_PATH` | 外置控制台根路径（需与 `ateng-job-server` `ATENG_JOB_CONSOLE_BASE_PATH` 对齐） |
| `ateng.solid.ext.job.console.proxy-shared-secret-header` | `X-Ateng-Job-Proxy-Secret` | — | 上游可信代理共享密钥请求头名 |
| `ateng.solid.ext.job.console.proxy-shared-secret` | `""` | `SOLID_EXT_JOB_CONSOLE_PROXY_SECRET` | 上游 `TRUSTED_HEADER` 代理共享密钥（`prod*` 必填且长度 `>= 16`） |
| `ateng.solid.ext.job.console.tenant-header-name` | `X-Ateng-Job-Tenant` | — | 前端控制台发往宿主 BFF 的独立调度租户头名 |
| `ateng.solid.ext.job.console.auth-header-name` | `satoken-admin` | — | 前端控制台发往宿主网关的认证头名 |
| `ateng.solid.ext.job.console.auth-header-prefix` | `""` | — | 前端控制台认证头值前缀（裸令牌默认空串） |
| `ateng.solid.ext.job.console.connect-timeout` | `5s` | — | BFF 连接外置调度中心的 TCP 超时 |
| `ateng.solid.ext.job.console.request-timeout` | `30s` | — | BFF 转发普通静态资源与控制面 REST 的读取超时 |
| `ateng.solid.ext.job.console.sse-read-timeout` | `30m` | — | BFF 转发实时 SSE 日志流的读取超时 |
| `ateng.solid.ext.job.console.tenant-allowed-worker-groups` | `[]` | — | 普通业务租户允许观测与操作的工作组白名单（留空默认锁定为宿主 `worker-group`） |
| `ateng.solid.ext.job.console.platform-allowed-worker-groups` | `[]` | — | 平台管理员允许观测与操作的工作组白名单（留空表示不限制） |

### 5.2 业务错误码附录（`132001 ~ 132010`）

| 枚举常量 | 错误码 | 默认中文提示 |
| :--- | :---: | :--- |
| `UPSTREAM_NOT_CONFIGURED` | `132001` | 未配置外置任务调度中心服务地址 |
| `UPSTREAM_UNAVAILABLE` | `132002` | 外置任务调度中心暂不可用，请稍后重试 |
| `UPSTREAM_TIMEOUT` | `132003` | 访问外置任务调度中心超时 |
| `INVALID_PROXY_PATH` | `132004` | 非法的调度控制台代理路径 |
| `TENANT_PACKAGE_NOT_GRANTED` | `132005` | 当前租户未开通任务调度中心扩展权限 |
| `TENANT_SCOPE_FORBIDDEN` | `132006` | 无权访问目标调度租户域 |
| `TARGET_TENANT_UNAVAILABLE` | `132007` | 目标调度租户不存在、已停用或已过期 |
| `PERMISSION_DENIED` | `132008` | 缺少访问任务调度中心的必要操作权限 |
| `METHOD_NOT_ALLOWED` | `132009` | 调度控制台静态资源仅支持只读请求 |
| `PROXY_CONFIG_INVALID` | `132010` | 任务调度控制台代理配置不合法 |

### 5.3 关联文档与配置模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0033`](../docs/adr/0033-ext-job-external-server-bff-proxy-and-worker-architecture.md)
- 单体本地配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务本地共享模板：[`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- Cloud Nacos 模板：[`ateng-solid-cloud-system.yaml`](../deploy/nacos/ateng-solid-cloud-system.yaml) · [`ateng-solid-cloud-gateway.yaml`](../deploy/nacos/ateng-solid-cloud-gateway.yaml) · [`gateway-routes.json`](../deploy/nacos/gateway-routes.json)
- 服务端架构总览：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
