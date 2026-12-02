# ADR-0008: 微服务启动壳运行时、共享安全护栏与零信任收敛决策

- **状态**：`Accepted`
- **日期**：`2026-11-29`
- **作者**：Ateng
- **关联蓝图与详规**：[`spec5-cloud-coexistence-blueprint.md`](../specs/spec5-cloud-coexistence-blueprint.md) · [`spec5-cloud-coexistence-spec.md`](../specs/spec5-cloud-coexistence-spec.md)
- **关联模块**：`ateng-solid-security`、`ateng-solid-cloud/{gateway,auth,system}`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-bootstrap`、`scripts/cloud.sh`

---

## 1. 背景与不可逆决策约束

`Spec 5` 在 `ateng-solid-server` 同仓并列挂载 `ateng-cloud` 微服务启动壳群（`gateway`、`auth`、`system`）与既有单体 `ateng-solid-bootstrap` 长期共存。调研一手底座源码（`ateng-boot` `B27`/`B28` 与 `ateng-cloud` `C9`/`C10`）及现有单体拦截器实现后，发现 4 组涉及模块物理结构、跨服通信基础设施、多壳安全一致性与停机/迁移基线的重大取舍——一旦定型并向多端及后续扩展域扩散，后期返工成本极高且缺乏上下文极易引起误读，故在此收敛记录。

---

## 2. 核心决策与权衡

### 2.1 抽取独立零持久层共享安全薄模块 `ateng-solid-security`（基础 6 模块演进为“5 共享核 + 单体壳”）
- **决策**：从 `ateng-solid-system` 与 `ateng-solid-auth` 中剥离仅依赖 `common` + `system-api` + `ateng-boot-{web,satoken}` 的 4 项运行时 SPI 组件（`SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl`、`TenantAvailabilityInterceptor` + `SolidSecurityWebMvcConfigurer` 与 `SolidOperateLogStorageProvider`），单源收敛至新增薄模块 `ateng-solid-security`；该模块**仅由各 MVC 启动壳**（`bootstrap`、`cloud-auth`、`cloud-system` 及未来 `ext-*`/`biz-*` MVC 壳）直接引入，业务核 `auth` 与 `system` 不得反向依赖 `security`；同步在 `common` 维护 `101005` 共享错误码常量（与 `AuthResultCode.TENANT_UNAVAILABLE` 保持 100% 一致）实现零破坏兼容。
- **背景与解决痛点**：单体期 `TenantAvailabilityInterceptor` 位于 `auth`，微服务拆壳后 `cloud-system` 不依赖 `auth`，若不对称装配会导致已过期/停用租户的存量会话直击 `/admin/system/**` 时绕过实时踢出拦截；同时 `SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl` 与委托化后的 `SolidOperateLogStorageProvider` 若留在 `system`，`cloud-auth` 须各自重写一份同构适配。
- **被放弃备选及原因**：在 `cloud-auth` 与 `cloud-system` 启动壳内各复制维护一份薄适配（虽保持原基础 5 模块表象，但安全与审计桥接逻辑散落多处、后续每增一个微服务壳都需重复拷贝且极易漂移）。
- **后果**：原 4 共享核 + 1 单体壳的基础 5 模块平滑演进为“**5 共享业务与安全核 + `bootstrap` 单体壳**”基础 6 模块（`ADR-0001` 增量演进），彻底免除 `cloud-auth` 重复适配器，ArchUnit 需同步防护 `common`/`auth`/`system` 禁反向依赖 `security` 且 `cloud-gateway` 禁引入 `security`。

### 2.2 跨服登录/操作审计采用 `system-api` + Dubbo 异步 RPC 零 MQ 与 `eventId` 幂等
- **决策**：`Spec 5` 不引入 RocketMQ / RabbitMQ / Kafka。在 `system-api` 增补 `OperateAuditCommand`（含 UUID `eventId`）与 `RemoteAuditLogService#recordOperateLog`；将 `SolidOperateLogStorageProvider` 的真实用户名补全（含超管切租户回查平台租户 `0`）、字段截断、错误脱敏与写库逻辑下沉至 `RemoteAuditLogServiceImpl` 并接入 `AdaptiveRedisSupport` 幂等（单体与微服务共用 `ateng-solid-security` 中的委托版 `SolidOperateLogStorageProvider`，实现单源零重复）；`cloud-auth` 通过 `@Primary` `CloudDomainEventPublisher` 在受管异步线程池经 `AsyncContext.wrap` 异步发起短超时（`3000ms`、`retries=0`）Dubbo RPC，操作审计则经 `OperateLogAspect` 异步线程自动委派，失败仅记 `ERROR` 绝不阻断业务。
- **被放弃备选及原因**：在 `Spec 5` 直接引入 MQ（会打破“MySQL + Redis + Nacos”极简部署栈，加重开发与运维门槛，而目前跨服异步通道仅服务于审计日志低频写流量）。
- **后果**：零新增外部中间件即可闭环 `cloud-auth` 的 `LoginAuditEvent` 与 4 处 `@OperateLog`；且保留 `DomainEventPublisher` 与 `OperateLogStorageProvider` 端口抽象，未来高吞吐场景可直接替换 MQ 实现而业务核零改动。

### 2.3 极简三件套挂载、全环境 `Same-Token` 与网关零耦合预检收敛
- **决策**：
  1. `Spec 5` 仅接入 `ateng-cloud-{gateway,nacos,dubbo}`，明确将 `ateng-cloud-sentinel`、`ateng-cloud-seata` 与 Docker/Compose 编排延后；
  2. 依托底座 `B27`（`SameTokenGlobalFilter`）、`B28`（`ReactiveActuatorEndpointSecurityFilter`）、`C9`（网关 Redis `SaTokenDao`）与 `C10`（Actuator 原生网关端点），全环境（`dev` 与 `prod`）默认开启网关 `same-token-enabled` 与下游 MVC `same-token.global-check`（保留 `SOLID_SAME_TOKEN_GLOBAL_CHECK` 逃生阀），并关闭下游 MVC CORS 以单点收口至网关；
  3. **`cloud-gateway` 不实现自定义 `GatewayTenantSwitchValidator`**，仅通过覆写配置（`super-admin-roles: [super_admin]`、`platform-tenant-ids: ["0"]`、`allow-header: false`）执行格式与角色前筛，最终可用性复核交由下游 `ateng-solid-security` 调 `RemoteTenantService#isTenantAvailable` 权威判定。
- **被放弃备选及原因**：① `dev` 环境默认关闭 `Same-Token`（难以在开发期及时暴露白名单遗漏或透传断层）；② 在网关直接读取 `system` Redis 键 `solid:cache:tenant:status:{id}`（会迫使无状态边缘网关与 `system` 内部缓存键/序列化结构强耦合，违背限界上下文隔离）。
- **后果**：开发与生产共享一致的零信任路径和 CORS 归口；本地直连单壳排障需显式配置环境变量关闭校验或经网关访问；流控熔断与跨服分布式事务保持清晰延后边界。

### 2.4 默认同库参数化 Flyway 与 MVC 壳 `<= 20s` 停机窗口预算
- **决策**：
  1. `cloud-system` 数据源默认指向 `${SOLID_DB_NAME:ateng_solid}`，迁移表默认 `${SOLID_FLYWAY_TABLE:flyway_schema_history}`，允许本地开发在单体 `bootstrap` 与微服务 `cloud-system` 间复用同一库平滑切换，生产或未来新域按环境变量物理分库或指定 `flyway_schema_history_<domain>`；
  2. MVC 微服务壳显式压降停机链路定时器：`nacos.drain-timeout: 5s`、`web.shutdown.drain-timeout: 5s`、`dubbo.application.shutwait: 10s`（串行最坏 `20s`）与 `spring.lifecycle.timeout-per-shutdown-phase: 25s`；WebFlux 网关采用 `nacos.drain-timeout: 5s` + `timeout-per-shutdown-phase: 20s`。
- **被放弃备选及原因**：① 强制 `cloud-system` 在共享 `ateng_solid` 库下默认改写为 `flyway_schema_history_system`（复用已由单体建表的本地库时会触发 Flyway 非空库缺历史表失败）；② 保留底座默认停机定时器（`10s + 10s + 15s = 35s` 超过 K8s 默认 `terminationGracePeriodSeconds = 30s` 导致被 `SIGKILL` 强杀）。
- **后果**：本地双态一键切换零迁移冲突；容器环境无需强制改大 K8s 默认 30s 终止宽限期即可安全完成摘流排空。

> **演进注（2026-11-29，根仓 `ADR-0009`）**：全栈默认端口随后由根仓 `ADR-0009` 收口至低冲突三段偏移方案（替代原 `8080/9100/9200` + `18080/19100/19200` + `50051` + `5173`）：`cloud-gateway` HTTP `28100` / `prod` 管理口 `29100`、`cloud-auth` HTTP `28101` / `prod` 管理口 `29101`、`cloud-system` HTTP `28102` / `prod` 管理口 `29102` / Dubbo Triple `30102`，`dev` CORS 跟随 `http://{localhost,127.0.0.1}:${SOLID_DEV_WEB_PORT:28000}`。
