# Spec 5: `ateng-cloud` 微服务双态共存架构蓝图 (Architecture Blueprint)

- **状态**：`Approved`（`2026-11-29` 已确认；详细实施规格见 [`spec5-cloud-coexistence-spec.md`](./spec5-cloud-coexistence-spec.md)）
- **日期**：`2026-11-29`
- **作者**：Ateng
- **关联工单**：[`atengk/ateng-solid#37`](https://github.com/atengk/ateng-solid/issues/37)
- **前置真源**：
  - 后端架构决策：[ADR-0001](../adr/0001-five-module-cloud-ready-topology.md) · [ADR-0003](../adr/0003-monolith-and-cloud-coexistence-architecture.md) · [ADR-0007](../adr/0007-observability-and-actuator-governance.md) · [ADR-0008](../adr/0008-cloud-shells-runtime-and-security-convergence.md)
  - 后端工程规范：[同源双装配守则](../agents/cloud-readiness.md) · [工程配置与 ArchUnit 规格](./configuration-and-archunit-spec.md) · [底层零补丁门禁](../agents/foundation-first-gate.md)
  - 根仓调研与底座台账：[兼容矩阵与接缝调研](https://github.com/atengk/ateng-solid/blob/dev/docs/specs/_research/cloud-1.1.1-and-boot-1.2.1-compatibility-matrix.md) · [底层基础设施待增强清单](https://github.com/atengk/ateng-solid/blob/dev/docs/specs/foundation-enhancements-checklist.md)

---

## 1. 目标、范围与上游底座基线

### 1.1 核心目标
在零业务代码分叉的前提下，在 `ateng-solid-server` 同仓并列挂载基于 `ateng-cloud` 的微服务启动壳群（`ateng-solid-cloud-{gateway,auth,system}`），与既有的单体启动壳 `ateng-solid-bootstrap` 长期共存、共享同一套核心业务实现、Flyway 脚本与前端 `/admin/**` 契约（`ateng-solid-admin-web` 零修改无缝切换）。

### 1.2 `Spec 5` 纳入与明确排除范围
1. **极简三件套（纳入）**：`Spec 5` 仅接入 **`ateng-cloud-gateway`**（WebFlux 边缘网关）、**`ateng-cloud-nacos`**（服务发现、集中配置与动态路由）与 **`ateng-cloud-dubbo`**（Triple + Fastjson2 跨服 RPC），继续保持“MySQL + Redis + Nacos”极简运行时中间件栈。
2. **明确排除（延后专项迭代）**：
   - `ateng-cloud-sentinel`（限流熔断治理专项后续按需接入 MVC 启动壳；网关侧仍使用 `ateng-cloud-gateway` 原生 Redis 令牌桶能力）；
   - `ateng-cloud-seata`（首期维持本地事务 + 领域事件最终一致，跨服强一致场景后续再按需挂载）；
   - MQ 中间件（`LoginAuditEvent` 与 `@OperateLog` 跨服异步归集走 `system-api` + Dubbo 异步 RPC）；
   - `Dockerfile` / `docker-compose.yml` 容器化编排（`Spec 5` 聚焦多模块构建、Fat JAR 多产物发版与本地脚本编排，容器化留待独立交付）。

### 1.3 上游双底座前置闭环与延迟封版策略
- **前置 4 项底座增强均已在上游 `dev` 闭环关单并刷新本地 `-SNAPSHOT`**：
  - `ateng-boot:1.2.1-SNAPSHOT`：[`#1188`](https://github.com/atengk/ateng-boot/issues/1188)（`B27`，全局 HTTP `Same-Token` 零信任过滤开关 `global-check`）与 [`#1189`](https://github.com/atengk/ateng-boot/issues/1189)（`B28`，WebFlux 响应式 `ReactiveActuatorEndpointSecurityFilter`）；
  - `ateng-cloud:1.1.1-SNAPSHOT`：[`#209`](https://github.com/atengk/ateng-cloud/issues/209)（`C9`，网关零自定义前缀分布式 `SaTokenDao` Redis 自动装配）与 [`#210`](https://github.com/atengk/ateng-cloud/issues/210)（`C10`，移除主业务端口 `/actuator/ateng-gateway` 旁路并收敛至 Actuator 原生端点）。
- **统一延迟封版序**：`dev` 阶段继续以 `<ateng-boot.version>1.2.1-SNAPSHOT</ateng-boot.version>` + `<ateng-cloud.version>1.1.1-SNAPSHOT</ateng-cloud.version>` 推进编码与本地验证；待 `Spec 5` 全部完成验收后，严格按 **`ateng-boot:1.2.1` ➔ `ateng-cloud:1.1.1` ➔ `ateng-solid-server` 锁双正式版** 顺序发布并合入 `main`（同步收口 `#37`）。

---

## 2. 同源双装配 5 模块共享核 + 单体壳 + 3 个微服务启动壳拓扑

### 2.1 模块架构与依赖拓扑

将单体稳固期沉淀在 `system` 与 `auth` 中、**仅依赖 `common` + `system-api` + `ateng-boot-{web,satoken}`（零持久层/零 Redis/零 Cloud）**的 4 组运行时 SPI 安全与审计组件抽取为独立共享安全薄模块 `ateng-solid-security`，使后端架构在原 5 个基础模块（4 共享核 + `bootstrap`）基础上演进为“**5 模块共享业务与安全核 + 单体壳 + Cloud 三壳**”（共 9 个源码模块 / 11 个 Maven Reactor 单元）同源共存格局：

```mermaid
flowchart TD
    subgraph Shells["双态启动壳群（装配期胶水与配置，禁写业务逻辑）"]
        BOOT["ateng-solid-bootstrap<br/>(单体 MVC · 28100 / 29100)"]
        GW["ateng-solid-cloud-gateway<br/>(WebFlux 网关 · 28100 / 29100)"]
        CAUTH["ateng-solid-cloud-auth<br/>(MVC 认证壳 · 28101 / 29101)"]
        CSYS["ateng-solid-cloud-system<br/>(MVC 系统壳 · 28102 / 29102 / Triple 30102)"]
    end

    subgraph Core["共享业务与安全核（零 Cloud / Dubbo / WebFlux 依赖）"]
        AUTH["ateng-solid-auth<br/>(/admin/auth/** · 101xxx)"]
        SYS["ateng-solid-system<br/>(/admin/system/** · sys_* · Flyway)"]
        SEC["ateng-solid-security<br/>(跨壳运行时安全护栏 · 零持久层)"]
        API["ateng-solid-system-api<br/>(Remote*Service · 纯 Java DTO/Command · 102xxx)"]
        COM["ateng-solid-common<br/>(常量 · 公共错误码 100xxx/101005 · 领域事件端口)"]
    end

    BOOT --> AUTH
    BOOT --> SYS
    BOOT --> SEC

    CAUTH --> AUTH
    CAUTH --> SEC
    CSYS --> SYS
    CSYS --> SEC

    AUTH --> API
    AUTH --> COM
    SYS --> API
    SYS --> COM
    SEC --> API
    SEC --> COM
    API --> COM

    GW -.->|"HTTP /admin/auth/** + SA-SAME-TOKEN"| CAUTH
    GW -.->|"HTTP /admin/system/** & /storage/local/download"| CSYS
    CAUTH -.->|"Dubbo 3 Triple + SA-SAME-TOKEN"| CSYS
```

### 2.2 规划新增目录结构

```text
ateng-solid-server/
├── pom.xml                                  # dependencyManagement: ateng-boot-bom ➔ ateng-cloud-bom ➔ spring-boot-dependencies
├── .gitignore                               # 增补 **/application-cloud-local*.y*ml（保留 .example）
├── ateng-solid-common/                      # 增补跨壳共享 101005 常量/定义
├── ateng-solid-system-api/                  # 增补 OperateAuditCommand 与 RemoteAuditLogService#recordOperateLog
├── ateng-solid-security/                    # [新增] 共享 MVC 运行时安全护栏薄模块
│   ├── CONTEXT.md
│   ├── pom.xml
│   └── src/main/java/io/github/atengk/solid/security/...
├── ateng-solid-system/                      # 移除下沉安全 SPI 迁至 security；单源整合审计落库至 RemoteAuditLogServiceImpl
├── ateng-solid-auth/                        # 移除下沉 TenantAvailabilityInterceptor/AuthWebMvcConfigurer 迁至 security
├── ateng-solid-bootstrap/                   # 引入 ateng-solid-security；ArchUnit 增第 16 条守卫 + 规则 11 对齐
├── ateng-solid-cloud/                       # [新增] 微服务启动壳聚合目录（各子模块直接纳入根 pom.xml <modules>）
│   ├── CONTEXT.md
│   ├── application-cloud-local.example.yml  # 本地开发三壳共享脱敏配置模板
│   ├── ateng-solid-cloud-gateway/           # WebFlux 网关壳（端口 28100 / 29100）
│   ├── ateng-solid-cloud-auth/              # MVC 认证壳（端口 28101 / 29101）
│   └── ateng-solid-cloud-system/            # MVC 系统壳（端口 28102 / 29102 / Dubbo 30102）
├── deploy/nacos/                            # [新增] Nacos 标准占位配置集模板（common + 3 壳 + gateway-routes.json）
└── scripts/
    ├── server.sh                            # 单体专职脚本（零回归）
    └── cloud.sh                             # [新增] 微服务三壳协同启停与巡检脚本
```

### 2.3 BOM 导入序铁律与模块编译隔离矩阵

1. **BOM 顺序不可违背**：`ateng-solid-server/pom.xml` `<dependencyManagement>` 必须保持 **`ateng-boot-bom` ➔ `ateng-cloud-bom` ➔ `spring-boot-dependencies`** 顺序（`ateng-cloud-bom` 内部导入 `ateng-boot-bom:1.2.0`，若置前会将 `ateng-boot-*` 降级回 `1.2.0`）。
2. **全模块编译期依赖锁死矩阵**：

| 模块 | 允许依赖内部模块 | 允许依赖外部 / 底座模块 | 绝对禁令 |
| :--- | :--- | :--- | :--- |
| `ateng-solid-common` | 无 | `ateng-boot-core`、`jakarta.validation-api`、`lombok` | 禁 Web / ORM / Redis / Security / Cloud |
| `ateng-solid-system-api` | `common` | `jakarta.validation-api`、`lombok` | 禁 Web / ORM / Redis / RPC 注解 / Entity / `Result<T>` |
| `ateng-solid-security` | `common`、`system-api` | `ateng-boot-web`、`ateng-boot-satoken`（`spring-boot-autoconfigure` 可选） | **禁持久层（MyBatis/JDBC）、禁 Redis 直接依赖、禁 `system`、禁 `auth`、禁 `ateng-cloud-*`** |
| `ateng-solid-system` | `common`、`system-api` | `ateng-boot-{web,mybatis-plus,redis,satoken,excel,storage}` | 禁 `auth`、禁 `security`、禁 `observability`、禁 `ateng-cloud-*` |
| `ateng-solid-auth` | `common`、`system-api` | `ateng-boot-{web,redis,satoken}` | **禁 `system`、禁 `security`、禁持久层、禁 `observability`、禁 `ateng-cloud-*`** |
| `ateng-solid-bootstrap` | `auth`、`system`、`security` | `ateng-boot-{flyway,observability}`、池化/缓存/JDBC/S3/Test | 禁业务 Controller/Mapper、禁 `ateng-cloud-*` |
| `ateng-solid-cloud-gateway` | **无**（不依赖业务核与 `security`） | `ateng-cloud-gateway`、`ateng-cloud-nacos`、`spring-boot-starter-data-redis-reactive`、`ateng-boot-observability` | **禁 `ateng-boot-web`、`ateng-boot-satoken`、`ateng-cloud-sentinel`、`ateng-cloud-dubbo`、JDBC/ORM/`security`/`system`/`auth`** |
| `ateng-solid-cloud-auth` | `auth`、`security`（经 `auth` 传递 `common`+`system-api`） | `ateng-cloud-{nacos,dubbo}`、`ateng-boot-observability`、`commons-pool2`、`caffeine` | **禁 `system`、禁持久层/JDBC/Flyway、禁 `ateng-cloud-{gateway,sentinel,seata}`、禁业务 Controller/Mapper** |
| `ateng-solid-cloud-system` | `system`、`security` | `ateng-cloud-{nacos,dubbo}`、`ateng-boot-{flyway,observability}`、`commons-pool2`、`caffeine`、JDBC/S3 | **禁 `auth`、禁 WebFlux、禁 `ateng-cloud-{gateway,sentinel,seata}`、禁业务 Controller/Mapper** |

### 2.4 `ateng-solid-security` 单源安全护栏与 `101005` 零破坏共享

1. **包与装配机制**：包根 `io.github.atengk.solid.security.*`，由 `bootstrap`、`cloud-auth`、`cloud-system`（及未来 `ext-*`/`biz-*` MVC 启动壳）直接引入，通过 `@AutoConfiguration` + `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 按 `@ConditionalOnBean` 自动装配，不污染 `auth`/`system` 编译期。
2. **四合一收口跨壳运行时 SPI（100% 保留既有单体行为并免除 `cloud-auth` 重复适配）**：
   - `SolidUserRolePermissionLoader`（实现 `UserRolePermissionLoader` 三参重载，仅消费 `RemotePermissionService` + `TenantContextHolder`）；
   - `TenantHeaderSwitchValidatorImpl`（实现 `TenantHeaderSwitchValidator`，消费 `RemoteTenantService` + `SolidTenantProperties`）；
   - `TenantAvailabilityInterceptor` + `SolidSecurityWebMvcConfigurer`（`order = 10` 运行于 `AtengSaTokenInterceptor` 之后，拦截 `/admin/**` 并排除 `/admin/auth/{captcha,login,logout}`；在微服务拆壳后，确保直打 `cloud-system` `/admin/system/**` 时同样对已停用/过期租户的存量普通会话执行实时注销并抛出 `101005`）；
   - `SolidOperateLogStorageProvider`（实现 `OperateLogStorageProvider`，将 `OperateLogModel` 转换并委派 `RemoteAuditLogService#recordOperateLog`；由 `ateng-solid-security` 单源提供，单体与 `cloud-auth`/`cloud-system` 自动共享，无需再建重复的 `RemoteOperateLogStorageProvider`）。
3. **`101005` 错误码零破坏共享**：由于 `ateng-solid-security` 严禁依赖 `ateng-solid-auth`，在 `ateng-solid-common` 提供受管共享错误码常量定义（保持编码 `101005` 及文案 `"所属租户不存在、已停用或已过期，请联系平台管理员"`），`AuthResultCode.TENANT_UNAVAILABLE` 直接引用该常量以保持枚举契约 100% 向后兼容，并通过单元测试双向断言一致。

---

## 3. 数据库拓扑、Flyway 与多壳五档配置分层

### 3.1 数据库部署与 Flyway 参数化策略
- **`cloud-system`**：保持 `ateng-solid-system` 既有的 `classpath:db/migration/system` 迁移脚本单源；数据库连接默认复用 `${SOLID_DB_NAME:ateng_solid}`，迁移历史表名参数化为 `spring.flyway.table: ${SOLID_FLYWAY_TABLE:flyway_schema_history}`。
  - **本地双态平滑切换**：开发阶段在单体 `bootstrap` 与微服务 `cloud-system` 间切换访问同一 `ateng_solid` 库时，`flyway_schema_history` 完全一致，零非空库撞表报错；
  - **生产与扩展预留**：生产环境或未来新增 `ext-*`/`biz-*` 微服务域时，可通过 `SOLID_DB_NAME` 物理分库（推荐），或在共享物理库实例时通过 `SOLID_FLYWAY_TABLE=flyway_schema_history_<domain>` 实现迁移历史逻辑隔离。
- **`cloud-auth` & `cloud-gateway`**：绝对零数据源、零 JDBC、零 Flyway。

### 3.2 五档配置文件体系与 Nacos `optional:` 弹性叠加
1. **独立五档 YAML**：3 个 Cloud 启动壳各自维护精简的 `application.yml`、`application-dev.yml`、`application-test.yml`、`application-prod.yml` 及 `application-local.example.yml`（全大写占位符，零明文真实凭据）。
2. **`dev` / `prod` 配置加载与覆盖链路**：
   各壳在 `application-dev.yml` 与 `application-prod.yml` 通过 `spring.config.import` 按以下顺序叠加（**越靠后优先级越高**）：
   - **本地基础**：各自 `application.yml` + `application-{dev,prod}.yml`（默认开启 `spring.cloud.nacos.{discovery,config}.enabled: true`）+ `${SOLID_*}` 环境变量；
   - **本地共享密文配置（仅 `dev`）**：依次弹性导入 `optional:file:./ateng-solid-cloud/application-cloud-local.yml` ➔ `optional:file:../application-cloud-local.yml` ➔ `optional:classpath:application-local.yml`（允许按仓库根或模块根工作目录启动，亦支持单壳局部覆盖；均被 `.gitignore` 忽略，模板落盘 `ateng-solid-cloud/application-cloud-local.example.yml`）；
   - **Nacos 弹性集中覆盖**：`optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}` ➔ `optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}`（Nacos Server 尚未导入配置集时自动静默回落本地配置直接拉起；一旦导入即按 Nacos 集中覆盖）。
3. **Nacos 模板落盘目录**：`ateng-solid-server/deploy/nacos/` 提供 `ateng-solid-common.yaml`、`ateng-solid-cloud-gateway.yaml`、`ateng-solid-cloud-auth.yaml`、`ateng-solid-cloud-system.yaml` 与 `gateway-routes.json`（均含中文注释与 `${SOLID_*}`/大写占位符）。
4. **热更新边界**：严格执行 ArchUnit 第 9 条，**禁止任何业务或胶水类使用 `@RefreshScope` / `@Value`**；网关动态路由由 `ateng-cloud-gateway` 原生 `NacosRouteDefinitionRepository` 监听 `gateway-routes.json` 无重启热刷新，业务配置统一通过 `@ConfigurationProperties` 绑定与滚动重启生效。
5. **离线 `test` Profile 物理隔离**：3 个 Cloud 壳的 `application-test.yml` 强制隔离外部网络依赖（`spring.cloud.nacos.discovery.enabled: false`、`spring.cloud.nacos.config.enabled: false`、`ateng.cloud.gateway.dynamic-route.enabled: false`、`ateng.boot.redis.enabled: false`、排除 Redis 自动装配、`dubbo.registry.address: N/A`、`dubbo.consumer.check: false`、`dubbo.protocol.port: -1`、`spring.config.import` 不加载任何本地/Nacos 密文文件），保证离线 CI `mvn clean test -B -T 1C -nsu` 100% 自洽跑绿。

---

## 4. 跨服 RPC、异步审计事件通道与 `Same-Token` 零信任链路

### 4.1 Dubbo 3 Triple 装配基线
- **协议与路由坐标**：协议 `tri`（Triple / HTTP2），`serialization: fastjson2`，服务端口 `30102`（`${SOLID_DUBBO_PORT:30102}`），注册模式 `interface`（`dubbo.{application,registry}.register-mode: interface`；`cloud-system` 显式设 `dubbo.application.protocol: tri`，防止 Nacos HTTP 服务 `ateng-solid-cloud-system` 混入 Triple `:30102` 实例；`username`/`password` 配于顶层 `dubbo.registry`），统一服务分组 `group: ${SOLID_DUBBO_GROUP:ateng-solid}` 与版本号 `version: ${SOLID_DUBBO_VERSION:1.0.0}`，`ateng.cloud.dubbo.retries: 0`、`timeout: 5000ms`。
- **`cloud-system`（Provider）**：在启动壳 `facade` 包内编写 4 个极薄 `@DubboService` 委托类（`RemoteUserDubboFacade`、`RemoteTenantDubboFacade`、`RemotePermissionDubboFacade`、`RemoteAuditLogDubboFacade`），仅转发至 `system` 原生 `Remote*ServiceImpl`（禁止包含业务逻辑或事务）。
- **`cloud-auth`（Consumer）**：通过启动壳配置类集中使用 `@DubboReference(check = false, group = ..., version = ...)` 注册为标准 Spring Bean（`RemoteUserService`、`RemoteTenantService`、`RemotePermissionService`、`RemoteAuditLogService`），使 `ateng-solid-auth` 与 `ateng-solid-security` 零感知以原构造器方式注入；显式配置 **`ateng.cloud.dubbo.exception.translate-consumer-rpc-exception: true`**，将断网/超时/无 Provider 自动映射为受管 `BusinessException(503/504)`。

### 4.2 零 MQ 跨服异步登录审计与 `@OperateLog` 单源整合
1. **扩展 `system-api` 纯契约**：
   - 新增可序列化命令对象 `OperateAuditCommand`（含 UUID `eventId` 幂等键、租户、操作人 ID/名、模块、操作类型编码、描述、方法、URL、IP、地点、浏览器、OS、请求参数、响应体、状态、耗时、错误消息、扩展 JSON 字符串 `String extraJson`、操作时间 `operateTime` 等共 21 字段）；
   - 在 `RemoteAuditLogService` 新增 `void recordOperateLog(OperateAuditCommand cmd)`。
2. **`system` 单源落库去重**：
   - 将 `SolidOperateLogStorageProvider` 中“脱离 HTTP/Session 的真实用户名查询（含超管切租户回查平台租户 `0`）、字段截断、错误脱敏与写入 `sys_oper_log`”逻辑统一下沉至 `RemoteAuditLogServiceImpl#recordOperateLog`（接入 `AdaptiveRedisSupport.executeIdempotent` 按 `audit:operate:{eventId}` 防重）；
   - `SolidOperateLogStorageProvider` 随 `ateng-solid-security` 收口简化为 `OperateLogModel -> OperateAuditCommand` 委派 `RemoteAuditLogService#recordOperateLog`，使单体与所有微服务壳自动复用同一套 SPI，彻底消灭重复落库代码。
3. **`cloud-auth` 异步桥接（失败隔离、零阻塞）**：
   - **`CloudDomainEventPublisher`**（`@Primary` 标记）：覆盖 `DomainEventPublisher`，非 `LoginAuditEvent` 或同进程监听仍交由 `ApplicationEventPublisher`；遇到 `LoginAuditEvent` 时在受管异步线程池经 `AsyncContext.wrap` 提交（`publishAfterCommit` 仍绑定 `TransactionUtil.executeAfterCommit`），调用 `RemoteAuditLogService#recordLoginAudit`；
   - **`@OperateLog` 异步投递**：复用 `ateng-solid-security` 装配的 `SolidOperateLogStorageProvider`（已在 `ateng-boot-web` `OperateLogAspect` 异步线程回调），经注入的 Dubbo `RemoteAuditLogService` 透明发往 `cloud-system`；
   - **容错底线**：面向审计的方法单独配置短超时（`3000ms`、`retries=0`），任何 RPC 异常在桥接层或 `SolidOperateLogStorageProvider` 捕获并记 `ERROR` 日志，绝不阻断或覆盖登录及个人中心/踢人主业务响应。

### 4.3 边缘到内网双层 `Same-Token` 零信任与超管切租户
1. **双层 `Same-Token` 全环境对称开启（`B27` + `C9`）**：
   - **`cloud-gateway`**：开启 `ateng.cloud.gateway.security.same-token-enabled: true` 与 `sa-token-redis-dao-enabled: true`（由 `C9` 自动装配 `GatewaySaTokenRedisDao`，不写死静态 `token-value`，直接与下游 `SaTokenRedisDao` 共享 `SaSameUtil` 动态轮转密钥）；
   - **`cloud-auth` & `cloud-system`（HTTP 入站）**：在 **`dev` 与 `prod` 均默认开启** `ateng.boot.satoken.same-token.enabled: true` 与 `global-check: ${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}`（`B27` `SameTokenGlobalFilter` 拦截绕过网关的直连请求，默认豁免 `/actuator/**`、`/error`、`/favicon.ico`；本地排障确需直连单壳时可显式设 `SOLID_SAME_TOKEN_GLOBAL_CHECK=false`）；
   - **`cloud-auth` ➔ `cloud-system`（Dubbo RPC）**：默认启用 `ateng.cloud.dubbo.same-token.enabled: true` 与 `check: true`（`DubboSameTokenFilter` 自动携卷 `SA-SAME-TOKEN` 并在 Provider 端校验，`injvm` 短路豁免）。
2. **超管跨租户切换边界（零网关自定义 `GatewayTenantSwitchValidator`）**：
   - `cloud-gateway` 显式覆写配置对齐内核协议：
     - `sa-token.token-name: satoken`
     - `ateng.cloud.gateway.security.default-login-type: admin`
     - `ateng.cloud.gateway.security.login-type-mappings.admin: ["/admin/**"]`
     - `ateng.cloud.gateway.tenant.allow-header: false`
     - `ateng.cloud.gateway.tenant.allow-super-admin-switch: true`
     - `ateng.cloud.gateway.tenant.platform-tenant-ids: ["0"]`
     - `ateng.cloud.gateway.tenant.super-admin-roles: ["super_admin"]`（严禁包含 `"admin"`）
   - 保持网关无状态零 DB 与零 Dubbo 依赖，**不实现自定义 `GatewayTenantSwitchValidator`**；所有携带切换 `X-Tenant-Id` 抵达下游 MVC 服务的请求，均由 `ateng-solid-security` 中的 `TenantHeaderSwitchValidatorImpl` 调用 `RemoteTenantService#isTenantAvailable` 执行权威复核并返回 `100002`。

---

## 5. 网关路由、CORS 归口、端口规划、停机预算与可观测收敛

### 5.1 网关路由、白名单与 CORS 单点归口
- **静态保底路由 + Nacos 动态路由并存**：`cloud-gateway` 默认开启 `ateng.cloud.gateway.dynamic-route.enabled: ${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}`，同时内置静态保底路由表：

| 路由 ID | 匹配断言 (`Path`) | 目标 URI | 鉴权策略 (`exclude-paths`) | 备注 |
| :--- | :--- | :--- | :--- | :--- |
| `solid-auth` | `/admin/auth/**` | `lb://ateng-solid-cloud-auth` | `/admin/auth/captcha`、`/admin/auth/login` 放行；其余需 `satoken-admin` | 与 `ateng-solid-admin-web` 1:1 对称 |
| `solid-system` | `/admin/system/**` | `lb://ateng-solid-cloud-system` | 全需 `satoken-admin` 登录态 | 下游再按 `@SaCheckPermission` 鉴权 |
| `solid-storage-local` | `/storage/local/download` | `lb://ateng-solid-cloud-system` | 加入网关 `exclude-paths` 放行 | 兼容 `B15` 本地存储头像签名直链，由网关透传 `SA-SAME-TOKEN` |

- **CORS 单点收敛至网关**：`cloud-gateway` 统一托管跨域响应头（`dev` 放行 `http://localhost:${SOLID_DEV_WEB_PORT:28000}` 与 `http://127.0.0.1:${SOLID_DEV_WEB_PORT:28000}`，`prod` 默认关闭按 `${SOLID_CORS_ENABLED:false}` / `${SOLID_CORS_ALLOWED_ORIGINS:}` 控制）；`cloud-auth` 与 `cloud-system` 显式设置 `ateng.boot.web.cors.enabled: false`，避免网关与下游重复注入 `Access-Control-Allow-Origin` 导致浏览器拒收。

### 5.2 服务坐标、端口规划与停机窗口预算

| 启动壳（`spring.application.name`） | Web 栈 | 业务端口 | `prod` 管理口（`127.0.0.1`） | RPC 端口 | 停机链路与预算上限（必须 `< K8s 30s`） |
| :--- | :--- | :---: | :---: | :---: | :--- |
| `ateng-solid-bootstrap`（既有单体） | Servlet MVC | `28100` | `29100` | 无 | 维持既有 `10s` drain + `20s` 相位超时 |
| `ateng-solid-cloud-gateway` | WebFlux / Netty | **`28100`** | `29100` | 无 | `nacos.drain-timeout: 5s` + Netty `server.shutdown: graceful`（相位超时 `20s`） |
| `ateng-solid-cloud-auth` | Servlet MVC（无库） | `28101` | `29101` | Triple Consumer | `nacos.drain-timeout: 5s` + `web.shutdown.drain-timeout: 5s` + Dubbo `shutwait: 10s` ➔ **串行上限 `20s`**（相位超时 `25s`） |
| `ateng-solid-cloud-system` | Servlet MVC（有库） | `28102` | `29102` | Triple `30102` | `nacos.drain-timeout: 5s` + `web.shutdown.drain-timeout: 5s` + Dubbo `shutwait: 10s` ➔ **串行上限 `20s`**（相位超时 `25s`） |

> 注：前端 Vite 开发代理与生产反代均指向 `28100`，单体与网关自然互斥占用 `28100` 端口，`admin-web`（默认 `28000`）零改配置即可直接切换后端形态；两枚 MVC 微服务壳还统一设置 `ateng.boot.async.await-termination: 15s`（与 Dubbo/Web 停机预算协同）。

### 5.3 多壳 `ADR-0007` 可观测与 `B28`/`C10` 安全收敛矩阵

三壳各自在其启动壳 `pom.xml` 独占装配 `ateng-boot-observability` + `build-info`，严禁污染业务核；三壳共享 `management.info.env.enabled: false`、`info.build.enabled: true`、`prod` 物理隔离管理端口（绑定 `127.0.0.1`）+ `stealth-mode: true` + `show-details: never` + `whitelisted-endpoints: [health, info, prometheus]`：

| 治理维度 | `cloud-gateway` (WebFlux) | `cloud-auth` (MVC 无库) | `cloud-system` (MVC 有库) |
| :--- | :--- | :--- | :--- |
| **安全守卫模型** | **`B28`** `ReactiveActuatorEndpointSecurityFilter`（`prod` 单/双端口对称 404 隐身） | **`B25`** 子上下文 `ActuatorEndpointSecurityFilter` | **`B25`** 子上下文 `ActuatorEndpointSecurityFilter` |
| **特殊默认值覆写** | 显式覆写 `ObservabilityEnvironmentPostProcessor` 默认的 `show-details=always` 与 `info.env=true` | 继承基线 | 继承基线 |
| **`C10` 网关端点收敛** | `endpoint.enabled: true`、`hyphenated-path: false`（走 Actuator 原生 `/actuator/atengGateway`） | — | — |
| **`readiness` (`dev`/`prod`)** | `readinessState,redis` | `readinessState,redis`（无 `DataSource`） | `readinessState,dynamicDatasource,redis`（排除 `storage`） |
| **`readiness` (`test`)** | `readinessState`（关闭 `health.redis`） | `readinessState`（关闭 `health.redis`） | `readinessState,dynamicDatasource`（关闭 `health.{redis,storage}`） |
| **`dev` 暴露端点** | `health,info,prometheus,atengGateway` | `health,info,prometheus,nacosService` | `health,info,prometheus,nacosService` |
| **`prod` 管理口默认暴露** | `health,info,prometheus,atengGateway,nacosService` | `health,info,prometheus,preStop,nacosService` | `health,info,prometheus,preStop,nacosService` |

---

## 6. 本地编排脚本、CI/Release 矩阵与 ArchUnit 双层守卫

### 6.1 多壳编排脚本设计
- **`ateng-solid-server/scripts/server.sh`**：继续专职负责单体 `ateng-solid-bootstrap` 生命周期与独立单体部署包运行，零破坏改造。
- **`ateng-solid-server/scripts/cloud.sh`（新增）**：
  - 子命令与单体脚本保持体验对称：`start | stop | restart | status | logs | build | check | help`，支持 `[all|system|auth|gateway]`（默认 `all`）；
  - 启动顺序与健康等待：支持 `--build` / `--clean` / `--with-tests` / `--profile dev|prod` / `--env-file`；`start` 先校验三壳业务口与管理口（`28100/28101/28102/30102` 及 `prod` `29100/29101/29102`）与 Nacos 地址可达性，按 **`system ➔ auth ➔ gateway`** 顺序拉起并轮询各自 `/actuator/health/readiness`（或精简环境回退端口监听）直达就绪；
  - 停止与隔离：按 **`gateway ➔ auth ➔ system`** 逆序发送 `SIGTERM`（Windows 对应进程树关闭），按壳隔离写入 `cloud-{gateway,auth,system}.{pid,meta,log}`；`logs [target]` 支持单壳或聚合追踪。
- **根仓 `scripts/solid.sh`**：新增 `--mode <monolith|cloud>`（默认 `monolith`）参数，在 `cloud` 模式下将 `server` 子命令透明委派至 `ateng-solid-server/scripts/cloud.sh`，配合 `admin-web` 一键起停全栈微服务开发联调。

### 6.2 CI 与 Release 构建矩阵
- **根 `pom.xml` `<modules>`**：纳入 `ateng-solid-security`、`ateng-solid-cloud/ateng-solid-cloud-gateway`、`ateng-solid-cloud/ateng-solid-cloud-auth`、`ateng-solid-cloud/ateng-solid-cloud-system`。
- **`.github/workflows/ci.yml`**：保留已有语法检查与 `main` `-SNAPSHOT` 锁定硬拦截，执行全仓库 `mvn clean test -B -T 1C -nsu` 同步覆盖全部 9 个模块离线单测与两层 ArchUnit 守卫（同时将 `bash -n scripts/*.sh` 覆盖新增 `cloud.sh`）。
- **`.github/workflows/release.yml`**：保持单测门禁与 `-SNAPSHOT` 拦截后，在 `build-artifacts` 阶段收集全部 **4 枚可执行 Fat JAR**（`ateng-solid-bootstrap-*.jar` 与 `ateng-solid-cloud-{gateway,auth,system}-*.jar`，排除 `*.jar.original`/`-sources.jar`/`-javadoc.jar`）至 `dist/` 并生成统一 `checksums.txt` 上传至 GitHub Release；本阶段不引入 `Dockerfile`。

### 6.3 ArchUnit 双层静态架构守卫
1. **`ateng-solid-bootstrap` `ArchitectureGuardTest` 升级（共 17 条共享守卫）**：
   - **增补第 16–17 条硬守卫**：规则 16 扫描全共享业务安全核（`common`、`system-api`、`security`、`system`、`auth`），**严禁依赖** `org.springframework.cloud..`、`org.apache.dubbo..`、`io.github.atengk.cloud..`、`reactor..`、`org.springframework.web.reactive..` 以及任何启动壳包（`bootstrap`、`cloud.*`）；规则 17 约束 `security` 禁止依赖 `system` 实现、`auth`、持久层（`com.baomidou..` / `jakarta.persistence..` / `javax.sql..` / `spring-jdbc`）及 Redis 客户端，均附带正反单点自检样本；
   - **联动加固既有规则**：规则 1 约束 `auth` 禁止依赖 `system` 实现与 `security`；规则 10 约束 `system` 禁止依赖 `auth` 与 `security`；规则 11 扩展为 `common` 禁止反向依赖 `system`、`auth`、`security`、`bootstrap` 与 `cloud`；规则 15 豁免路径更新为 `io.github.atengk.solid.security.TenantAvailabilityInterceptor`。
2. **`ateng-solid-cloud` 各壳隔离守卫单测（`*ArchitectureGuardTest`）**：
   - `GatewayArchitectureGuardTest`：严禁依赖 `jakarta.servlet..`、`org.springframework.web.servlet..`、`com.baomidou..`、`io.github.atengk.boot.{web,satoken,mybatisplus,flyway}..`、`io.github.atengk.cloud.{sentinel,seata,dubbo}..`、`io.github.atengk.solid.{common,system,auth,security}..`；
   - `CloudAuthArchitectureGuardTest`：严禁依赖 `io.github.atengk.solid.system..`（排除 `system.api`）、`com.baomidou..`、`org.flywaydb..`、`io.github.atengk.cloud.{gateway,sentinel,seata}..`；
   - `CloudSystemArchitectureGuardTest`：严禁依赖 `io.github.atengk.solid.auth..`、`reactor..`、`org.springframework.web.reactive..`、`io.github.atengk.cloud.{gateway,sentinel,seata}..`；
   - 三壳均受守卫约束：禁止在启动壳编写业务 `@RestController`/`@Controller` 或 `*Mapper`、禁止字段注入、`@Value`、`@RefreshScope`；`@DubboService` 注解仅允许标注于 `cloud-system` 的 `..facade..` 包中以 `DubboFacade` 结尾的薄委托类。

---

## 7. 实施路线图与阶段收口状态

```mermaid
flowchart LR
    BP["阶段 0：Blueprint 蓝图确认<br/>(✅ 已确认)"] --> SPEC["阶段 1：Spec 5 详规与工单链<br/>(✅ #79 / #80-#86 已定稿)"]
    SPEC --> TDD["阶段 2-3：TDD 编码与文档沉淀<br/>(✅ #80-#86 在 dev 已完成)"]
    TDD --> VER["阶段 4：离线全绿 + 本地 8 场景 E2E<br/>(✅ Nacos+MySQL+Redis+admin-web 通过)"]
    VER --> REL["阶段 5：底座 1.2.1/1.1.1 正式发布<br/>(⏳ 待统一锁版合 main 并关闭 #37)"]
```

- **当前阶段收口状态**：`Spec 5`（`#80`~`#86`）已在 `dev` 分支完成全套源码、模板、双模式脚本、离线全模块回归、本地 8 场景全链路实测与 1:1 文档沉淀；当前仅保留总跟踪单 [`#37`](https://github.com/atengk/ateng-solid/issues/37) 待底座发布正式版后统一锁版合入 `main`。
