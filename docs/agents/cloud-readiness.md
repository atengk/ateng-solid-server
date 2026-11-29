# 同源双装配与并存边界守则 (cloud-readiness.md)

> **适用时机**：设计或修改 `ateng-solid-system-api` 跨模块契约、调整模块间依赖、规划 Flyway/异步事件/安全上下文，或维护 `ateng-solid-cloud/*` 微服务壳时必读。
> **核心模型**：**同源双装配（单体 `bootstrap` 与 `ateng-cloud` 微服务启动壳长期并存）**，共享同一套业务与安全实现模块（`common` / `system-api` / `security` / `system` / `auth` / `ext-*` / `biz-*`），零双份业务代码漂移。

---

## 1. 双态并存拓扑

```text
ateng-solid-server/
├── pom.xml                        # 父 POM：dependencyManagement 顺序 ateng-boot-bom -> ateng-cloud-bom -> spring-boot-dependencies
├── ateng-solid-common/            # 共享内核：常量（含 101005）、100xxx 错误码、上下文原语、DomainEventPublisher 端口
├── ateng-solid-system-api/        # 纯 Java 契约：Remote*Service（17 方法）、DTO/Command（10 个）、枚举、102xxx 错误码（零框架注解）
├── ateng-solid-security/          # 共享安全护栏：零持久层 MVC 权限装载、切租户复核、101005 拦截与 @OperateLog 跨壳桥接
├── ateng-solid-system/            # 系统实现：/admin/system/**、实现 *-api 全部契约、db/migration/system/
├── ateng-solid-auth/              # 认证实现：/admin/auth/**、101xxx（仅依赖 common + system-api，零自建表）
├── ateng-solid-ext-* / biz-*/     # 装配期扩展与二开（首期不建空目录，两态通用）
├── ateng-solid-bootstrap/         # 装配态 1：单体宿主（SolidApplication + Spring 本地事件桥接 + 17 条全局 ArchUnit 守卫）
└── ateng-solid-cloud/             # 装配态 2：微服务宿主群（Spec 5 已并列挂载，长期共存）
    ├── ateng-solid-cloud-gateway/ # 网关：/admin/auth/** & /admin/system/** & /storage/local/download 路由 + 集中鉴权 + SA-SAME-TOKEN
    ├── ateng-solid-cloud-auth/    # 认证壳：4 个 @DubboReference Bean + CloudDomainEventPublisher 异步审计桥（无库）
    └── ateng-solid-cloud-system/  # 系统壳：4 个薄 @DubboService DubboFacade + autowireCandidate=false 隔离 + Triple 多协议注册隔离
```

---

## 2. `system-api` 纯净律与“裸 DTO + 抛异常”双态统一语义

- **零运行态框架侵入**：`ateng-solid-system-api` 仅依赖 `ateng-solid-common`、`jakarta.validation`、`lombok`；严禁引入 `spring-boot-starter-web`、`mybatis-plus`、`spring-data-redis`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`@FeignClient`、`@DubboService`、`@DubboReference` 或持久化 `Entity` / `IPage<T>`。
- **裸返回值 + 直接抛异常**：跨模块接口统一命名 `Remote*Service`（如 `RemoteUserService`、`RemoteTenantService`、`RemotePermissionService`、`RemoteAuditLogService`），方法**直接返回裸 DTO/VO/`List`/`Boolean`（严禁返回 `Result<T>`）**，业务异常直接 `throw new BusinessException(...)`。原因：避免 `ateng-cloud-dubbo` 消费端拦截器与单体 Bean 直调在 `Result<T>` 包装上产生语义分歧，确保单体直调、Dubbo 3 Triple RPC 与 Feign 自适应解包行为 100% 一致。
- **`auth` 与 `security` 绝对隔离**：`ateng-solid-auth` 与 `ateng-solid-security` 均严禁依赖 `ateng-solid-system` 与 `ateng-cloud-*`（由 `ArchitectureGuardTest` 规则 1、16、17 硬拦截）。

---

## 3. 六大并存接缝（配合双层 ArchUnit 守护）

1. **路由对称（Gateway Symmetry）**：全部管理端接口与本地文件下载按服务域挂接 `/admin/auth/**`、`/admin/system/**` 与 `/storage/local/download`，前端 `ateng-solid-admin-web` 零修改即可直连单体或网关。
2. **数据库归属与域内 Flyway**：严禁物理外键（`FOREIGN KEY`）、跨模块 SQL JOIN 与跨模块注入 `*Mapper`；首期 `auth` 零自建持久化表；Flyway 迁移脚本随域内聚于 `ateng-solid-system/src/main/resources/db/migration/system/`，兼容单体单库与微服务分库 + 参数化 `${SOLID_FLYWAY_TABLE:flyway_schema_history}`。
3. **跨模块事件、RPC 与运行时 SPI 桥接**：
   - 跨模块异步通知收敛至 `DomainEventPublisher`（单体用 `SpringDomainEventPublisher`，`cloud-auth` 用 `@Primary` `CloudDomainEventPublisher` 通过异步线程池 + `AsyncContext.wrap` 调用 `RemoteAuditLogService#recordLoginAudit`）；跨模块同步调用在单体直注原生 Bean，在 Cloud 壳由 4 个 `DubboFacade`（设 `autowireCandidate=false` 防冲突）与 `@Bean` `@DubboReference(check=false)` 工厂桥接；
   - 原分散于业务模块的 4 组运行时 SPI 已抽至 [`ateng-solid-security`](../../ateng-solid-security/README.md) 单源自动装配：`SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl`、`TenantAvailabilityInterceptor`（+ `SolidSecurityWebMvcConfigurer`）、`SolidOperateLogStorageProvider`（经 `RemoteAuditLogService#recordOperateLog` 单源幂等落库 `sys_oper_log`）。
   - **Dubbo 多协议注册防冲突**：`cloud-system` 与 `cloud-auth` 显式配置 `dubbo.{application,registry}.register-mode: interface` 与 `dubbo.application.protocol: tri`，并将 `dubbo.registry.{username,password}` 置顶传参；严禁 Dubbo 向 HTTP 同名 Nacos 服务 `ateng-solid-cloud-system` 混入 `:30102` 实例，保证网关 `lb://ateng-solid-cloud-system` 仅路由 HTTP `:28102`。
4. **去 Servlet 耦合、无状态与可观测多壳适配**：Service、Support、Grant 及非 `HandlerInterceptor` 的 Security 类严禁依赖 `jakarta.servlet..`，统一经 `UserContextHolder`、`TenantContextHolder`、`DataPermissionContextHolder`、`LoginHelper` 获取上下文；微服务三壳统一接入 `ateng-boot-observability`，`prod` 启用物理双端口隔离（`29100`/`29101`/`29102` 绑定 `127.0.0.1` + `stealth-mode: true`）、`cloud-auth` 收敛无库 `readinessState,redis`。
5. **网关 `Same-Token` 与超管切租户协同**：单体设 `ateng.boot.satoken.same-token.enabled=false`；网关设 `same-token-enabled: true`、`C9` 分布式 `SaTokenDao`、`super-admin-roles: [super_admin]`，并故意不实现 `GatewayTenantSwitchValidator`；下游两 MVC 壳开启 `same-token.enabled=true` 与 `B27` `global-check` 拦截无凭证直连。
6. **配置收口、BOM 顺序与双层 ArchUnit 守卫**：业务配置收口于 `@ConfigurationProperties(prefix = "ateng.solid.*")`，禁 `@RefreshScope` 与零散 `@Value`；父 `pom.xml` `<dependencyManagement>` 严格维持 **`ateng-boot-bom` ➔ `ateng-cloud-bom` ➔ `spring-boot-dependencies`**；由 `ArchitectureGuardTest` 17 条共享守卫 + 三壳各自 `*ArchitectureGuardTest` 构建期全量拦截逆向或跨壳污染。

> 演进中遇 `ateng-boot` / `ateng-cloud` 能力缺口或缺陷，严格遵循 [`foundation-first-gate.md`](./foundation-first-gate.md)：先向底座提交通用 Issue 并在增强清单登记，**未经用户明确确认严禁直接修改外部底座仓库源码**（获准后方可在底座 `dev` 改造并用 `-SNAPSHOT` 协同验证）；待全阶段收口后统一发布底座正式版并锁回 `main`。
