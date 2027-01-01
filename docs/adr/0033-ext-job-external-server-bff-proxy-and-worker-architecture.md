# ADR-0033: 分布式任务调度扩展 (`ext-job`) 双模式引擎切换（内嵌/外置）、零库远程执行器与受权控制台 BFF 代理架构决策

- **状态**：`Accepted`
- **日期**：`2027-01-01`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-job`、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,system}`、`ateng-solid-admin-web`、`ateng-solid-admin-web-vben`、`deploy/compose`、`scripts/customize`、`e2e/`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与裁剪体系）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [根仓 ADR-0011（双驱动 E2E 结合测试）](../../../docs/adr/0011-workspace-dual-driven-e2e-testing.md) · [后端 ADR-0014（轻量本地定时任务 `ext-job-local`）](./0014-ext-job-local-whitelist-and-sync-architecture.md) · [`ateng-solid-ext-job/CONTEXT.md`](../../ateng-solid-ext-job/CONTEXT.md) · [`contracts.md`](../../../docs/agents/contracts.md)
- **关联上游 `ateng-job` 协同工单**：全部 8 项均已随 [`atengk/ateng-job`](https://github.com/atengk/ateng-job) **`v1.0.0`** 正式版发布并完成锁版验真——[`#165`](https://github.com/atengk/ateng-job/issues/165)（宿主全局 `Long -> String` 序列化隔离）· [`#166`](https://github.com/atengk/ateng-job/issues/166)（`@atengk/job-embed` 与控制台自定义认证头及租户头名）· [`#167`](https://github.com/atengk/ateng-job/issues/167)（独立服务端 `X-Forwarded-Available-Tenants` 动态租户清单）· [`#168`](https://github.com/atengk/ateng-job/issues/168)（独立服务端 `TRUSTED_HEADER` 与 `ACCESS_TOKEN` 复合鉴权）· [`#170`](https://github.com/atengk/ateng-job/issues/170)（Spring Boot `3.3.x` 组合条件注解兼容修复）· [`#171`](https://github.com/atengk/ateng-job/issues/171)（远程执行器冷启动断网容错降级与后台自动补报）· [`#173`](https://github.com/atengk/ateng-job/issues/173)（双 Starter 同类路径通过 `ateng.job.mode=auto|embedded|remote` 原生互斥切换）· [`#175`](https://github.com/atengk/ateng-job/issues/175)（紧凑密度模式 `--console-header-height` 统一，消除侧栏品牌头与顶栏底线错位）

---

## 1. 背景与难以逆转的约束

`ateng-solid` 已在 Wave 2 落地平台级轻量定时任务扩展 [`ateng-solid-ext-job-local`](../../ateng-solid-ext-job-local/CONTEXT.md)（承载 `ateng-boot-job-local` 底座试金石职责，仅限平台运维），但企业级业务仍需要动态切片批处理（`DynamicSharding`）、多任务工作流 DAG 编排、排除日历、版本修订回滚与跨执行实时 SSE 日志终端等高阶调度能力。独立开源任务调度平台 [`ateng-job`](https://github.com/atengk/ateng-job)（`v0.3.0`）已发布 Maven Central 制品、独立服务端 `ateng-job-server` 与免登嵌入 SDK `@atengk/job-embed`，但在与 `ateng-solid` 全栈（单体 + Cloud 三壳 + 双轨管理端 + 行级多租户）集成时面临五项一旦定型便难以逆转的架构张力：

1. **与存量 `ext-job-local` 及既有 `@Scheduled` 扩展的边界**：直接移除 `ext-job-local` 会破坏 `ateng-boot-job-local` 底座试金石与既有回归套件；而将其他 10 个业务扩展内的 `@Scheduled` 维护任务迁移至新调度扩展会破坏 `ADR-0005` 扩展间 `requiresExtensions: []` 零横向耦合铁律。
2. **嵌入式同库装配 vs 外置独立调度中心**：嵌入式 `ateng-job-spring-boot-starter` 会向 `ateng-solid` 业务库写入 12 张 `ateng_job_*` 表并将调度轮询/控制台压力耦合在业务进程内；而外置独立 `ateng-job-server` 配合零库远程执行器 `ateng-job-worker-spring-boot-starter` 可在业务库零新增业务表前提下承载重型调度、外置 Redis 唤醒、S3/Loki/ES/ClickHouse 日志与 `cel-java` 沙箱，但由此引出外置中心与宿主 Sa-Token/多租户 RBAC 如何安全桥接的核心难题。
3. **外置调度中心与宿主多租户 RBAC 的硬隔离边界**：开放给多租户（`isTenantPackageGated = true`）后，绝不允许浏览器直连外部 `ateng-job-server` 持有静态高权令牌或自行伪造租户头；同时 `ateng-job-server v0.3.0` 托管 `AccessTokenRecord` 不含 `tenantId` 绑定，无法以浏览器直连 `ajk_` 令牌实现多租户硬隔离。
4. **边缘网关 `satoken-admin` / `X-Tenant-Id` `BIGINT` 守卫与控制台默认请求头冲突**：`ateng-solid-cloud-gateway` 与 `ateng-solid-security` 统一校验 `satoken-admin` 请求头，并强制将 `X-Tenant-Id` 按数字 `BIGINT` 校验（非数字返回 `400` / `100002`）且剥离未认证 `/admin/**` 请求的 `X-Tenant-Id`；而 `ateng-job-console v0.3.0` 默认发送 `Authorization: Bearer` 与可能携带 `"default"`/`"global"` 字符串值的 `X-Tenant-Id`，若不解耦将导致网关鉴权绕过洞或非数字租户头拦截。
5. **宿主全局 `Long -> String` 序列化污染**：`ateng-solid-server` 按雪花主键规范开启 `ateng.boot.web.long-to-string: true`，而 `ateng-job-worker-spring-boot-starter v0.3.0` 直接复用宿主全局 `ObjectMapper` 构造 `JobJsonCodec`，会污染跨库协议与 `TriggerConfig` 数值字段（已登记上游缺陷 [`atengk/ateng-job#165`](https://github.com/atengk/ateng-job/issues/165)）。

---

## 2. 核心架构决策

### 2.1 独立官方扩展并存与零业务表配额边界

- **决策**：
  1. **新建独立单模块扩展 `ateng-solid-ext-job`**（扩展 ID **`job`**、根包 `io.github.atengk.solid.ext.job..`、配置前缀 `ateng.solid.ext.job.*`、路由前缀 `/admin/ext/job/**`、权限前缀 `ext:job:*`），遵循 `ADR-0005` 默认 `enabled=false` Opt-in，与 `ateng-solid-ext-job-local` 长期并存、互不依赖（`ExtensionMenuMatcher` 按精确段提取 `/ext/<id>`，`"job"` 与 `"job-local"` 零冲突）。
  2. **全局配额分配**：菜单确定性种子 **`71000 ~ 71999`**（全部 `platform_only = 0` 进入租户套餐门控，主菜单名「任务调度中心」与 `ext-job-local`「定时任务」区隔）、业务错误码 **`132000 ~ 132999`**、独立双库 Flyway `ext_job`（顺位 **`310`**，**仅幂等写入 `sys_menu` 种子，零新增业务表**）。
  3. **既有扩展零耦合**：既有 10 个业务扩展中的 `@Scheduled` 内部维护任务全部保持不动；`ext-job` 自身仅提供受 `ateng.solid.ext.job.demo-handlers-enabled`（默认 `false`）控制的零副作用示范处理器（常规带 DTO 参数 `@AtengJob` 与轻量 `DynamicSharding` 示例），供本地联调与自动化验证。

### 2.2 双模式引擎原生互斥（`embedded` 默认内嵌 / `remote` 外接独立服务端）与同源双装配

- **决策**：
  1. **双 Starter 同类路径原生互斥（协同 `#173`）**：`ateng-solid-ext-job` 统一通过 `io.github.atengk:ateng-job-bom:1.0.0` 同时引入 `ateng-job-spring-boot-starter`、`ateng-job-ui` 与 `ateng-job-worker-spring-boot-starter`，同源挂入 `ateng-solid-bootstrap`（单体壳）与 `ateng-solid-cloud-system`（Cloud 业务壳，不入 `cloud-auth`），由 `ateng.solid.ext.job.mode`（环境变量 `SOLID_EXT_JOB_MODE`）在启动前经 `ExtJobEnvironmentPostProcessor` 高优先级写入 `ateng.job.mode` 驱动上游双 Starter 严格互斥装配：
     - **`embedded` 模式（默认，开箱即用零额外进程）**：激活嵌入式调度引擎（受 `ateng.solid.ext.job.scheduler-enabled` / `SOLID_EXT_JOB_SCHEDULER_ENABLED` 控制是否本节点参选调度器）与单 Jar `ateng-job-ui`，复用到宿主数据源并自动将控制面直挂至 `/admin/ext/job/console/ateng-job`，通过进程内 `ExtJobEmbeddedSecurityBridge`（实现 `AtengJobAuthProvider` 与 `TenantScopeResolver`，复用 `ExtJobAccessResolver` 与宿主 Sa-Token 会话）与 `SaTokenWhitelistProvider`（仅 6 项只读静态入口）实现零反向代理、零额外进程的完整多租户受权调度体验；
     - **`remote` 模式（高阶集群隔离部署）**：激活零库远程执行器 `ateng-job-worker-spring-boot-starter`（纯 JDK HTTP 单向出站长轮询 + `HMAC_SHA256` 机器鉴权对接外置 `ateng-job-server`）与 `ExtJobConsoleProxyController`/`Service` 同源 BFF 反代，宿主业务库零新增调度表且弹性隔离重型调度、Redis 唤醒与外部日志存储。
     - 两种模式对外暴露完全一致的前端入口 `/admin/ext/job/console/ateng-job/` 与 `GET /admin/ext/job/meta`（携带 `mode` 字段供顶栏模式徽标展示），管理端零改动无缝切换。
  2. **单开关零开销退让与业务出网安全**：`ExtJobEnvironmentPostProcessor` 监听唯一主开关 `ateng.solid.ext.job.enabled`，未显式开启时强制 `ateng.job.enabled=false` 彻底阻断双 Starter 自动装配、长轮询线程与调度轮询；开启后始终高优先级锁死业务进程内 `ateng.job.http-job.enabled=false`（禁止高敏业务节点直接承载无代码出网 `HttpJob`，需用时交由外部调度中心或独立零密钥出网 Worker 承载）。
  3. **不捆绑外部服务端容器**：根仓与服务端 `deploy/compose/` 仅在 `# === EXT:JOB_COMPOSE:START/END ===` 围栏中提供 `SOLID_EXT_JOB_*`（含 `SOLID_EXT_JOB_MODE` 与 `SOLID_EXT_JOB_SCHEDULER_ENABLED`）环境变量模板，默认可零容器内嵌运行，切换 `remote` 时对接外部已部署的 `ateng-job-server`，坚持不捆绑独立调度中心容器。

### 2.3 受权控制台 BFF 同源反向代理与上游 `TRUSTED_HEADER` 桥接

- **决策**：
  1. **后端同源 BFF 反向代理**：浏览器 `iframe` 始终访问宿主同源路径 `/admin/ext/job/console/ateng-job/**`（由 `ateng-solid-ext-job` 基于纯 JDK 21 `java.net.http.HttpClient` 流式转发至外置 `ateng-job-server`，并注入 `X-Forwarded-Prefix: /admin/ext/job/console`），彻底消除跨域 `frame-ancestors`/`X-Frame-Options`、CORS 与外部调度中心地址/密钥暴露风险；配套提供 `GET /admin/ext/job/meta`（`@SaCheckPermission("ext:job:read")`）下发前端挂载元数据与本节点 Worker 状态摘要。
  2. **原生网关 Sa-Token 鉴权与独立租户头解耦**：协同上游 [`atengk/ateng-job#166`](https://github.com/atengk/ateng-job/issues/166)，`@atengk/job-embed` 挂载时传入 `authHeaderName: 'satoken-admin'`、`authHeaderPrefix: ''` 与 `tenantHeaderName: 'X-Ateng-Job-Tenant'`。由此：
     - 控制台静态资源（`/admin/ext/job/console/ateng-job/`、`/assets/**`、`favicon.svg`）配置网关 `exclude-paths` 与控制器 `@Anonymous`，代理时不注入任何身份头；
     - 全部控制面 REST / SSE 接口（`/admin/ext/job/console/ateng-job/api/v1/**`）100% 经由 `ateng-cloud-gateway` 原生 `SaTokenGatewayFilter` + `SA-SAME-TOKEN` 与下游 `@SaCheckLogin(type = "admin")` 强校验，零 API 鉴权豁免洞，且 `X-Ateng-Job-Tenant` 彻底避开宿主网关对 `X-Tenant-Id` 的 `BIGINT` 强校验碰撞；
     - 网关新增双路由：`solid-ext-job-stream`（`order: -10`，匹配 `/admin/ext/job/console/ateng-job/api/v1/executions/*/logs/stream`，`response-timeout: 1800000`）与 `solid-ext-job`（`order: 0`，`/admin/ext/job/**`，`response-timeout: 60000`）；`crypto.exclude-paths`、`sign.exclude-paths` 与后端 `ateng.boot.web.xss.exclude-urls` 排除 `/admin/ext/job/console/**`（防 SSE 缓冲与破坏 `WorkflowDag` `>=`/`<` 及 CEL 表达式）；双轨前端 Vite 与 Nginx 模板同步配置 SSE 零缓冲长连代理。
  3. **可信头注入与六项权限原子映射**：BFF 代理每次处理 `/api/v1/**` 时实时复核租户可用性与租户套餐授权（`isTenantPackageGated = true`），剥离全部客户端入站 `X-Forwarded-*`、`X-Ateng-Job-Proxy-Secret`、`satoken-admin`、`X-Tenant-Id` 与 `X-Ateng-Job-Tenant` 头，依据 `sys_menu` 按钮权限 `ext:job:{read,log:read,definition:write,execution:trigger,execution:cancel,tenant:admin}` 1:1 映射写入 `X-Forwarded-Permissions`，并注入 `X-Forwarded-User`、`X-Forwarded-User-Name`、`X-Forwarded-Worker-Groups`、`X-Forwarded-Tenant`、`X-Forwarded-Available-Tenants`（协同 [`atengk/ateng-job#167`](https://github.com/atengk/ateng-job/issues/167)）与 `X-Ateng-Job-Proxy-Secret` 转发至上游 `ateng-job-server`（上游支持纯 `TRUSTED_HEADER` 或 [`atengk/ateng-job#168`](https://github.com/atengk/ateng-job/issues/168) 复合鉴权模式）。

### 2.4 二维隔离作用域（`TenantScope × WorkerGroup`）与 `prod` 安全熔断

- **决策**：
  1. **租户作用域映射**：
     - `ateng.solid.tenant.enabled = false` 时固定映射为 `default` 域；
     - `ateng.solid.tenant.enabled = true` 时，平台租户 `0` 映射为 `"0"`，普通业务租户映射为各自雪花字符串 `"<tenantId>"`；
     - 普通业务租户强制锁死会话归属租户、忽略请求体/头内跨租户切换且**绝不授予 `ateng-job:tenant:admin`**；
     - 仅平台真实归属 `tenant_id = 0` 且具备 `ext:job:tenant:admin`（含 `super_admin` `*:*:*`）的主体授予 `ateng-job:tenant:admin`，允许按 `X-Ateng-Job-Tenant` 切换至 `"0"`、`"global"` 或任一经 `RemoteTenantService.isTenantAvailable` 核验有效的业务租户，并由 BFF 动态下发可用租户清单。
  2. **工作组隔离**：宿主远程 Worker 默认注册独立工作组 `solid-server`（由 `SOLID_EXT_JOB_WORKER_GROUP` 配置，与共用中心内的演示组 `demo` 或其他系统隔离）；BFF 透传 `X-Forwarded-Worker-Groups` 时，普通业务租户默认锁定在配置的允许工作组（缺省即宿主自身工作组 `solid-server`），平台超管默认留空不限（可全局观测，支持运维显式配置收窄）。
  3. **`prod` 双模式启动 Fail-Fast 守卫与审计脱敏**：开启 `ext-job` 且激活 `prod*` Profile 时按运行模式执行强制校验：① 双模式通用禁止 `demo-handlers-enabled = true`；② `embedded` 模式复用宿主数据源与进程内 Sa-Token 安全桥接，无需外置地址与远程密钥；③ `remote` 模式强制校验 `server-urls` 非空且禁止 `NONE` 机器鉴权（须配 `HMAC_SHA256` 或 `STATIC_TOKEN` 且密钥长度 `>= 16`），且 BFF `proxy-shared-secret` 非空且长度 `>= 16`；三壳 `operate-log.default-exclude-params` 追加机器密钥与代理共享密钥字段名。

### 2.5 双轨前端单菜单沉浸嵌入与三件套工程闭环

- **决策**：
  1. **单菜单 + 6 按钮权限 + 紧凑内侧栏与 VBen 零 `@atengk/*` 合规加载**：`sys_menu` 写入 1 条 `C` 菜单（`71000 任务调度中心`，`/ext/job`，`keepAlive = 1`）+ 6 条 `F` 按钮权限（`71001 ~ 71006`）；自研 `admin-web` 直接引入 `@atengk/job-embed`，而生态版 `admin-web-vben` 严格恪守 [`ADR-0010`](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) 零 `@atengk/*` npm 依赖边界，通过同源动态 `<script>` 加载后端受权代理透出的官方 IIFE 脚本 `/admin/ext/job/console/ateng-job/embed-sdk.js` 挂载 `window.AtengJobEmbed`。双端均以 `sidebar: 'collapsed'`、`density: 'compact'` 同源挂载，实时联动亮/暗主题、`primaryColor`、顶栏切租户（`bridge.setTenant()`）、`satoken-admin` 令牌续期与 `?jobPath=` 地址栏同步（注：`ateng-job-console v0.3.0` 仅内置中文，本期不联动 `ext-i18n` 切换英文）。
  2. **脱壳与离线 E2E 闭环**：在 `scripts/customize/extensions-manifest.mjs` 登记第 24 项官方扩展 `job`（维持 `SCHEMA_VERSION = '1.6'`，精准裁剪后端模块、网关/Vite/Nginx 围栏、自研端模块与 `@atengk/job-embed` 依赖、VBen 端模块、Compose 与 E2E 文件，并在 `guards.mjs` 中为未裁剪 `ateng-solid-ext-job` 补齐 `<ateng-job.version>` `-SNAPSHOT` 未锁版防呆）；在根仓 `e2e/` 新增第 33 档 `--suite ext-job`，通过本地回环离线 Mock `ateng-job-server` 验证双态（单体/Cloud）双端（自研/VBen）Worker 协议、BFF 鉴权、多租户硬隔离与 SSE 实时日志流及 `ext=off` 纯内核防回归。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **与 `ext-job-local` 关系** | 直接删除并替换 `ateng-solid-ext-job-local` | 破坏 `ateng-boot-job-local` 底座实战试金石定位，且导致既有 `Spec 7B` 文档、E2E 与脱壳用例大面积断链；独立并存零破坏且下游可自由二选一裁剪 |
| **部署拓扑** | 仅支持单一外置 `ateng-job-server` 或仅支持单一嵌入式 Starter（不可切换） | 纯外置模式提高了中小团队与本地快速体验的部署门槛，纯内嵌模式又难以满足中大型集群的业务库表洁净与重型调度隔离诉求；联合上游 [`#173`](https://github.com/atengk/ateng-job/issues/173) 实现双 Starter 同类路径 `ateng.job.mode` 原生互斥，默认 `embedded` 零额外进程开箱即用，高阶场景一键切 `remote` 对接独立集群 |
| **控制台鉴权接入** | 后端代签 `ACCESS_TOKEN` 短效 `ajk_` 令牌供前端跨域直连外部中心 | `v0.3.0` `AccessTokenRecord` 无 `tenantId` 绑定，多租户下存在伪造租户头风险；同时暴露外部中心地址、增加跨源 `frame-ancestors`/CORS 运维负担并在调度库频繁落表 |
| **网关请求头适配** | 将 `/admin/ext/job/console/**` 全量放行网关 `exclude-paths` 并继续沿用 `Authorization` + `X-Tenant-Id` | 绕开 `ateng-cloud-gateway` 统一 `SaTokenGatewayFilter`，且 `X-Tenant-Id` 的 `"global"`/`"default"` 值直接撞毁网关 `BIGINT` 租户守卫与既有 `allow-header-paths` 契约；向上游提通用自定义头能力（`#166`）从源头消除冲突 |
| **前端菜单形态** | 拆分为 1 目录 `M` + 6~7 子菜单 `C` 配合 `sidebar: 'hidden'` | Vue Router 跨路由切换易导致 `iframe` 卸载重载，须在两套管理端维护复杂的单例保活容器并同步 `onCapabilities` 动态裁剪菜单；单菜单 + 紧凑内侧栏零闪烁且自动兼容上游新视图 |
| **既有 `@Scheduled` 任务** | 迁移既有 10 个业务扩展的清理/扫表任务至 `ateng-job` | 打破 `ADR-0005` 扩展间零横向耦合边界，导致未启用或裁剪 `ext-job` 时其他扩展失去维护任务 |

---

## 4. 关联后果与约束

1. **上游协同与主干锁版闭环**：`#165 ~ #168`、`#170`、`#171`、`#173` 与 `#175` 全部 8 项协同增强均已随 `ateng-job v1.0.0` 正式发版上线（Maven Central `io.github.atengk:ateng-job-bom:1.0.0` 与 npm `@atengk/job-embed@1.0.0`），后端 `pom.xml` 与自研前端 `package.json` 已按 `ADR-0004` 锁回正式版坐标，消除全部 `-SNAPSHOT` 与 `.yalc` 联调依赖。
2. **模块与配额冻结**：新建单模块 `ateng-solid-ext-job`（零 ORM/跨扩展耦合，仅依赖 `common` 与 `system-api`，受 `ArchitectureGuardTest` 规则 48 硬守卫），独占 Flyway `ext_job`（顺位 `310`，仅写菜单种子）、菜单种子 `71000 ~ 71006`（号段 `71000 ~ 71999`，`platform_only = 0`）与错误码段 `132000 ~ 132999`。
3. **跨仓文档与裁剪同步**：正式交付已同步更新根仓 `docs/agents/contracts.md`（经 `workspace.sh sync-rules` 全仓同步）、`scripts/customize/extensions-manifest.mjs` 与 `templates/runtime-and-deploy.mjs`（含 `SOLID_EXT_JOB_MODE` / `SOLID_EXT_JOB_SCHEDULER_ENABLED` 与双 Starter / `ateng-job-ui` 裁剪断言，经 `workspace.sh sync-tools` 全仓同步）、双前端代理与容器模板及 `e2e/` 套件。
