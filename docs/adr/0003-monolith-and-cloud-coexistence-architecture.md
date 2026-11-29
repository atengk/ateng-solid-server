# ADR-0003: 后端单体与 `ateng-cloud` 微服务长期同源共存架构

- **状态**：`Accepted`
- **日期**：2026-11-20
- **作者**：Ateng
- **关联模块**：`ateng-solid-server` 全模块、`ateng-solid-bootstrap`、规划中 `ateng-solid-cloud/*`

---

## 1. 背景与演进诉求

在实际企业级交付中，“模块化单体”与“分布式微服务”并非一次性替代关系，而是**长期并存的双态交付形态**：
1. 绝大多数中小规模或内网项目需要单 Jar 极简部署（`ateng-solid-bootstrap`），低运维成本、零注册中心/网关依赖；
2. 大型集群或高并发业务需要基于 `ateng-cloud`（Gateway + Nacos + Dubbo/Feign + Sentinel + Seata）按服务域独立扩缩容与故障隔离；
3. 若为两种形态各自维护一套仓库或业务分支，极易在数次迭代后发生不可逆的功能分叉与双倍 Bug 维修成本；若强行让业务模块直接贴 `@DubboService` / `@FeignClient` 注解，又会污染单体编译与运行环境。

---

## 2. 核心架构方案

### 2.1 同仓“共享业务核 + 双套独立启动壳”目录模型
在单一仓库 `ateng-solid-server` 内维持两类模块分层：
1. **共享业务与安全核（运行态中立，两态复用 100% 同一份源码）**：
   - `ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-security`（`Spec 5` 抽取的零持久层跨壳 MVC 运行时安全薄模块，详见 [`ADR-0008`](./0008-cloud-shells-runtime-and-security-convergence.md)）、`ateng-solid-system`、`ateng-solid-auth`（以及后续按域装配的 `ateng-solid-ext-*`、`ateng-solid-biz-*`）；
   - 这些模块严禁引入 `ateng-cloud-*` 运行时依赖、RPC 注解或硬编码本地进程假设。
2. **装配态 1 — 单体启动壳（`ateng-solid-bootstrap`）**：
   - 引入 `auth`、`system` 与 `security`，打包为单一可运行单体应用；
   - 跨模块接口（`Remote*Service`）直接由 Spring 容器同进程本地注入；领域事件走 `ApplicationEvent` 异步监听器；关闭 `same-token` 内网二次校验。
3. **装配态 2 — 微服务启动壳群（`ateng-solid-cloud/`，Spec 5 并列挂载，极简三件套 `gateway + nacos + dubbo`）**：
   - **`ateng-solid-cloud-gateway`**：独占 WebFlux/Netty，引入 `ateng-cloud-gateway` + `ateng-cloud-nacos` + `spring-boot-starter-data-redis-reactive`，按 `/admin/auth/**`、`/admin/system/**`、`/storage/local/download` 对称路由至下游服务，集中执行 Sa-Token 登录校验（基于共享 Redis `SaTokenDao` `C9`）、超管切租户透传、`CORS` 统一托管与 `SA-SAME-TOKEN` 签发。
   - **`ateng-solid-cloud-system`**：引入 `ateng-solid-system` + `ateng-solid-security` + `ateng-cloud-{nacos,dubbo}`（`Sentinel` 与 `Seata` 延后至后续治理专项）；仅在启动壳内编写薄适配器 `Remote*DubboFacade` 标注 `@DubboService` 委托给 `system` 原生 `Remote*ServiceImpl`。
   - **`ateng-solid-cloud-auth`**：仅引入 `ateng-solid-auth` + `ateng-solid-security`（绝对不引入 `ateng-solid-system`）+ `ateng-cloud-{nacos,dubbo}`；在启动壳配置类中通过 `@DubboReference` 将远端服务注册为标准 Spring Bean（`RemoteUserService`、`RemoteTenantService`、`RemotePermissionService`、`RemoteAuditLogService`），使 `auth` 核心业务零感知地以同样方式注入调用；同时提供 Cloud 态的 `@Primary` 异步 Dubbo RPC 版 `DomainEventPublisher`（`CloudDomainEventPublisher`），`@OperateLog` 则由 `ateng-solid-security` 中的 `SolidOperateLogStorageProvider` 单源自动转交 `RemoteAuditLogService` 落库。

### 2.2 数据库与 Flyway 共存策略
1. **脚本归属领域模块**：将 `db/migration/system/` 迁入 **`ateng-solid-system/src/main/resources/db/migration/system/`**（后续 `ext-*`/`biz-*` 同理随域自持 `db/migration/<domain>/`），消除写在 `bootstrap` 导致 `cloud-system` 无法共用的缺陷。
2. **双库模式平滑兼容**：
   - **单体共享单库**：`bootstrap` 配置 `spring.flyway.locations=classpath:db/migration/system,...` 统一迁移全部域表；
   - **微服务独立分库或共享逻辑库**：`cloud-system` 仅扫描自身依赖域脚本；若多个微服务共享同一物理库实例，各服务通过 `spring.flyway.table=flyway_schema_history_<domain>` 隔离迁移历史表（由 `ateng-boot-flyway` 原生多目标与安全护栏支撑）。
3. **跨服事务原则**：以“本地表操作 + 领域事件最终一致”为主；仅在跨服务强资金/库存扣减链路按需在 Cloud 启动壳挂载 `ateng-cloud-seata`。

### 2.3 构建与持续集成守护
- 在引入 `ateng-cloud-bom` 后，父 POM `<dependencyManagement>` **必须保持 `ateng-boot-bom` 在 `ateng-cloud-bom` 之前**；
- Spec 5 落地后，CI 流水线同时编译并执行单体（`bootstrap`）与微服务（`ateng-solid-cloud/*`）的单元测试与 ArchUnit 架构守卫，从构建层阻止单态漂移或反向污染。

### 2.4 `Spec 5` 开工前置接缝清单（2026-11-29 已对齐定稿态）
以下接缝已全部完成底座调研闭环与 Blueprint 对齐（详见 [`ADR-0008`](./0008-cloud-shells-runtime-and-security-convergence.md) 与 [`Spec 5` 蓝图](../specs/spec5-cloud-coexistence-blueprint.md)）：
1. **4 项运行时安全与审计 SPI 的微服务单源闭环**：
   - 将原 `system` 内的 `SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl` 与原 `auth` 内的 `TenantAvailabilityInterceptor` 抽取至共享安全薄模块 **`ateng-solid-security`**，供 `bootstrap`、`cloud-auth`、`cloud-system` 对称装配；`cloud-gateway` 零自定义 `GatewayTenantSwitchValidator`，统一由下游复核；
   - 在 `system-api` 增补 `OperateAuditCommand` 与 `RemoteAuditLogService#recordOperateLog` 并由 `system` 单源落库去重，`cloud-auth` 通过异步 Dubbo RPC（零 MQ）投递 `LoginAuditEvent` 与 4 处 `@OperateLog`；
2. **`ADR-0007` 可观测、`B27`/`B28`/`C9`/`C10` 底座闭环与停机预算收敛**：
   - 上游 `ateng-boot`（`#1188` `B27`、`#1189` `B28`）与 `ateng-cloud`（`#209` `C9`、`#210` `C10`）均已在 `dev` 关单并刷新本地 `-SNAPSHOT`；
   - 三壳均装配 `ateng-boot-observability` + `build-info`，`prod` 管理口 `+1000`（按根仓 `ADR-0009` 由原 `18080/19100/19200` 演进为 `29100/29101/29102`）绑定 `127.0.0.1` + `stealth-mode: true`；`cloud-auth` 收敛 `readiness` 为 `readinessState,redis`；`cloud-gateway` 覆写 `ObservabilityEnvironmentPostProcessor` 默认值；MVC 壳压降停机预算至 `<= 20s`（`< K8s 30s`）；
3. **双层 ArchUnit 硬守卫规划**：`bootstrap` `ArchitectureGuardTest` 新增第 16 条（阻断共享核引入 Cloud/Dubbo/Reactive/启动壳依赖，规则 11 同步护 `common` 对 `security`/`cloud` 隔离），并在 `ateng-solid-cloud` 补充各壳边界守卫测试；
4. **编排脚本与多壳产物矩阵**：新增专职微服务编排脚本 `scripts/cloud.sh`（根仓 `scripts/solid.sh --mode cloud` 分发），扩展 `.github/workflows/release.yml` 同步产出 4 枚 Fat JAR（`bootstrap` + `cloud-{gateway,auth,system}`）；
5. **底座 BOM 顺序与延迟封版序**：保持 `ateng-boot-bom` ➔ `ateng-cloud-bom` ➔ `spring-boot-dependencies` 声明顺序；`dev` 协同 `-SNAPSHOT` 联调验证，待 `Spec 5` 全量验收通过后按 `ateng-boot:1.2.1 ➔ ateng-cloud:1.1.1 ➔ ateng-solid-server` 顺序统一锁版合 `main`。

---

## 3. 后果与权衡

- **优点**：一套前端、一套后端核心实现、一套 SQL 迁移脚本，同时产出单体部署包与微服务集群镜像，无分支合并地狱、无双倍缺陷修复。
- **代价**：需要在 `system-api` 严格执行“裸 DTO/VO + 抛 `BusinessException`（禁 `Result<T>`）”、`auth` 严禁依赖 `system`、`cloud-*` 启动壳保留薄 RPC/Event 胶水类，并依赖 ArchUnit 强制守卫。
