# Spec 5: `ateng-cloud` 微服务双态共存详细实施规格 (Implementation Spec)

- **状态**：`Implemented (dev)`（GitHub 父规格单 [`#79`](https://github.com/atengk/ateng-solid/issues/79) 旗下全部 7 张子工单 [`#80`](https://github.com/atengk/ateng-solid/issues/80)~[`#86`](https://github.com/atengk/ateng-solid/issues/86) 已完成编码、离线测试、本地全链路 8 场景实测及文档沉淀；待 [`#37`](https://github.com/atengk/ateng-solid/issues/37) 统一锁版合入 `main`）
- **日期**：`2026-11-29`
- **作者**：Ateng
- **关联工单**：[`atengk/ateng-solid#79`](https://github.com/atengk/ateng-solid/issues/79)（`Spec 5` 父规格，含子单 `#80`~`#86`）· [`atengk/ateng-solid#37`](https://github.com/atengk/ateng-solid/issues/37)（跨端发版锁版收口）
- **关联蓝图**：[Spec 5 架构蓝图](./spec5-cloud-coexistence-blueprint.md)（`Approved`）
- **关联规范与决策**：
  - 架构决策：[ADR-0001](../adr/0001-five-module-cloud-ready-topology.md) · [ADR-0003](../adr/0003-monolith-and-cloud-coexistence-architecture.md) · [ADR-0007](../adr/0007-observability-and-actuator-governance.md) · [ADR-0008](../adr/0008-cloud-shells-runtime-and-security-convergence.md)
  - 工程基准：[配置与 ArchUnit 规格](./configuration-and-archunit-spec.md) · [同源双装配守则](../agents/cloud-readiness.md) · [底层零补丁门禁](../agents/foundation-first-gate.md)
  - 上游调研与台账：[兼容矩阵与接缝调研](https://github.com/atengk/ateng-solid/blob/dev/docs/specs/_research/cloud-1.1.1-and-boot-1.2.1-compatibility-matrix.md) · [底层基础设施待增强清单](https://github.com/atengk/ateng-solid/blob/dev/docs/specs/foundation-enhancements-checklist.md)

---

## 1. 深模块与核心接缝设计 (Deep Modules & Seams)

遵循高内聚、小接口、大行为（Deep Module）原则及“删除测试（Deletion Test）”，将 `Spec 5` 跨态适配收口在 4 个明确接缝处，避免双态胶水代码膨胀与重复：

1. **接缝 1：`ateng-solid-security` 四合一共享运行时安全护栏**
   - **关键洞察**：经对比单体与微服务拆壳路径，`SolidOperateLogStorageProvider` 一旦转为仅依赖 `RemoteAuditLogService#recordOperateLog`（而非直接注入 `SysOperLogMapper` / `SysUserMapper`），其与 `SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl`、`TenantAvailabilityInterceptor` + `SolidSecurityWebMvcConfigurer` 属于完全相同的运行时 SPI 集合——**只需 `common` + `system-api` + `ateng-boot-web` + `ateng-boot-satoken`，零持久层、零 Redis、零 Cloud**。
   - **收敛效果**：将 4 项运行时 SPI 全部单源收敛于 `ateng-solid-security`，并由 `bootstrap`、`cloud-auth`、`cloud-system`（及未来 `ext-*`/`biz-*` MVC 启动壳）直接引入并经 `AutoConfiguration` 自动装配。**彻底消除 `cloud-auth` 中原规划的重复适配器 `RemoteOperateLogStorageProvider`**，保证单体与所有微服务壳执行完全同一份 SPI 实现。
2. **接缝 2：`RemoteAuditLogServiceImpl#recordOperateLog` 单源审计落库深模块**
   - 将原分散在 `SolidOperateLogStorageProvider` 的“脱离 HTTP/Session 的真实操作人账号回查（含超管切租户回查平台租户 `0`）、字段长度安全截断、`SystemContextSupport.sanitizeAuditErrorMsg` SQL/堆栈脱敏、事务写库 `sys_oper_log`”统一下沉至 `RemoteAuditLogServiceImpl#recordOperateLog`，并叠加 `AdaptiveRedisSupport.executeIdempotent`（`audit:operate:{eventId}`）跨进程防重。
3. **接缝 3：`CloudDomainEventPublisher`（`cloud-auth`）跨服异步事件桥**
   - 实现 `DomainEventPublisher` 并标为 `@Primary`：普通领域事件仍透传 `ApplicationEventPublisher` 供进程内消费；`LoginAuditEvent` 经受管异步线程池 + `AsyncContext.wrap` 投递 `RemoteAuditLogService#recordLoginAudit`（`publishAfterCommit` 绑定 `TransactionUtil.executeAfterCommit`），失败仅记 `ERROR` 绝不阻断认证流程。
4. **接缝 4：Dubbo 3 薄门面与零字段注入消费桥**
   - `cloud-system` 在 `facade` 包内以 4 个极薄 `@DubboService` 委托类暴露 `Remote*Service`；
   - `cloud-auth` 通过配置类内声明返回 `ReferenceBean<T>`（标注 `@DubboReference`）的 `@Bean` 工厂方法注册为标准 Spring Bean——**100% 满足 ArchUnit 第 3 条（零 `@Autowired`/`@Resource` 字段注入）与第 9 条（零 `@Value`）红线**，使 `ateng-solid-auth` 与 `ateng-solid-security` 构造器零修改消费远端服务。

---

## 2. Maven 聚合结构、BOM 顺序与模块 POM 详规

### 2.1 根 `pom.xml` (`ateng-solid-server/pom.xml`)

- **`<properties>` 新增**：
  - `<ateng-cloud.version>1.1.1-SNAPSHOT</ateng-cloud.version>`（`dev` 阶段消费本地安装对齐 `ateng-boot:1.2.1-SNAPSHOT` 的快照版；合入 `main` 前随上游发版顺序 `ateng-boot:1.2.1 ➔ ateng-cloud:1.1.1 ➔ ateng-solid-server` 锁回正式版）。
- **`<modules>` 扩展为 9 个模块**（新增聚合模块 `ateng-solid-security` 与 `ateng-solid-cloud`，`ateng-solid-cloud/pom.xml` 作为聚合父 POM 声明 3 个微服务子壳）：
  1. `ateng-solid-common`
  2. `ateng-solid-system-api`
  3. `ateng-solid-security`
  4. `ateng-solid-system`
  5. `ateng-solid-auth`
  6. `ateng-solid-bootstrap`
  7. `ateng-solid-cloud`（`packaging=pom`，含子模块 `ateng-solid-cloud-gateway`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`）
- **`<dependencyManagement>` 严格声明顺序**（违反顺序将导致 `ateng-boot-*` 被 `ateng-cloud-bom` 传递降级回 `1.2.0`）：
  1. `io.github.atengk:ateng-boot-bom:${ateng-boot.version}` (`pom` / `import`)
  2. `io.github.atengk:ateng-cloud-bom:${ateng-cloud.version}` (`pom` / `import`)
  3. `org.springframework.boot:spring-boot-dependencies:${spring-boot.version}` (`pom` / `import`)
  4. 内部模块版本管理补充：`io.github.atengk:ateng-solid-security:${project.version}`

### 2.2 各新增与修改模块精确依赖清单

> **上游 POM 一手踩坑排雷**：
> - `ateng-cloud-gateway` 中 `ateng-cloud-nacos` 与 `spring-boot-starter-data-redis-reactive` 均为 `<optional>true</optional>`，网关壳**必须显式引入**；
> - `ateng-cloud-dubbo` 中 `org.apache.dubbo:dubbo-registry-nacos` 为 `<optional>true</optional>`，有 Nacos 服务发现的 Dubbo 壳（`cloud-auth`、`cloud-system`）**必须显式引入**，否则 `dubbo.registry.address: nacos://...` 将因缺少协议实现启动失败。

| 模块 | `packaging` | 显式声明核心依赖（除 `lombok`/`test` 外） | 关键构建插件 / 禁止项 |
| :--- | :---: | :--- | :--- |
| **`ateng-solid-security`** | `jar` | `ateng-solid-common`、`ateng-solid-system-api`、`ateng-boot-web`、`ateng-boot-satoken`、`org.springframework.boot:spring-boot-autoconfigure` (`optional=true`) | 零持久层、`ateng-boot-redis` 禁入、`ateng-cloud-*` 禁入 |
| **`ateng-solid-bootstrap`** | `jar` | 原有依赖 + **`ateng-solid-security`** | 保持 `build-info` + `repackage` |
| **`ateng-solid-cloud`** | `pom` | 仅声明 `<modules>`：`ateng-solid-cloud-gateway`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system` | 无业务代码与额外依赖 |
| **`ateng-solid-cloud-gateway`** | `jar` | `io.github.atengk:ateng-cloud-gateway`、`io.github.atengk:ateng-cloud-nacos`、`org.springframework.boot:spring-boot-starter-data-redis-reactive`、`org.apache.commons:commons-pool2`、`io.github.atengk:ateng-boot-observability`、`com.tngtech.archunit:archunit-junit5` (`test`) | `spring-boot-maven-plugin` (`build-info` + `repackage`)；禁 Servlet/WebMVC/Satoken/Sentinel/JDBC/业务核 |
| **`ateng-solid-cloud-auth`** | `jar` | `ateng-solid-auth`、`ateng-solid-security`、`ateng-cloud-nacos`、`ateng-cloud-dubbo`、`org.apache.dubbo:dubbo-registry-nacos`、`ateng-boot-observability`、`commons-pool2`、`caffeine`、`archunit-junit5` (`test`) | `spring-boot-maven-plugin` (`build-info` + `repackage`)；禁 `ateng-solid-system`、禁 JDBC/Flyway/S3/Gateway |
| **`ateng-solid-cloud-system`** | `jar` | `ateng-solid-system`、`ateng-solid-security`、`ateng-cloud-nacos`、`ateng-cloud-dubbo`、`org.apache.dubbo:dubbo-registry-nacos`、`ateng-boot-flyway`、`ateng-boot-observability`、`commons-pool2`、`caffeine`、`mysql-connector-j` (`runtime`)、`flyway-mysql` (`runtime`)、`software.amazon.awssdk:{s3,apache-client}` (`runtime`)、`h2` (`test`)、`archunit-junit5` (`test`) | `spring-boot-maven-plugin` (`build-info` + `repackage`)；禁 `ateng-solid-auth`、禁 WebFlux/Gateway |

### 2.3 `.gitignore` 增量规则 (`ateng-solid-server/.gitignore`)

因既有的 `**/application-local*.yml` 不匹配 `application-cloud-local.yml`，必须在 `.gitignore` `# Local sensitive config` 节补充：
```gitignore
**/application-cloud-local*.yml
**/application-cloud-local*.yaml
!**/application-cloud-local.example.yml
!**/application-cloud-local.example.yaml
```

---

## 3. 共享核增量改造与 `ateng-solid-security` 精确类规格

### 3.1 `ateng-solid-common`：零破坏共享 `101005` 错误码常量

- 修改 [SolidConstants.java](../../ateng-solid-common/src/main/java/io/github/atengk/solid/common/constant/SolidConstants.java)，新增跨模块共享常量：
  - `public static final int TENANT_UNAVAILABLE_CODE = 101005;`
  - `public static final String TENANT_UNAVAILABLE_MSG = "所属租户不存在、已停用或已过期，请联系平台管理员";`
- 修改 [AuthResultCode.java](../../ateng-solid-auth/src/main/java/io/github/atengk/solid/auth/result/AuthResultCode.java)，令 `TENANT_UNAVAILABLE(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG)` 直接引用单源常量（保留枚举项名、编码 `101005` 与文案 100% 不变），由单元测试双向断言一致性。

### 3.2 `ateng-solid-system-api`：新增 `OperateAuditCommand` 与扩展 `RemoteAuditLogService`

1. **新增 `io.github.atengk.solid.system.api.command.OperateAuditCommand`**（`@Data @Builder @NoArgsConstructor @AllArgsConstructor`，实现 `Serializable`，`@Serial private static final long serialVersionUID = 1L;`）：
   - 严禁直接携带底座枚举对象或任意 `Map<String, Object>` 穿透 Dubbo Strict Mode，故采用全纯 JDK 类型（`operateType` 传 `Integer`，`extraJson` 预序列化为 `String`）：

| 字段名 | Java 类型 | 说明与约束 |
| :--- | :--- | :--- |
| `eventId` | `String` | 全局唯一幂等标识（UUID 字符串） |
| `traceId` | `String` | 全链路追踪标识 |
| `tenantId` | `Long` | 生效租户主键（无法解析时由服务端兜底平台租户 `0L`） |
| `userId` | `Long` | 操作人用户主键（可空） |
| `userName` | `String` | 上下文兜底操作人名（服务端优先按主键回查真实 `username`） |
| `module` | `String` | 功能模块名称（如 `"个人中心"`） |
| `operateType` | `Integer` | 操作类型编码（对齐 `OperateTypeEnum.getCode()`，缺省时由服务端回落 `OTHER`） |
| `description` | `String` | 操作描述 |
| `requestMethod` | `String` | HTTP 请求方法 |
| `requestUrl` | `String` | 请求 URL 或路由模板 |
| `clientIp` | `String` | 客户端来源 IP |
| `operateLocation` | `String` | 操作归属地 |
| `browser` | `String` | 解析后浏览器名称与版本 |
| `os` | `String` | 解析后操作系统名称与版本 |
| `requestParams` | `String` | 已脱敏请求参数字符串 |
| `responseResult` | `String` | 已脱敏响应摘要字符串 |
| `status` | `Integer` | 执行状态（`0=成功`、`1=失败`，对齐 `LogStatusEnum`） |
| `costTime` | `Long` | 执行耗时（毫秒） |
| `errorMsg` | `String` | 原始或摘要异常信息（落库前服务端执行 SQL/堆栈脱敏） |
| `extraJson` | `String` | 扩展属性 JSON 字符串（可空） |
| `operateTime` | `LocalDateTime` | 操作发生时间 |

2. **修改 `RemoteAuditLogService`**：新增方法签名：
   - `void recordOperateLog(OperateAuditCommand cmd);`（空 `cmd` 静默返回，业务异常由服务端内部吞并记日志不回抛干扰主业务）。

### 3.3 `ateng-solid-security`（6 个类 · 自动装配）

包根：`io.github.atengk.solid.security`（同步注册 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`）。

| 类名（包：`io.github.atengk.solid.security`） | 职责与实现要点 | 构造器依赖 / 装配条件 |
| :--- | :--- | :--- |
| **`SolidUserRolePermissionLoader`** | 从 `ateng-solid-system` 原样迁入，实现 `UserRolePermissionLoader` 全部重载（隔离非 `admin` 体系、解析 `loginId` 与 `tenantId`） | `RemotePermissionService`；`@ConditionalOnBean(RemotePermissionService.class)` & `@ConditionalOnMissingBean(UserRolePermissionLoader.class)` |
| **`TenantHeaderSwitchValidatorImpl`** | 从 `ateng-solid-system` 原样迁入，实现 `TenantHeaderSwitchValidator`，校验 `ateng.solid.tenant.enabled` 与 `remoteTenantService.isTenantAvailable`，异常统一抛 `CommonBizResultCode.INVALID_TENANT_SWITCH` (`100002`) | `RemoteTenantService`、`SolidTenantProperties`；`@ConditionalOnBean(RemoteTenantService.class)` & `@ConditionalOnMissingBean(TenantHeaderSwitchValidator.class)` |
| **`TenantAvailabilityInterceptor`** | 从 `ateng-solid-auth` 迁入（实现 `HandlerInterceptor`），校验普通租户会话归属租户实时可用性，失效时立即 `LoginHelper.logout("admin")` 并抛 `new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG)` | `RemoteTenantService`、`SolidTenantProperties`；`@ConditionalOnBean(RemoteTenantService.class)` & `@ConditionalOnMissingBean` |
| **`SolidSecurityWebMvcConfigurer`** | 替换原 `AuthWebMvcConfigurer`，注册 `TenantAvailabilityInterceptor`（`order = 10`，拦截 `/admin/**`，排除 `/admin/auth/captcha`、`/admin/auth/login`、`/admin/auth/logout`） | `TenantAvailabilityInterceptor`；`@ConditionalOnWebApplication(SERVLET)` & `@ConditionalOnBean(TenantAvailabilityInterceptor.class)` |
| **`SolidOperateLogStorageProvider`** | 实现 `OperateLogStorageProvider`，将 `OperateLogModel` 安全转换为带 UUID `eventId` 的 `OperateAuditCommand`（`JsonUtil.toJsonString(model.getExtra())` 序列化扩展属性，`tenantId`/`userId` 非法数字安全回退 `0L`/`null` 并打 `WARN`），调用 `remoteAuditLogService.recordOperateLog(cmd)`；捕获 `RuntimeException` 仅记 `ERROR` 绝不阻断业务 | `RemoteAuditLogService`；`@ConditionalOnBean(RemoteAuditLogService.class)` & `@ConditionalOnMissingBean(OperateLogStorageProvider.class)` |
| **`SolidSecurityAutoConfiguration`** | `@AutoConfiguration`，以 `@ConditionalOnBean` 精确按需注册上述 5 个 Bean（无 Bean 冲突，保障局部 `@WebMvcTest`/极简切片测试不因缺 `Remote*Service` Bean 报错） | 无强绑定，全部 `@Bean` 独立条件装配 |

### 3.4 `ateng-solid-system` & `ateng-solid-auth` 净迁移与审计整合

1. **`ateng-solid-system`**：
   - **删除迁移类**：`SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl`、`SolidOperateLogStorageProvider`；
   - **增强 `RemoteAuditLogServiceImpl`**：
     - 新增幂等前缀 `public static final String OPERATE_EVENT_IDEMPOTENT_PREFIX = "audit:operate:";`（复用 `EVENT_IDEMPOTENT_TTL = 24h` 与独立 `ConcurrentLruCache<String, Boolean> localProcessedOperateEvents` 兜底）；
     - 实现 `recordOperateLog(OperateAuditCommand cmd)`：空校验 ➔ 按 `eventId` 走 `adaptiveRedisSupport.executeIdempotent` ➔ `TenantContextHolder.runWithTenant(effectiveTenantId, () -> DataPermissionContextHolder.runWithoutPermission(...))` ➔ `resolveRealUsername`（含非租户 `0` 回查平台租户 `0` 的超管账号）➔ 截断 + `SystemContextSupport.sanitizeAuditErrorMsg` 脱敏 ➔ 落库 `sysOperLogMapper.insert`（异常捕获记 `ERROR` 不外抛）。
2. **`ateng-solid-auth`**：
   - **删除迁移类**：`TenantAvailabilityInterceptor`、`AuthWebMvcConfigurer`（若无其他类留在 `auth.security`，该包仍保留 `AuthExceptionCustomizer`、`LoginLockedException`、`OpaqueSessionHandleCodec`）。
3. **存量单测迁移对照**：
   - `ArchitectureGuardTest` 规则 15 白名单改用 `io.github.atengk.solid.security.TenantAvailabilityInterceptor`；
   - `RemoteServicesIntegrationTest` 更新 `TenantHeaderSwitchValidatorImpl` 的包导入，并补充 `remoteAuditLogService.recordOperateLog` 幂等与跨租户超管用户名回查测试；
   - 将原 `system` 内 `SolidOperateLogStorageProviderTest` 拆分为：`system` 侧 `RemoteAuditLogServiceImplTest`（验证 `recordOperateLog` 幂等/回查/脱敏/容错）与 `security` 侧 `SolidOperateLogStorageProviderTest`（验证 `OperateLogModel -> OperateAuditCommand` 字段映射与异常隔离）。

---

## 4. 微服务三壳精确类清单与装配规格

### 4.1 `ateng-solid-cloud-gateway`（包根 `io.github.atengk.solid.cloud.gateway`）

| 类名 | 注解与职责 | 说明 |
| :--- | :--- | :--- |
| **`SolidCloudGatewayApplication`** | `@SpringBootApplication`；启动网关 WebFlux / Netty 服务 | 零业务代码、零自定义过滤器、`GatewayTenantSwitchValidator` 故意不实现（由下游权威复核） |

### 4.2 `ateng-solid-cloud-auth`（包根 `io.github.atengk.solid.cloud.auth`）

| 类名（包：`io.github.atengk.solid.cloud.auth`） | 注解与职责 | 关键细节 |
| :--- | :--- | :--- |
| **`SolidCloudAuthApplication`** | `@SpringBootApplication(scanBasePackages = "io.github.atengk.solid")`、`@ConfigurationPropertiesScan("io.github.atengk.solid")` | 扫描 `auth` 与 `common`，并自动触发 `ateng-solid-security` `AutoConfiguration` |
| **`config.CloudAuthDubboReferenceConfiguration`** | `@Configuration(proxyBeanMethods = false)`<br>`@ConditionalOnProperty(prefix = "ateng.solid.cloud.dubbo", name = "consumer-enabled", havingValue = "true", matchIfMissing = true)` | 以 `@Bean` 方法声明 4 个 `ReferenceBean<T>` 并标 `@DubboReference(check = false)`（零字段注入！）：<br>- `remoteUserServiceReferenceBean()`<br>- `remoteTenantServiceReferenceBean()`<br>- `remotePermissionServiceReferenceBean()`<br>- `remoteAuditLogServiceReferenceBean()`（附加 `@DubboReference(check = false, timeout = 3000, retries = 0)`）；<br>`group` 与 `version` 统一继承 `dubbo.consumer.{group,version}` 配置，不手写硬编码 |
| **`event.CloudDomainEventPublisher`** | `@Primary @Component`、`@RequiredArgsConstructor`；实现 `DomainEventPublisher` | 依赖 `ApplicationEventPublisher`、`RemoteAuditLogService` 与 `ObjectProvider<Executor>`（`applicationTaskExecutor`）：<br>- 构造 `LoginAuditCommand` 并经 `AsyncContext.wrap` 异步调用 `remoteAuditLogService.recordLoginAudit(cmd)`；<br>- 捕获所有 `RuntimeException` 仅记 `ERROR` 日志，绝不中断或覆盖主登录异常；<br>- `publishAfterCommit` 绑定 `TransactionUtil.executeAfterCommit`；非 `LoginAuditEvent` 事件透传至 `ApplicationEventPublisher` |

> 注：若 `cloud-auth` 测试期使用 `consumer-enabled=false` 启动 `@WebMvcTest`/`@SpringBootTest`，测试夹具可直接注册 Mockito `@MockitoBean`（或 `@MockBean`）提供 4 个 `Remote*Service` Bean，完全脱离 Dubbo 与 Nacos 运行全套认证测试。

### 4.3 `ateng-solid-cloud-system`（包根 `io.github.atengk.solid.cloud.system`）

| 类名（包：`io.github.atengk.solid.cloud.system`） | 注解与职责 | 关键细节 |
| :--- | :--- | :--- |
| **`SolidCloudSystemApplication`** | `@SpringBootApplication(scanBasePackages = "io.github.atengk.solid")`、`@ConfigurationPropertiesScan("io.github.atengk.solid")`、`@EnableDubbo(scanBasePackages = "io.github.atengk.solid.cloud.system.facade")` | 仅扫描 `facade` 包暴露 Dubbo 服务，业务 `Remote*ServiceImpl` 保持纯净 Spring Bean |
| **`facade.RemoteUserDubboFacade`** | `@DubboService`、`@RequiredArgsConstructor`；实现 `RemoteUserService` | 构造器注入 `RemoteUserService`（原生 `RemoteUserServiceImpl`）并 1:1 透传 8 个方法 |
| **`facade.RemoteTenantDubboFacade`** | `@DubboService`、`@RequiredArgsConstructor`；实现 `RemoteTenantService` | 构造器注入 `RemoteTenantService` 并 1:1 透传 3 个方法 |
| **`facade.RemotePermissionDubboFacade`** | `@DubboService`、`@RequiredArgsConstructor`；实现 `RemotePermissionService` | 构造器注入 `RemotePermissionService` 并 1:1 透传 4 个方法 |
| **`facade.RemoteAuditLogDubboFacade`** | `@DubboService`、`@RequiredArgsConstructor`；实现 `RemoteAuditLogService` | 构造器注入 `RemoteAuditLogService` 并 1:1 透传 `recordLoginAudit` 与 `recordOperateLog` |

---

## 5. 三壳五档 YAML 配置、环境变量契约与 `deploy/nacos/` 模板

### 5.1 公共防坑硬规则（三壳通用）

1. **`spring.config.import` 严禁写入 `application.yml`**：仅写入 `application-dev.yml` 与 `application-prod.yml`，确保 `test` Profile 物理不触碰 `application-cloud-local.yml` 与远端 Nacos Config。
2. **Nacos 客户端优先本地连接串**：在 `application-dev.yml` 中，本地文件导入序必须先于 `optional:nacos:...`：
   ```yaml
   spring:
     config:
       import:
         - "optional:file:./ateng-solid-cloud/application-cloud-local.yml"
         - "optional:file:../application-cloud-local.yml"
         - "optional:classpath:application-local.yml"
         - "optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}"
         - "optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}"
   ```
   `application-prod.yml` 仅导入 `optional:nacos:ateng-solid-common.yaml?...` 与 `optional:nacos:${spring.application.name}.yaml?...`。
3. **Dubbo 同机隔离防撞端口与协议注册隔离**：`cloud-auth` 与 `cloud-system` 必须统一配置：
   - `dubbo.application.qos-enable: false`（防止本机同启双进程争抢默认 `22222` QoS 端口）；
   - `dubbo.application.register-mode: interface`、`dubbo.registry.register-mode: interface`（`cloud-system` 另显式设置 `dubbo.application.protocol: tri`），防止 Dubbo 3.3 默认应用级发现向 Nacos `ateng-solid-cloud-system` 服务混入 `:30102` 实例导致网关 `lb://` HTTP 流量撞击 Triple 端口；
   - `dubbo.registry.{username,password}` 显式置顶传参（`parameters` 仅保留 `namespace`），避免含 `@` 等符号密码触发 Dubbo `ConfigValidationUtils` 参数格式告警；
   - `dubbo.registry.use-as-config-center: false`、`dubbo.registry.use-as-metadata-center: false`；
   - `dubbo.consumer.group: ${SOLID_DUBBO_GROUP:ateng-solid}`、`dubbo.consumer.version: ${SOLID_DUBBO_VERSION:1.0.0}`；
   - `ateng.cloud.dubbo.application.shut-wait: 10s`（经 `AtengDubboEnvironmentPostProcessor` 自动转为 `dubbo.application.shutwait=10000`）。

### 5.2 三壳核心配置差异矩阵

| 配置域 | `ateng-solid-cloud-gateway` | `ateng-solid-cloud-auth` | `ateng-solid-cloud-system` |
| :--- | :--- | :--- | :--- |
| **服务名与端口** | `ateng-solid-cloud-gateway` / `28100` (`prod`: `29100`) | `ateng-solid-cloud-auth` / `28101` (`prod`: `29101`) | `ateng-solid-cloud-system` / `28102` (`prod`: `29102`) / Triple `30102` |
| **Web / 停机基线** | `spring.main.web-application-type: reactive`<br>`server.shutdown: graceful`<br>`spring.lifecycle.timeout-per-shutdown-phase: 20s`<br>`ateng.cloud.nacos.drain-timeout: 5s` | Tomcat 基线 + `threads.virtual.enabled: true`<br>`spring.lifecycle.timeout-per-shutdown-phase: 25s`<br>`ateng.boot.web.shutdown.drain-timeout: 5s`<br>`ateng.cloud.nacos.drain-timeout: 5s`<br>`ateng.boot.async.await-termination: 15s` | 同 `cloud-auth`（补全 Multipart `5MB/10MB`、`operate-log`、`enum.endpoint-enabled: false`、`mybatis-plus` 全部基线） |
| **Nacos 连接默认** | `server-addr: ${SOLID_NACOS_SERVER:127.0.0.1:8848}`、`namespace: ${SOLID_NACOS_NAMESPACE:}`、`username: ${SOLID_NACOS_USERNAME:}`、`password: ${SOLID_NACOS_PASSWORD:}`、`discovery.group: ${SOLID_NACOS_GROUP:DEFAULT_GROUP}` | 同左侧；并设 `ateng.cloud.nacos.network.fail-on-loopback: ${SOLID_NACOS_FAIL_ON_LOOPBACK:false}`（`prod` 显式设为 `true`） | 同 `cloud-auth` |
| **Dubbo 配置** | 不引入 | `dubbo.application.register-mode: interface`、`dubbo.registry.{address: nacos://${spring.cloud.nacos.server-addr}, register-mode: interface, username, password}`、`consumer.check: false`、`ateng.cloud.dubbo.{retries: 0, timeout: 5000ms, exception.translate-consumer-rpc-exception: true, same-token.enabled: true}` | 同左侧另加：`dubbo.application.protocol: tri`、`dubbo.protocol.{name: tri, port: ${SOLID_DUBBO_PORT:30102}, serialization: fastjson2}`、`provider.{group: ${SOLID_DUBBO_GROUP:ateng-solid}, version: ${SOLID_DUBBO_VERSION:1.0.0}}`、`ateng.cloud.dubbo.same-token.{enabled: true, check: true}` |
| **CORS 策略** | `spring.cloud.gateway.globalcors`（`dev` 允许 `http://localhost:${SOLID_DEV_WEB_PORT:28000}` & `http://127.0.0.1:${SOLID_DEV_WEB_PORT:28000}`，`prod` 按 `${SOLID_CORS_ENABLED}`/`${SOLID_CORS_ALLOWED_ORIGINS}` 控制），交 `GatewaySecurityHeadersFilter` 去重并暴露 `X-*` 头 | `ateng.boot.web.cors.enabled: false`（`dev`/`prod` 均禁止下游再写跨域头） | `ateng.boot.web.cors.enabled: false` |
| **路由与鉴权** | 静态路由 `solid-auth` (`/admin/auth/**`)、`solid-system` (`/admin/system/**`)、`solid-storage-local` (`/storage/local/download`)；`dynamic-route.enabled: ${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}`；`sa-token.token-name: satoken`；`default-login-type: admin`；`login-type-mappings.admin: [/admin/**]`；`exclude-paths: [/admin/auth/captcha, /admin/auth/login, /storage/local/download]`；`same-token-enabled: true`、`sa-token-redis-dao-enabled: true`；`tenant.{allow-header: false, allow-super-admin-switch: true, platform-tenant-ids: ["0"], super-admin-roles: [super_admin]}` | `ateng.boot.satoken` 继承单体安全基线；`dev`/`prod` 开启 `same-token.{enabled: true, global-check: ${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}}`；`auth.captcha-enabled` 与 `session-handle-secret` 与单体一致 | 同 `cloud-auth` 的 Sa-Token 与 `Same-Token` 基线；外加 `mybatis-plus`（`data-permission: DENY_ALL`、`tenant.enabled: ${SOLID_TENANT_ENABLED:false}`、`ignore-tables` 同单体）、`storage` 与 `solid.{init,data-scope,user,cache}` |
| **Database & Flyway** | 无 | 无 | `${SOLID_DB_HOST}` / `${SOLID_DB_NAME:ateng_solid}` / `flyway.table: ${SOLID_FLYWAY_TABLE:flyway_schema_history}` |
| **可观测与探针** | 显式覆写 `show-details`（`prod: never`、`dev: always`）与 `info.env.enabled: false`、`info.build.enabled: true`；`readiness: readinessState,redis`；`endpoint.{enabled: true, hyphenated-path: false}`；`dev` 暴露 `health,info,prometheus,atengGateway`；`prod` 管理口 `29100` 绑定 `127.0.0.1` + `stealth-mode: true` 暴露 `${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,atengGateway,nacosService}` | `readiness: readinessState,redis`（无 `dynamicDatasource`）；`dev` 暴露 `health,info,prometheus,nacosService`；`prod` 管理口 `29101` 绑定 `127.0.0.1` + `stealth-mode: true` 暴露 `${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,preStop,nacosService}` | `readiness: readinessState,dynamicDatasource,redis`（排除 `storage`）；`dev` 暴露 `health,info,prometheus,nacosService`；`prod` 管理口 `29102` 绑定 `127.0.0.1` + `stealth-mode: true` 暴露 `${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,preStop,nacosService}` |
| **`test` 离线 Profile** | 排除 Redis 自动装配、`nacos.{discovery,config}.enabled: false`、`gateway.dynamic-route.enabled: false`、`gateway.security.sa-token-redis-dao-enabled: false`、`observability.health.{redis.enabled: false, cache-ttl: 0s}`、`readiness: readinessState` | 排除 Redis 自动装配、`nacos.{discovery,config}.enabled: false`、`dubbo.{registry.address: N/A, consumer.check: false}`、`ateng.cloud.dubbo.same-token.enabled: false`、`ateng.boot.satoken.same-token.{enabled: false, global-check: false}`、`readiness: readinessState` | 同 `cloud-auth` 另加：H2 `MODE=MySQL`、`flyway.enabled: true`、`dubbo.protocol.port: -1`、`ateng.cloud.dubbo.application.shut-wait: 0s`、`ateng.boot.{redis,storage,web.shutdown,web.ratelimit,web.idempotent}.enabled: false`、`readiness: readinessState,dynamicDatasource` |

### 5.3 新增微服务环境变量契约 (`SOLID_*`)

- **保留既有单体全部 `SOLID_*` 变量**（如 `SOLID_DB_*`、`SOLID_REDIS_*`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_AUTH_SESSION_HANDLE_SECRET`、`SOLID_S3_*`、`SOLID_TENANT_ENABLED`、`SOLID_ACTUATOR_*` 等）。
- **新增 / 分壳特化变量**：
  - `prod` 必填 Fail-Fast：`SOLID_NACOS_SERVER`（三壳生产禁止回退 `127.0.0.1:8848`；`cloud-gateway` `prod` 需 `SOLID_REDIS_{HOST,PASSWORD}`，**无需** `SOLID_DB_*` 与 `SOLID_S3_*`；`cloud-auth` `prod` 需 `SOLID_REDIS_*` 与 `SOLID_AUTH_SESSION_HANDLE_SECRET`，**无需** `SOLID_DB_*`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_S3_*`；`cloud-system` `prod` 需 `SOLID_DB_*`、`SOLID_REDIS_*`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_S3_*`）。
  - 带安全默认值变量：`SOLID_NACOS_NAMESPACE("")`、`SOLID_NACOS_GROUP(DEFAULT_GROUP)`、`SOLID_NACOS_USERNAME("")`、`SOLID_NACOS_PASSWORD("")`、`SOLID_NACOS_FAIL_ON_LOOPBACK(dev:false / prod:true)`、`SOLID_DUBBO_GROUP(ateng-solid)`、`SOLID_DUBBO_VERSION(1.0.0)`、`SOLID_DUBBO_PORT(30102)`、`SOLID_FLYWAY_TABLE(flyway_schema_history)`、`SOLID_DEV_WEB_PORT(28000)`、`SOLID_GATEWAY_PORT(28100)`、`SOLID_GATEWAY_MANAGEMENT_PORT(29100)`、`SOLID_AUTH_PORT(28101)`、`SOLID_AUTH_MANAGEMENT_PORT(29101)`、`SOLID_SYSTEM_PORT(28102)`、`SOLID_SYSTEM_MANAGEMENT_PORT(29102)`、`SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED(true)`、`SOLID_SAME_TOKEN_GLOBAL_CHECK(true)`。

### 5.4 `application-cloud-local.example.yml` 与 `deploy/nacos/` 模板清单

- `ateng-solid-cloud/application-cloud-local.example.yml`：一份脱敏模板（全大写占位符），涵盖 `SOLID_NACOS_*`、MySQL、Redis、S3、加密密钥与开关，供本地联调复制为 `.gitignore` 忽略的 `application-cloud-local.yml`。
- `ateng-solid-server/deploy/nacos/`（仅含全大写占位符 / `${SOLID_*}`，零真实凭据）：
  1. `ateng-solid-common.yaml`（公共 Redis 前缀、连接池基线、Nacos 元数据与 Dubbo 坐标、可观测公共脱敏基线）
  2. `ateng-solid-cloud-gateway.yaml`（网关安全覆写、动态路由开关、限流与 CORS 配置）
  3. `ateng-solid-cloud-auth.yaml`（认证开关、验证码、Same-Token 开关、会话超时）
  4. `ateng-solid-cloud-system.yaml`（数据源/Flyway、多租户开关、S3、加密与业务参数）
  5. `gateway-routes.json`（标准 `NacosRouteDefinitionRepository` JSON 数组格式路由定义，映射 `solid-auth`、 `solid-system`、`solid-storage-local`）

---

## 6. ArchUnit 双层守卫、离线单测与本地联调验收矩阵

### 6.1 ArchUnit 双层架构守卫详规

1. **共享核守卫（`ateng-solid-bootstrap` `ArchitectureGuardTest`）**：
   - **规则 16（新增）**：共享业务与安全核（`io.github.atengk.solid.{common,system.api,security,system,auth}..`）**严禁依赖** `org.springframework.cloud..`、`org.apache.dubbo..`、`io.github.atengk.cloud..`、`reactor..`、`org.springframework.web.reactive..` 以及任何启动壳包（`BOOTSTRAP_SCOPE`、`io.github.atengk.solid.cloud..`），附正反单点自检样本；
   - **规则 17（新增，或同 `16` 并列校验）**：`io.github.atengk.solid.security..` **严禁依赖** `io.github.atengk.solid.system..`（排除 `system.api`）、`io.github.atengk.solid.auth..`、持久层（`com.baomidou..`、`javax.sql..`、`org.springframework.jdbc..`）与 Redis（`org.springframework.data.redis..`、`org.redisson..`、`io.github.atengk.boot.redis..`）；
   - **联动更新**：规则 1（`auth` 禁止依赖 `system` 与 `security`）、规则 10（`system` 禁止依赖 `auth` 与 `security`）、规则 11（`common` 禁止依赖 `system`、`auth`、`security`、`BOOTSTRAP_SCOPE` 与 `cloud`）、规则 15 白名单路径更新为 `io.github.atengk.solid.security.TenantAvailabilityInterceptor`。
2. **Cloud 壳隔离守卫（`ateng-solid-cloud/{gateway,auth,system}` 各自 `*ArchitectureGuardTest`）**：
   - `cloud-gateway`：禁依赖 `jakarta.servlet..`、`org.springframework.web.servlet..`、`com.baomidou..`、`io.github.atengk.boot.{web,satoken,mybatisplus,flyway}..`、`io.github.atengk.cloud.{sentinel,seata,dubbo}..`、`io.github.atengk.solid.{common,system,auth,security}..`；禁写 `@RestController`/`@Controller`/`*Mapper`/字段注入/`@Value`/`@RefreshScope`；
   - `cloud-auth`：禁依赖 `io.github.atengk.solid.system..`（排除 `system.api`）、`com.baomidou..`、`org.flywaydb..`、`io.github.atengk.cloud.{gateway,sentinel,seata}..`；禁写业务 `@RestController`/`@Controller`/`*Mapper`/字段注入/`@Value`/`@RefreshScope`；
   - `cloud-system`：禁依赖 `io.github.atengk.solid.auth..`、`reactor..`、`org.springframework.web.reactive..`、`io.github.atengk.cloud.{gateway,sentinel,seata}..`；禁写业务 `@RestController`/`@Controller`/`*Mapper`/字段注入/`@Value`/`@RefreshScope`；**`@DubboService` 仅允许标注于 `..cloud.system.facade..` 包下类名以 `DubboFacade` 结尾的类中**。

### 6.2 离线 TDD 单测与集成测试规划（`mvn clean test -B -T 1C -nsu` 100% 自洽）

| 所属模块 | 测试类 | 核心必测断言 |
| :--- | :--- | :--- |
| **`common`/`auth`** | `TenantUnavailableCodeConsistencyTest` | 双向断言 `SolidConstants.TENANT_UNAVAILABLE_CODE == 101005` 与 `AuthResultCode.TENANT_UNAVAILABLE` 编码及文案完全一致 |
| **`security`** | `SolidSecuritySpiTest` & `SolidOperateLogStorageProviderTest` | 校验 4 个 SPI 转换/拦截/空集合兜底/非数字回退/异常吞并与 `AutoConfiguration` 条件按需装配（无持久层依赖） |
| **`system`** | `RemoteAuditLogServiceImplTest` | 校验 `recordOperateLog` 在脱离 HTTP 上下文下真实用户名查询（含超管切换回查租户 0）、`eventId` 幂等防重、`sanitizeAuditErrorMsg` SQL/堆栈脱敏与截断 |
| **`bootstrap`** | `ArchitectureGuardTest`、`RemoteServicesIntegrationTest` | 全 17 条 ArchUnit 规则 + 正反单点样本；增量校验 `RemoteAuditLogService#recordOperateLog` 落库全链路 |
| **`cloud-gateway`** | `GatewayArchitectureGuardTest`、`CloudGatewaySecurityAndObservabilityTest` | 1) ArchUnit 隔离守卫；2) `WebTestClient` 校验路由转发断言、`/admin/**` 无 Token 返回 `401`、白名单（`/admin/auth/login`/`/captcha`/`/storage/local/download`）放行 + 注入 `SA-SAME-TOKEN`、`super-admin-roles` 仅认 `super_admin` 剔除 `"admin"` 伪造切换、`C9` 在注入 `ReactiveStringRedisTemplate` 时自动装配 `ReactiveGatewaySaTokenRedisDao`、`C10` 主端口无 `/actuator/ateng-gateway` 旁路、`B28` 模拟 `prod` 未授权访问 `/actuator/atengGateway` 返回 `404`（`stealth-mode`） |
| **`cloud-auth`** | `CloudAuthArchitectureGuardTest`、`CloudAuthRuntimeAndAuditTest` | 1) ArchUnit 隔离守卫；2) 以 `@MockitoBean` 模拟 4 个 `Remote*Service` 拉起全上下文，验证 `B27` `SameTokenGlobalFilter` 对无 `SA-SAME-TOKEN` 入站请求返 `200+403`、携带合法头放行、`/actuator/**` 豁免、`CloudDomainEventPublisher` 异步调用 `recordLoginAudit` 与失败不阻断业务、`@OperateLog` 经 `SolidOperateLogStorageProvider` 投递 `recordOperateLog` |
| **`cloud-system`** | `CloudSystemArchitectureGuardTest`、`CloudSystemFacadeAndGuardTest` | 1) ArchUnit 隔离守卫（含 `@DubboService` 限 `facade`）；2) H2 + Flyway 拉起全上下文，验证 4 个 `*DubboFacade` 完整委托、直连触发 `TenantAvailabilityInterceptor` 抛 `101005`、`B27` `SameTokenGlobalFilter` 拦截与 `/storage/local/download` 携带网关 `SA-SAME-TOKEN` 放行、`readiness` 包含 `readinessState,dynamicDatasource` |

### 6.3 本地全链路联调实测验收规程（Nacos + MySQL + Redis + `admin-web`）

在完成离线全绿后，于本地真实中间件（MySQL + Redis + Nacos）执行 8 项端到端实测验证（结果须经本机运行观测，不伪造）：
1. 执行 `bash scripts/solid.sh --mode cloud start --build`，确认 `system ➔ auth ➔ gateway` 依次启动且各自 `/actuator/health/readiness` 返回 `200`；
2. 检查 Nacos 服务列表，确认 `ateng-solid-cloud-gateway`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`（及 Triple Provider 应用元信息）均健康注册，且同机启动无 `22222` QoS 端口冲突；
3. 检查 `admin-web`（`http://127.0.0.1:28000`）**零修改配置**直连网关 `28100`，完整完成验证码加载、超管登录、菜单路由与字典加载、`sys_user` CRUD 与头像上传预览（S3 及 `local` `/storage/local/download`）；
4. 执行 `ProfileController` 改资料/改密与 `OnlineSessionController` 踢人操作，核实 `sys_login_log` 与 `sys_oper_log` 经 Dubbo 异步 RPC 幂等落库且用户名真实；
5. 使用非平台超管或未携带 `SA-SAME-TOKEN` 直击 `http://127.0.0.1:28101/admin/auth/info` 与 `http://127.0.0.1:28102/admin/system/user/page`，确认 `B27` `SameTokenGlobalFilter` 立即返回 `code: 403` 零信任拦截；
6. 开启多租户模式，测试普通租户停用/过期直连 `cloud-system`（经网关合法代理）被 `TenantAvailabilityInterceptor` 踢出返回 `101005`，并测试超管合法切换与非法切租户返回 `100002` 且自身 `0` 会话不掉线；
7. 以 `prod` 配置验证三壳管理端口（`29100`/`29101`/`29102`）物理隔离与 `B28`/`B25` 未授权 `404` 隐身；
8. 执行 `bash scripts/solid.sh --mode cloud stop`，验证按 `gateway ➔ auth ➔ system` 逆序优雅停机，全程无异常报错且停机总耗时 `< 20s`。

---

## 7. 编排脚本 (`cloud.sh` / `solid.sh`) 与 CI/Release 多产物详规

### 7.1 `ateng-solid-server/scripts/cloud.sh`（新增）

- **子命令与目标**：`start | stop | restart | status | logs | build | check | help`，目标参数 `[all|system|auth|gateway]`（默认 `all`）。
- **核心参数**：`-p, --profile <dev|prod>`（默认 `dev`）、`--env-file <path>`、`--skip-env-check`、`--build`、`--clean`、`--with-tests`、`--force`、`--timeout <sec>`（默认 `90` 分阶段）、`--stop-timeout <sec>`（默认 `25`）、`-f, --follow`、`-n, --lines`、`--error`、`--log-dir`、`--pid-dir`；与 `server.sh` 复用一致的 Windows MSYS2 (`netstat` / `ps -W` / `taskkill`) 与 Linux (`lsof`/`ss` / `kill -TERM`) 双平台进程树管理能力及 `SOLID_*` Windows 用户环境变量兜底。
- **启动与就绪顺序**：
  - `check` / `start` 校验 Java 21+、各壳对应 `application-cloud-local.yml`（或 `prod` 必填环境变量）以及 Nacos 地址可达性（TCP 端口探测 `${SOLID_NACOS_SERVER:-127.0.0.1:8848}`，不可达时提前明确中文报错退出）；
  - 当目标为 `all` 时严格按 **`system` (`28102`/管理口 + Triple `30102`) ➔ `auth` (`28101`/管理口) ➔ `gateway` (`28100`/管理口)** 串联拉起，每个服务等待 `http://<host>:<mgmtPort>/actuator/health/readiness` 返回 `HTTP 200`（无 `curl` 时回退端口监听）后再启下一节点；
  - 进程状态隔离文件：`cloud-{system,auth,gateway}.pid`、`cloud-{system,auth,gateway}.meta`、`cloud-{system,auth,gateway}.log`。
- **停止顺序**：当目标为 `all` 时按 **`gateway` ➔ `auth` ➔ `system`** 逆序优雅停止，防止在途网关流量或 Auth RPC 撞击已提前下线的下游服务。

### 7.2 `ateng-solid/scripts/solid.sh` 与 `.github/workflows/{ci,release}.yml`

- **`scripts/solid.sh`**：
  - 新增 `--mode <monolith|cloud>`（默认 `monolith`，兼容环境变量 `SOLID_SERVER_MODE`）；
  - `monolith` 模式行为 100% 不变，直接调用 `ateng-solid-server/scripts/server.sh`；
  - `cloud` 模式下：`server` 子命令透传委派至 `ateng-solid-server/scripts/cloud.sh`，`all` 模式支持先调 `cloud.sh`（支持 `start|stop|restart|status|logs|build|check`）再协同 `admin-web`；单端端口冲突校验明确提示 `--mode cloud` 下多壳端口由环境变量或默认规划管理。
- **`.github/workflows/ci.yml`**：
  - 现有 `bash -n scripts/*.sh` 与 `mvn clean test -B -T 1C -nsu` 将自动纳管新增的 `cloud.sh` 与 9 模块测试；`foundation-lock-guard` 扫描全仓库所有 `pom.xml` 已同时拦截 `<ateng-boot.version>` 与 `<ateng-cloud.version>` `-SNAPSHOT`。
- **`.github/workflows/release.yml`**：
  - `build-artifacts` 阶段全模块执行 `mvn clean package -DskipTests -B -T 1C -nsu` 后，统一采集 4 个可执行宿主目录的 Fat JAR 至 `dist/` 并排除 `*.jar.original`、`*-sources.jar`、`*-javadoc.jar`：
    1. `ateng-solid-bootstrap/target/*.jar`
    2. `ateng-solid-cloud/ateng-solid-cloud-gateway/target/*.jar`
    3. `ateng-solid-cloud/ateng-solid-cloud-auth/target/*.jar`
    4. `ateng-solid-cloud/ateng-solid-cloud-system/target/*.jar`
  - 统一计算并归档 `dist/checksums.txt`。

---

## 8. `Spec 5` 工单拆解与 `blockedBy` 依赖链（已在 GitHub 创建）

全部实现工单集中创建于 [`atengk/ateng-solid`](https://github.com/atengk/ateng-solid/issues)，并已绑定至父规格单 [`#79`](https://github.com/atengk/ateng-solid/issues/79) 及原生 `blockedBy` 阻塞链（标签均为 `ready-for-agent`）：

| 编号 | GitHub Issue | 工单标题 | 依赖前置 (`blockedBy`) | 核心交付范围 |
| :---: | :---: | :--- | :---: | :--- |
| **T1** | [`#80`](https://github.com/atengk/ateng-solid/issues/80) | `[server] Spec 5.1: 扩展系统审计契约、抽取共享安全护栏模块并升级 ArchUnit 守卫` | —（可立即开工） | `common` 共享 `101005`、`system-api` `OperateAuditCommand` + `RemoteAuditLogService#recordOperateLog`、`ateng-solid-security`（4 SPI + 自动装配）、`RemoteAuditLogServiceImpl` 整合、迁移清理与 `ArchitectureGuardTest` 第 16~17 条 + TDD 单测 |
| **T2** | [`#81`](https://github.com/atengk/ateng-solid/issues/81) | `[server] Spec 5.2: 引入 ateng-cloud-bom 并落地微服务系统启动壳（Dubbo 门面与隔离守卫）` | `#80` | 根 `pom.xml` BOM 序与 `.gitignore`、`ateng-solid-cloud` 聚合 POM、`cloud-system`（4 Facade、五档 YAML、`B27`/`B25` 适配、停机收口）及隔离与集成测试 |
| **T3** | [`#82`](https://github.com/atengk/ateng-solid/issues/82) | `[server] Spec 5.3: 落地微服务认证启动壳（Dubbo 消费装配与零 MQ 异步审计桥）` | `#80`, `#81` | `cloud-auth`（`CloudAuthDubboReferenceConfiguration`、`CloudDomainEventPublisher`、五档 YAML、去库 `readiness`、`B27`/`B25` 适配）及隔离与切片集成测试 |
| **T4** | [`#83`](https://github.com/atengk/ateng-solid/issues/83) | `[server] Spec 5.4: 落地边缘零信任网关启动壳（B28/C9/C10 适配、路由与 CORS 收敛）` | `#81` | `cloud-gateway`（静态保底路由 + Nacos 动态路由、`super_admin` 剔除 `"admin"`、`globalcors`、`B28`/`C9`/`C10` 五档 YAML）及 WebFlux 安全测试 |
| **T5** | [`#84`](https://github.com/atengk/ateng-solid/issues/84) | `[server] Spec 5.5: 沉淀 Nacos 标准配置集模板与本地三壳共享配置样例` | `#81`, `#82`, `#83` | `deploy/nacos/` 5 份模板与 `ateng-solid-cloud/application-cloud-local.example.yml`（全大写占位符零密文验证） |
| **T6** | [`#85`](https://github.com/atengk/ateng-solid/issues/85) | `[fullstack] Spec 5.6: 交付微服务编排脚本、联动根仓双模式入口并升级多产物发布流水线` | `#81`, `#82`, `#83` | `scripts/cloud.sh`、`scripts/solid.sh` `--mode` 扩展、`release.yml` 4 枚 Fat JAR + `checksums.txt`、`bash -n` 语法检查 |
| **T7** | [`#86`](https://github.com/atengk/ateng-solid/issues/86) | `[fullstack] Spec 5.7: 完成双态离线与本地全链路联调验收并 1:1 沉淀 Spec 5 模块文档与索引` | `#84`, `#85` | 离线全模块回归 + 本地 Nacos/MySQL/Redis/`admin-web` 8 项实测、补齐模块五维 `README.md`/`llms.txt` 与 10 项保真自检（仅留 `#37` 待统一发版封版） |

---

## 9. 阶段收口与锁版前置入口

- **当前 `dev` 实施收口**：`Spec 5` 全部 7 张实现工单（[`#80`](https://github.com/atengk/ateng-solid/issues/80) ➔ `#81` ➔ `#82`/`#83` ➔ `#84`/`#85` ➔ `#86`）已在 `dev` 分支完成 TDD 编码、双层 ArchUnit 守卫、离线全模块测试、本地 8 场景全链路验收及 1:1 文档沉淀；
- **最终锁版关单入口**：仅保留总跟踪单 [`#37`](https://github.com/atengk/ateng-solid/issues/37)，待按 **`ateng-boot` ➔ `ateng-cloud` ➔ `ateng-solid-server`** 顺序完成正式版发布、移除 `-SNAPSHOT` / `file:.yalc` 并合入 `main` 后收口关闭。
