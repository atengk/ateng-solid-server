# 工程配置基线与 ArchUnit 架构守卫规格 (configuration-and-archunit-spec.md)

> **适用范围**：`ateng-solid-server` Maven 依赖管理、多环境 YAML 配置规范及测试期架构红线校验。

---

## 1. Maven POM 依赖边界与版本基线

- **无父 POM 锁死**：根 `pom.xml` 不继承外部 `spring-boot-starter-parent`，通过 `<dependencyManagement>` 顺序导入：
  1. `io.github.atengk:ateng-boot-bom`（`1.2.0` 基线；当前 `dev` 分支协同联调 `1.2.1-SNAPSHOT`，覆盖 `B14~B28` 增量修复）；
  2. `io.github.atengk:ateng-cloud-bom`（`1.1.0` 基线；当前 `dev` 分支协同联调 `1.1.1-SNAPSHOT`，覆盖 `C7~C10` 增量修复）；
  3. `org.springframework.boot:spring-boot-dependencies:3.3.13`。
  > **并存期 BOM 顺序铁律**：在同仓并列挂载 `ateng-solid-cloud/*` 微服务启动壳引入 `ateng-cloud-bom` 时，**必须保证 `ateng-boot-bom` 声明在 `ateng-cloud-bom` 之前**，防止传递 BOM 覆写高版本 `ateng-boot`。
- **5 模块共享核 + 双态启动壳编译期依赖锁死矩阵**：

| 模块 | 允许依赖的内部模块 | 允许依赖的外部/底座 Starter | 绝对禁令 |
| :--- | :--- | :--- | :--- |
| `ateng-solid-common` | 无 | `ateng-boot-core`、`jakarta.validation-api`、`lombok` | 禁 Web / MyBatis-Plus / Redis / Cloud |
| `ateng-solid-system-api` | `common` | `jakarta.validation-api`、`lombok` | 禁 Web / MyBatis-Plus / Redis / Feign / Dubbo / Entity / `Result<T>` |
| `ateng-solid-security` | `common`、`system-api` | `ateng-boot-web`、`ateng-boot-satoken`、`spring-boot-autoconfigure` (`optional`) | 禁持久层（`com.baomidou..`、`javax.sql..`、`spring-jdbc`）、Redis、`system`、`auth`、`ateng-cloud-*` |
| `ateng-solid-system` | `common`、`system-api` | `ateng-boot-{web,mybatis-plus,redis,satoken,excel,storage}` | 禁 `ateng-boot-all`、`ateng-cloud-*`、禁反向依赖 `auth` 与 `security` |
| `ateng-solid-auth` | `common`、`system-api` | `ateng-boot-{web,redis,satoken}` | 禁依赖 `ateng-solid-system` 实现、`security` 与任何持久层依赖 |
| `ateng-solid-bootstrap` | `auth`、`system`、`security` | `ateng-boot-flyway`、`ateng-boot-observability`、`commons-pool2`、`caffeine`、`flyway-mysql` (`runtime`)、`software.amazon.awssdk:{s3,apache-client}` (`runtime`)、MySQL/H2、Test/ArchUnit | 禁编写业务 Controller / Service / Mapper；禁向业务与安全核传递或引入观测/Cloud 编译依赖 |
| `ateng-solid-cloud-gateway` | 无（零业务/安全核） | `ateng-cloud-gateway`、`ateng-cloud-nacos`、`spring-boot-starter-data-redis-reactive`、`commons-pool2`、`ateng-boot-observability` | 禁 Servlet/MVC/JDBC/MyBatis/`dubbo`/`sentinel`/`seata`/业务核 |
| `ateng-solid-cloud-auth` | `auth`、`security` | `ateng-cloud-{nacos,dubbo}`、`ateng-boot-observability`、`commons-pool2`、`caffeine` | 禁 `system`、JDBC/MyBatis/Flyway、`gateway`/`sentinel`/`seata`、业务 `*Controller`/`*Mapper` |
| `ateng-solid-cloud-system` | `system`、`security` | `ateng-cloud-{nacos,dubbo}`、`ateng-boot-{flyway,observability}`、`commons-pool2`、`caffeine`、JDBC/MySQL/S3 | 禁 `auth`、WebFlux、`gateway`/`sentinel`/`seata`、业务 `*Controller`/`*Mapper` |

### 1.1 模块精确包拓扑与原语归属矩阵（`Spec 5` 扩展态）

| 模块 | 根包与子包结构 | 核心归属原语 / 契约 / 组件 |
| :--- | :--- | :--- |
| **`ateng-solid-common`** | `io.github.atengk.solid.common.`<br>`{constant, result, enums, validator, event, spi.auth, properties}` | `SolidConstants`（含跨壳共享 `TENANT_UNAVAILABLE_CODE = 101005`）、`CommonBizResultCode`（`100xxx`）、`CommonStatusEnum`、`LogStatusEnum`、`PasswordPolicyValidator`、`DomainEvent` / `DomainEventPublisher` / `SpringDomainEventPublisher` / `LoginAuditEvent`、`AuthGrantHandler` SPI（`AuthGrantCommand`/`AuthenticatedPrincipal`）、`SolidTenantProperties`（`ateng.solid.tenant`） |
| **`ateng-solid-system-api`** | `io.github.atengk.solid.system.api.`<br>`{result, enums, service, dto, command}` | `SystemResultCode`（`102xxx`）、`DataScopeType`、`MenuTypeEnum`、`ConfigTypeEnum`、`VisibleStatusEnum`、4 个纯 Java `Remote*Service` 契约接口（17 方法，含 `recordOperateLog`）及 10 个跨模块裸 DTO/Command（含 `OperateAuditCommand`；严禁 Web/ORM/RPC 注解与 `Result<T>`） |
| **`ateng-solid-security`** | `io.github.atengk.solid.security` | `SolidSecurityAutoConfiguration`（`AutoConfiguration.imports` 按 `@ConditionalOnBean` 装配）、`SolidUserRolePermissionLoader`、`TenantHeaderSwitchValidatorImpl`、`TenantAvailabilityInterceptor`、`SolidSecurityWebMvcConfigurer`、`SolidOperateLogStorageProvider`（零持久层、零 Redis 直接依赖） |
| **`ateng-solid-auth`** | `io.github.atengk.solid.auth.`<br>`{result, properties, controller, service, grant, security, vo, request}` | `AuthResultCode`（`101xxx`，`TENANT_UNAVAILABLE` 引用共享 `101005` 常量）、`SolidAuthProperties`（`ateng.solid.auth`）、`PasswordAuthGrantHandler`、`AuthService`、个人中心与在线会话控制器及认证防爆破/句柄组件（零持久层、零存储依赖） |
| **`ateng-solid-system`** | `io.github.atengk.solid.system.`<br>`{properties, bootstrap, controller, service, mapper, entity, listener, security, support, ...}` | `SolidSystemProperties`、`SuperAdminBootstrapper`、`TenantConfigConsistencyValidator`、`RbacPrivilegeGuard`、`AdaptiveRedisSupport`、`Remote*ServiceImpl`（含 `RemoteAuditLogServiceImpl` 单源幂等双审计落库）、`LoginAuditEventListener`、`SolidDataPermissionHandler`、业务控制器/服务/Mapper 与 `db/migration/system/{mysql,postgresql,common}/` |
| **`ateng-solid-bootstrap`** | `io.github.atengk.solid` | `SolidApplication`、五档 `application*.yml` 双模基线、离线 `ArchitectureGuardTest`（17 条全球守卫） |
| **`ateng-solid-cloud/*`** | `io.github.atengk.solid.cloud.{gateway,auth,system}` | `SolidCloudGatewayApplication`（零自定义过滤器）；`SolidCloudAuthApplication` + `CloudAuthDubboReferenceConfiguration`（4 `@Bean @DubboReference`）+ `@Primary CloudDomainEventPublisher`；`SolidCloudSystemApplication`（`BeanFactoryPostProcessor` 剔除 Facade 注入候选）+ 4 个 `@DubboService *DubboFacade`；三壳五档 YAML（`dubbo.{application,registry}.register-mode: interface`、`protocol: tri`）与各自 `*ArchitectureGuardTest` |

### 扩展模块可插拔装配约定 (`ateng-solid-ext-*` / `ateng-solid-biz-*`)
- **只向内依赖**：扩展模块仅允许依赖 `ateng-solid-common`、`ateng-solid-system-api`（及自身业务所需的 `ateng-boot-*` Starter），**严禁依赖或篡改 `ateng-solid-system` / `ateng-solid-auth` 实现模块**；
- **AutoConfiguration 插拔**：通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` + `@ConditionalOnProperty` 自注册 Bean，增减 `bootstrap` POM 依赖即可无侵入完成模块启停；
- **白名单与枚举汇聚**：扩展模块通过实现 `SaTokenWhitelistProvider` 与 `@IBaseEnum` 自动接入安全防线和枚举端点，无需修改内核 YAML 配置。

---

## 2. 多环境分层配置文件约定 (`ateng-solid-bootstrap`)

| 文件 | 是否入库 | 用途与关键基线配置 |
| :--- | :---: | :--- |
| `application.yml` | 是 | 全局公共基线：① 容器与并发：Tomcat（`uri-encoding: UTF-8`、gzip ≥2KB、`accept-count: 200`、`max-connections: 8192`、`connection-timeout: 15s`、`keep-alive-timeout: 30s`）、`server.shutdown: graceful`（`20s` 相位超时）、Java 21 虚拟线程、`logging.charset.{console,file}=UTF-8`、Jackson `GMT+8`、Multipart `5MB/10MB`；② 中间件公共超时与保活：HikariCP（`connection-timeout=10000ms`、`validation-timeout=3000ms`、`idle-timeout=10m`、`max-lifetime=28m`、`keepalive-time=5m`）、Redis（`connect-timeout: 5s`、`timeout: 3s`、`key-prefix: ${SOLID_REDIS_KEY_PREFIX:solid:}`）、Redisson NAT 心跳 `ping-connection-interval=30s` & 看门狗 `30s`、两级缓存 `ateng.boot.redis.two-level.enabled=true`（`satoken:permissions` `5000/5m/30m`、`dict` `2000/5m`、`config` `5000/5m`）；③ 运行与可观测治理：`management`（暴露 `health,info,prometheus`、开 `probes`、`liveness=livenessState,ping`、`readiness=readinessState,dynamicDatasource,redis` 排除 `storage`、`health.db.enabled=false`、`info.env=false`/`info.build=true`）、`ateng.boot.core.{logging,slow-alert}`、`ateng.boot.web.{trace,shutdown(actuator-endpoint-enabled:true,mvc-endpoint-enabled:false),slow-request(exclude-urls:[/actuator/pre-stop]),payload-log:false,operate-log,security-headers,enum,ratelimit(key-prefix:${SOLID_REDIS_KEY_PREFIX:solid:}rate_limit:,fail-open:true),idempotent(enabled:true,key-prefix:${SOLID_REDIS_KEY_PREFIX:solid:}idempotent:,fail-open:true)}`、`ateng.boot.observability.{health.cache-ttl:15s,security.whitelisted-endpoints:[health,info,prometheus]}`、`ateng.boot.async` 主虚拟线程停机等待与 `password-hash` 专用平台池（`4~6/1000`）、Sa-Token 安全基线、MyBatis-Plus（`block-attack`/`pagination:500`/`slow-sql:1s`/`data-permission:DENY_ALL`/多租户忽略表）、S3+Guard 存储基线 |
| `application-dev.yml` | 是 | 本地开发 Profile：独占声明 `spring.config.import: optional:classpath:application-local.yml`；Hikari（`2~10`，10s 泄漏探测）、Lettuce（`2~8`）与 Redisson（`threads=4, netty=4, pool=16, min-idle=4`）；`async.concurrency-limit=64`；`satoken.token.active-timeout=2h`；`management.endpoint.health` 全组 `show-details: always` 与指标标签 `env: dev`；开启 `sql-log`（脱敏美化）、`web.log`、`cors`（`localhost` / `${SOLID_DEV_WEB_PORT:28000}`）与 `io.github.atengk.solid: DEBUG` 日志 |
| `application-test.yml` | 是 | 离线测试 Profile：H2 `MODE=MySQL`（并启用 `ateng.boot.flyway.vendor.resolve-h2-compatibility-mode=true` 支持 `MODE=PostgreSQL` 专项测试）、Hikari（`1~5`，关闭 keepalive 与泄漏探测）、启用 Flyway（`spring.flyway.enabled=true`）、排除 Spring Redis 自动装配并关闭 Redis/Storage/Shutdown（`0s`）/CORS/SQL-Log/Web 限流与全局默认幂等（`ateng.boot.web.{ratelimit,idempotent}.enabled=false`）、开启健康详情 `always` 并收敛 `readiness=readinessState,dynamicDatasource`（`cache-ttl=0s`、关闭 `observability.health.{redis,storage}`、`metrics.common-tags.env=test`）、配置测试桩超管凭据与测试桩密钥，**物理隔离 `application-local.yml`** |
| `application-prod.yml` | 是 | 生产环境 Profile（零默认值 Fail-Fast）：强制外部注入 `SOLID_DB_{URL,USERNAME,PASSWORD}`（`SOLID_DB_DRIVER` 默认留空由 Spring Boot 自动识别）、`SOLID_REDIS_{HOST,PASSWORD}`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_AUTH_SESSION_HANDLE_SECRET`、`SOLID_S3_{ENDPOINT,BUCKET,ACCESS_KEY,SECRET_KEY}`；`flyway.enabled=${SOLID_FLYWAY_ENABLED:false}`；`management` 物理双端口隔离（`${SOLID_MANAGEMENT_PORT:29100}` + `${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}`、默认暴露 `health,info,prometheus,preStop`、`show-details=${SOLID_ACTUATOR_SHOW_DETAILS:never}`）与 `ateng.boot.observability`（`env=prod`、404 `stealth-mode: true`、`token`、`allowed-ip-ranges`、`trusted-proxies`）；Hikari（`5~20` + 30s 泄漏探测）、Lettuce（`4~16`）、Redisson（`8~32`，自适应线程）；`async.concurrency-limit=256`；开启 `ateng.boot.core.logging.file` 异步双文件滚动归档（`100MB/30天/10GB`）；显式禁用 `sql-log`/`payload-log`/`springdoc`/`knife4j`/`h2.console` 与通配 CORS，保留异步脱敏 `slow-sql`、`slow-request` 与 `login-defense` |
| `application-local.example.yml` | 是 | 脱敏占位符模板（MySQL 8.4 LTS / PostgreSQL 15+ 统一切替至 `SOLID_DB_URL`、Redis 8.x、连接池 `${SOLID_*}` 可选覆盖、S3/RustFS、密钥、`SOLID_TENANT_ENABLED` 及可选 `local` 存储注释；**零明文真实主机/凭据**） |
| `application-local.yml` | **否（`.gitignore`）** | 开发者本地覆盖文件（仅随 `dev` 或显式 `local` Profile 加载），存放 `${SOLID_*}` 映射或本机直连参数 |

### 生产与本地环境关键变量契约（`${SOLID_*}`）
- **Fail-Fast 强凭据（`prod` 必填，无默认值）**：`SOLID_DB_URL`、`SOLID_DB_USERNAME`、`SOLID_DB_PASSWORD`、`SOLID_REDIS_HOST`、`SOLID_REDIS_PASSWORD`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_AUTH_SESSION_HANDLE_SECRET`、`SOLID_S3_ENDPOINT`、`SOLID_S3_BUCKET`、`SOLID_S3_ACCESS_KEY`、`SOLID_S3_SECRET_KEY`。
- **可调参数（带安全默认值）**：`SOLID_SERVER_PORT(28100)`、`SOLID_DEV_WEB_PORT(28000)`、`SOLID_DB_DRIVER(空，按 JDBC URL 自动探测)`、`SOLID_DB_POOL_{MIN,MAX}`、`SOLID_DB_{CONNECTION_TIMEOUT,VALIDATION_TIMEOUT,IDLE_TIMEOUT,MAX_LIFETIME,KEEPALIVE_TIME,LEAK_DETECTION}_MS`、`SOLID_REDIS_{PORT,DATABASE,KEY_PREFIX}`、`SOLID_REDIS_POOL_{MAX,MAX_IDLE,MIN_IDLE,MAX_WAIT}`、`SOLID_REDISSON_{THREADS,NETTY_THREADS,POOL_MAX,POOL_MIN}`、`SOLID_FLYWAY_ENABLED(prod:false / local:true)`、`SOLID_LOG_{FILE_ENABLED,PATH,MAX_FILE_SIZE,MAX_HISTORY,TOTAL_SIZE_CAP}`、`SOLID_ASYNC_CONCURRENCY_LIMIT(256)`、`SOLID_CORS_{ENABLED,ALLOWED_ORIGINS}`、`SOLID_STORAGE_TYPE(s3)`、`SOLID_S3_{PATH_STYLE,AUTO_CREATE_BUCKET}`、`SOLID_MANAGEMENT_PORT(29100)`、`SOLID_MANAGEMENT_ADDRESS(127.0.0.1)`、`SOLID_ACTUATOR_EXPOSURE_INCLUDE(health,info,prometheus,preStop)`、`SOLID_ACTUATOR_SHOW_DETAILS(never)`、`SOLID_ACTUATOR_TOKEN(空)`、`SOLID_ACTUATOR_ALLOWED_IPS(127.0.0.1,::1)`、`SOLID_TRUSTED_PROXIES(空)`、`SOLID_TENANT_ENABLED(false)`、`SOLID_AUTH_CAPTCHA_ENABLED(true)`、`SOLID_INIT_ENABLED(true)`、`SOLID_INIT_SUPER_ADMIN_PASSWORD(空)`。

### 业务扩展配置收口 (`ateng.solid.*`)
- 按模块域内聚为 3 个强类型 `@ConfigurationProperties` 类（时间用 `Duration`，容量用 `DataSize`），**严禁**在业务类上使用 `@RefreshScope` 或 `@Value`：
  1. `SolidTenantProperties`（`common`，前缀 `ateng.solid.tenant`）：`enabled = false`、`statusCacheTtl = Duration.ofSeconds(60)`；
  2. `SolidAuthProperties`（`auth`，前缀 `ateng.solid.auth`）：`captchaEnabled = true`、`sessionHandleSecret = ""`（单机留空自动随机生成 32B 密钥并 `WARN`，集群须配置统一密钥）；
  3. `SolidSystemProperties`（`system`，前缀 `ateng.solid`）：`init.{enabled = true, superAdminUsername = "superadmin", superAdminNickname = "超级管理员", superAdminPassword = ""}`、`dataScope.maxDeptInSize = 1000`、`user.{importMaxRows = 500, maxConcurrentImports = 2, importFeedbackTtl = Duration.ofMinutes(15)}`、`cache.{dictTtl = Duration.ofMinutes(30), configTtl = Duration.ofMinutes(30)}` 等系统参数。

### 增量底座本地联调与双阶锁版门禁（`ADR-0004`）
- `B14~B28` 与 `C7~C10`（含 `ateng-boot#1171~#1175`、`#1185~#1187` 等与 `ateng-cloud#207~#210`）均已在上游 `dev` 闭环关单；本地遵循 [`foundation-first-gate.md`](../agents/foundation-first-gate.md) 双阶门禁：允许在 `dev` 分支消费 `1.2.1-SNAPSHOT` / `1.1.1-SNAPSHOT` 推进编码、完成 `Spec 5` 微服务协同改造与全链路联调验收并关单，**向 `main` 合入与正式发版前须待 `ateng-boot` 与 `ateng-cloud` 发布递进正式版并锁回正式版本号**（`#37` 跟踪；`pre-commit` / `pre-push` 与 CI 守卫阻塞未锁版合入 `main`）。

---

## 3. ArchUnit 自动化架构红线 (`ArchitectureGuardTest` · 17 条共享守卫 + 3 套 Cloud 壳守卫)

所有规则及正负单点自检样本在 `ateng-solid-bootstrap`（17 条全局守卫）与 `ateng-solid-cloud/{gateway,auth,system}`（各自 `*ArchitectureGuardTest`）离线单元测试套件中强制执行（CI 必过）：

1. **模块物理边界守卫（`auth` 隔离）**：`..solid.auth..` 包中的任何类 **严禁** 访问 `..solid.system..` 实现包（仅允许访问 `..solid.system.api..` 与 `..solid.common..`）及 `..solid.security..`。
2. **契约层纯净守卫（`system-api` 零框架污染）**：`..solid.system.api..` 包中的任何类 **严禁** 访问 Spring Web (`org.springframework.web..`)、MyBatis-Plus (`com.baomidou..`)、OpenFeign (`org.springframework.cloud.openfeign..`)、Dubbo (`org.apache.dubbo..`) 或 Servlet API (`jakarta.servlet..`)。
3. **现代 Java 21 依赖注入守卫**：全仓库业务类 **严禁** 在字段上使用 `@Autowired` 或 `@Resource`（强制构造器注入 / `@RequiredArgsConstructor`）。
4. **Controller 零 Entity 泄漏守卫**：标注 `@RestController` / `@Controller` 的所有公开方法参数与返回值（含泛型参数）**严禁**出现 `..entity..` 包中的持久化实体类。
5. **启动模块纯净守卫**：`ateng-solid-bootstrap` 根装配包及子包不承载业务 `*Mapper` 或业务 `@RestController`/`@Controller`。
6. **Service 零 Servlet 耦合守卫**：`..solid..service..` 包中的任何类 **严禁** 依赖 `jakarta.servlet..`（保障双装配与虚拟线程/异步可测性）。
7. **Mapper 零逆向依赖守卫**：`..solid..mapper..` 包中的任何类 **严禁** 依赖 `..controller..` 或 `..service..`。
8. **`system-api` 裸 DTO/VO 守卫**：`..solid.system.api..` 中所有公开方法参数与返回值（含泛型参数）**严禁** 出现 `io.github.atengk.boot.core.model.Result`（测试期硬守卫 `ADR-0001` 跨态异常语义一致性）。
9. **强类型配置收口守卫**：全仓库业务类 **严禁** 使用 `@Value`（`org.springframework.beans.factory.annotation.Value`）或 `@RefreshScope`（强制走 `@ConfigurationProperties`）。
10. **系统实现零逆向依赖守卫（`system` 隔离）**：`io.github.atengk.solid.system..` 包中的任何类 **严禁** 反向依赖 `io.github.atengk.solid.auth..` 与 `io.github.atengk.solid.security..`。
11. **公共底层零上浮依赖守卫（`common` 隔离）**：`io.github.atengk.solid.common..` 包中的任何类 **严禁** 反向依赖 `system`、`auth`、`security`、`bootstrap` 或 `cloud` 上层模块。
12. **Controller 禁止越级穿透持久层守卫**：全部 `@RestController` / `@Controller` **严禁** 注入或直接依赖持久层 `*Mapper`。
13. **Controller 全量声明式鉴权守卫**：全部 `@RestController` / `@Controller` 的 HTTP 映射方法（`@GetMapping`/`@PostMapping`/`@PutMapping`/`@DeleteMapping`/`@PatchMapping`/`@RequestMapping`）必须在类或方法上显式标注 `@SaCheck*`（`cn.dev33.satoken.annotation`）或 `@Anonymous`。
14. **`system-api` 跨态可序列化守卫**：`ateng-solid-system-api` 中全部 DTO 与 Command 具体类（排除 Lombok `*Builder`）必须实现 `java.io.Serializable`（>= 10 个模型）以便通过 Dubbo Triple Fastjson2 跨进程传递。
15. **非 Web 边界零 Servlet 耦合扩展守卫**：`..service..`、`..support..`、`..grant..` 与非 `HandlerInterceptor` 的 `..security..` 类 **严禁** 依赖 `jakarta.servlet..`（精准豁免 `io.github.atengk.solid.security.TenantAvailabilityInterceptor`）。
16. **共享核零 Cloud/Shell 污染守卫**：`common`、`system.api`、`security`、`system` 与 `auth` 共享业务安全核 **严禁** 依赖 `org.springframework.cloud..`、`org.apache.dubbo..`、`io.github.atengk.cloud..`、`reactor..`、`org.springframework.web.reactive..`、`io.github.atengk.solid.cloud..` 或 `BOOTSTRAP_SCOPE`。
17. **`security` 共享护栏零状态零持久层守卫**：`io.github.atengk.solid.security..` **严禁** 依赖 `system` 实现（排除 `system.api`）、`auth`、MyBatis/JDBC（`com.baomidou..`、`javax.sql..`、`spring-jdbc`、`jakarta.persistence..`）或 Redis 客户端。
- **Cloud 三壳独立守卫**：
  - `GatewayArchitectureGuardTest`：拦截 Servlet、`ateng-boot-{web,satoken,mybatisplus,flyway}`、`ateng-cloud-{sentinel,seata,dubbo}`、`solid.{common,system,auth,security}` 及业务类/`@Value`/`@RefreshScope`；
  - `CloudAuthArchitectureGuardTest`：拦截 `solid.system` 实现、JDBC/MyBatis/Flyway、`ateng-cloud-{gateway,sentinel,seata}` 及业务类/`@Value`/`@RefreshScope`；
  - `CloudSystemArchitectureGuardTest`：拦截 `solid.auth`、WebFlux、`ateng-cloud-{gateway,sentinel,seata}`、业务类/`@Value`/`@RefreshScope`，并约束 `@DubboService` 仅允许标注于 `..cloud.system.facade..` 包中以 `DubboFacade` 结尾的类。
