# ateng-solid-cloud-gateway · 边缘零信任网关启动壳

> 一句话定位：[`ateng-solid-cloud`](../README.md) 的独占 WebFlux/Netty 微服务边缘网关启动壳（业务口 `28100` / `prod` 管理口 `29100`），集中收敛静态/Nacos 动态路由、`CORS`、`C9` `Sa-Token` 鉴权、`SA-SAME-TOKEN` 签发与 `B28`/`C10` 生产双端口防线。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 | 路由 / 组件 / 端点 | 核心配置项 | 边界防御 | 锚定测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 入口与架构隔离 | `SolidCloudGatewayApplication` | `spring.main.web-application-type: reactive` | 禁 Servlet/MVC/业务核/Dubbo/字段注入 | [`GatewayArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/GatewayArchitectureGuardTest.java) |
| 静态/动态路由 & CORS | `/admin/{auth,system}/**`、`/admin/ext/file/**`（`60s` 超时）、`/admin/ext/notice/stream`（`1800s` SSE 超时）、`/admin/ext/notice/**`、`/storage/local/download` | `ateng.cloud.gateway.dynamic-route`、`metadata.response-timeout`（`60000`/`1800000`）、`DedupeResponseHeader(..., RETAIN_FIRST)`、`GatewayTraceFilter` (`C12`) | 禁止 `/admin/ext/**` 通配与 `StripPrefix`；`prod` `CORS` Fail-Closed；`X-Trace-Id` 在 `beforeCommit` 强制单值归一 | [`GatewayYamlBaselineTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/GatewayYamlBaselineTest.java) · [`CloudConfigTemplatesContractTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudConfigTemplatesContractTest.java) · [`CloudGatewayExtNoticeContractTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtNoticeContractTest.java) |
| 边缘零信任鉴权 (`C9`) | `SaTokenGatewayFilter` | `sa-token.token-name: satoken`、`super-admin-roles: [super_admin]` | `allow-header: false`；注 `SA-SAME-TOKEN` | [`CloudGatewaySecurityAndObservabilityTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewaySecurityAndObservabilityTest.java) |
| 观测与双端口 (`B28`/`C10`) | `/actuator/{health,atengGateway,nacosService}` | `management.server.port: 29100`、`stealth-mode: true`、`hyphenated-path: false` | 无 Token 返 `404`；禁短横线旁路 | [`CloudGatewayProdObservabilityStealthTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayProdObservabilityStealthTest.java) |

---

## 1. 模块定位与职责边界

### 1.1 纯净 WebFlux 与零业务隔离红线
- **唯一入口 [`SolidCloudGatewayApplication`](./src/main/java/io/github/atengk/solid/cloud/gateway/SolidCloudGatewayApplication.java)**：仅声明 `@SpringBootApplication`，**零自定义过滤器、零业务 `@RestController`、零数据库及 Dubbo 依赖**。
- **物理隔离校验**：[`GatewayArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/GatewayArchitectureGuardTest.java) 严防任何业务源码或测试之外的类引入 `jakarta.servlet..`、`org.springframework.web.servlet..`、`ateng-boot-{web,satoken,mybatisplus,flyway}`、`ateng-cloud-{sentinel,seata,dubbo}` 或 `ateng-solid-{common,system-api,security,system,auth}`，并禁止字段注入、`@Value` 与 `@RefreshScope`。

### 1.2 核心依赖栈（[`pom.xml`](./pom.xml)）
| 组件模块 | 核心作用 |
| :--- | :--- |
| `ateng-cloud-gateway` | 入站静态/动态路由、`SaTokenGatewayFilter` 集中鉴权、`GatewaySecurityHeadersFilter`、`C10` `GatewayPanoramaEndpoint` |
| `ateng-cloud-nacos` | Nacos 服务发现（`lb://` 负载均衡）、Nacos Config 动态配置与 `NacosRouteDefinitionRepository` 动态路由监听 |
| `spring-boot-starter-data-redis-reactive` + `commons-pool2` | 支撑网关限流令牌桶、响应式 Nonce 与 `C9` 分布式 `ReactiveGatewaySaTokenRedisDao` |
| `ateng-boot-observability` | `B28` `ReactiveActuatorEndpointSecurityFilter`、Liveness/Readiness 探针与双端口隔离 |

---

## 2. 核心架构与组件清点

| 组件 / 配置切面 | 载体位置 | 核心行为与收口范围 |
| :--- | :--- | :--- |
| 启动入口 | [`SolidCloudGatewayApplication`](./src/main/java/io/github/atengk/solid/cloud/gateway/SolidCloudGatewayApplication.java) | `@SpringBootApplication` 启动 Netty 响应式容器（业务口 `28100` / `prod` 管理口 `29100`） |
| 静态保底与动态路由 | [`application.yml`](./src/main/resources/application.yml) · [`gateway-routes.json`](../../deploy/nacos/gateway-routes.json) | 收敛 `solid-auth`（`/admin/auth/**` ➔ `lb://ateng-solid-cloud-auth`）、`solid-system`（`/admin/system/**` ➔ `lb://ateng-solid-cloud-system`）、`solid-storage-local`（`/storage/local/download` ➔ `lb://ateng-solid-cloud-system`）、`solid-ext-file`（`/admin/ext/file/**` ➔ `lb://ateng-solid-cloud-system`，`response-timeout: 60000`）、`solid-ext-notice-stream`（`/admin/ext/notice/stream` ➔ `lb://ateng-solid-cloud-system`，`order: -10`，`response-timeout: 1800000`）与 `solid-ext-notice`（`/admin/ext/notice/**` ➔ `lb://ateng-solid-cloud-system`，`order: 0`） |
| 集中鉴权与 `Same-Token` | [`application.yml`](./src/main/resources/application.yml) | 对齐 `sa-token.token-name: satoken`（绑定 `default-login-type: admin` 对应请求头 `satoken-admin`）、放行 `/admin/auth/captcha`、`/admin/auth/login` 与 `/storage/local/download`，并向下游全量注入 `SA-SAME-TOKEN` |
| 超管切租户收敛与下沉复核 | [`application.yml`](./src/main/resources/application.yml) | 关闭普通租户请求头覆盖（`allow-header: false`），开启 `allow-super-admin-switch: true` 且严格锁定 `super-admin-roles: [super_admin]`（剔除 `"admin"`）；故意不实现 `GatewayTenantSwitchValidator`，由下游 `security` 权威校验 |

---

## 3. 场景化配置与边界防御

### 3.1 静态保底 + `Nacos` 动态路由与 `CORS` 收口

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml) 与 [`application-dev.yml`](./src/main/resources/application-dev.yml)）

```yaml
spring:
  main:
    web-application-type: reactive
  cloud:
    gateway:
      default-filters:
        - DedupeResponseHeader=Access-Control-Allow-Origin Access-Control-Allow-Credentials, RETAIN_FIRST
      routes:
        - id: solid-auth
          uri: lb://ateng-solid-cloud-auth
          predicates:
            - Path=/admin/auth/**
        - id: solid-system
          uri: lb://ateng-solid-cloud-system
          predicates:
            - Path=/admin/system/**
        - id: solid-storage-local
          uri: lb://ateng-solid-cloud-system
          predicates:
            - Path=/storage/local/download
        - id: solid-ext-file
          uri: lb://ateng-solid-cloud-system
          predicates:
            - Path=/admin/ext/file/**
          metadata:
            response-timeout: 60000
        - id: solid-ext-notice-stream
          uri: lb://ateng-solid-cloud-system
          order: -10
          predicates:
            - Path=/admin/ext/notice/stream
          metadata:
            response-timeout: 1800000
        - id: solid-ext-notice
          uri: lb://ateng-solid-cloud-system
          order: 0
          predicates:
            - Path=/admin/ext/notice/**
ateng:
  cloud:
    gateway:
      dynamic-route:
        enabled: ${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}
        data-id: gateway-routes.json
```

**2. `CORS` 跨环境分层**

```yaml
# dev: 放行 admin-web 本地双主机
spring.cloud.gateway.globalcors:
  add-to-simple-url-handler-mapping: true
  cors-configurations:
    "[/**]":
      allowed-origins:
        - http://localhost:${SOLID_DEV_WEB_PORT:28000}
        - http://127.0.0.1:${SOLID_DEV_WEB_PORT:28000}
# prod: 默认关闭（Fail-Closed），仅按 SOLID_CORS_ENABLED + SOLID_CORS_ALLOWED_ORIGINS 显式开启
```

**3. 边界与防御**
- 三条主干路由禁止配置 `StripPrefix`，保持与前端及单体完全对称的 `/admin/**` 和 `/storage/local/download` 前缀。
- 下游 `cloud-auth` 与 `cloud-system` 必须统一保持 `ateng.boot.web.cors.enabled: false`，并叠加网关 `DedupeResponseHeader(..., RETAIN_FIRST)` 与 `exposed-headers: [X-Trace-Id, Content-Disposition]`，同时依托底座 `C12`（`GatewayTraceFilter` 移除转发前预写并在 `beforeCommit` 阶段无条件单值归一 `X-Trace-Id`）彻底根除重复跨域响应头、双写叠加 `X-Trace-Id` 与 Excel 导出文件名头丢失。

### 3.2 `C9` 分布式 `SaTokenDao`、`SA-SAME-TOKEN` 与零伪造切换

**1. 专属配置片段**

```yaml
sa-token:
  token-name: satoken
ateng:
  cloud:
    gateway:
      security:
        default-login-type: admin
        login-type-mappings:
          admin:
            - /admin/**
        exclude-paths:
          - /admin/auth/captcha
          - /admin/auth/login
          - /storage/local/download
        same-token-enabled: true
        sa-token-redis-dao-enabled: true
      tenant:
        allow-header: false
        allow-super-admin-switch: true
        platform-tenant-ids: ["0"]
        super-admin-roles:
          - super_admin
```

**2. 分布式与免鉴权路径边界验证**（实测覆盖 [`CloudGatewaySecurityAndObservabilityTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewaySecurityAndObservabilityTest.java)）

```text
GET /admin/system/user/page（无 Token）    -> 网关直接 401 阻断（不打向下游）
GET /admin/auth/captcha / /storage/local/download -> 网关放行并附带 X-SA-SAME-TOKEN 至下游
携带 admin 伪造角色切 X-Tenant-Id            -> 网关按非超管剔除，严禁越权切换
```

**3. 边界与防御**
- 严禁在网关启用自定义 `key-prefix` 对接 `SaTokenDao`，`C9` 能力原生保证网关响应式会话查验与下游 Servlet 写入基于同一 Redis 键空间对齐。
- `/storage/local/download` 在 `ateng-boot` 本地签名校验下免登录访问，网关将其纳入 `exclude-paths` 的同时仍为转发请求注入 `SA-SAME-TOKEN`，确保下游开启 `B27` `SameTokenGlobalFilter` 后既阻止绕过网关直击，又保障签名图片与下载链正常可用。

### 3.3 `B28` 响应式双端口隔离与 `C10` 端点收敛

**1. 专属配置片段**（基础 [`application.yml`](./src/main/resources/application.yml) + Nacos [`ateng-solid-cloud-gateway.yaml`](../../deploy/nacos/ateng-solid-cloud-gateway.yaml) 与生产 [`application-prod.yml`](./src/main/resources/application-prod.yml) 分层）

```yaml
# application.yml & deploy/nacos/ateng-solid-cloud-gateway.yaml（基础 + 端点开关收敛）
ateng:
  cloud:
    gateway:
      endpoint:
        enabled: true
        hyphenated-path: false   # C10: 禁用短横线别名 /actuator/ateng-gateway

# application-prod.yml（生产双端口隔离与 stealth-mode）
management:
  server:
    port: ${SOLID_GATEWAY_MANAGEMENT_PORT:29100}
    address: ${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}
  endpoints:
    web:
      exposure:
        include: ${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,atengGateway,nacosService}
ateng:
  boot:
    observability:
      security:
        stealth-mode: true
```

**2. 生产端点访问对照矩阵**

```text
GET :28100/actuator/health             -> HTTP 404（主业务端口物理隔离）
GET :29100/actuator/health/readiness  -> HTTP 200（仅 {status: UP}，hide details）
GET :29100/actuator/atengGateway      -> 无授权 Token 返 HTTP 404；带 X-Actuator-Token 返 HTTP 200
GET :29100/actuator/ateng-gateway     -> HTTP 404（C10 禁用短横线旁路）
```

**3. 边界与防御**
- `application.yml` 显式声明 `management.endpoint.health.group.readiness.include: readinessState,redis` 与 `whitelisted-endpoints: [health, info, prometheus]`，防止在没有持久层的网关节点上误判 `db` 状态导致探针永久红灯。
- `prod` 环境下未授权请求 `/actuator/atengGateway` 由 `B28` `ReactiveActuatorEndpointSecurityFilter` 直接吞没返回 `404` 隐身响应。

---

## 4. 测试保障与运行命令

| 测试类 | 核心覆盖点 |
| :--- | :--- |
| [`GatewayArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/GatewayArchitectureGuardTest.java) | WebFlux/Netty 纯净性、禁 Servlet/业务模块/Dubbo/字段注入/`@Value`/`@RefreshScope` 硬守卫 |
| [`GatewayYamlBaselineTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/GatewayYamlBaselineTest.java) | 五档 YAML（含 `application-local.example.yml`）路由、`Sa-Token`、`C9`/`C10`/`B28` 与 `CORS` 静态基线 |
| [`CloudConfigTemplatesContractTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudConfigTemplatesContractTest.java) | `application-cloud-local.example.yml`、Nacos 5 份模板、路由校验与全仓模板零明文凭据扫描 |
| [`CloudGatewaySecurityAndObservabilityTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewaySecurityAndObservabilityTest.java) | `WebTestClient` 路由转发断言、`401` 拦截、白名单放行 + `SA-SAME-TOKEN` 注入、`super_admin` 收敛与 `C9` 装配 |
| [`CloudGatewayProdObservabilityStealthTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayProdObservabilityStealthTest.java) | 双 Netty 端口隔离、`B28` 未授权 `404` 隐身、`X-Actuator-Token` 放行与 `C10` 无旁路验证 |
| [`CloudGatewayExtFileContractTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtFileContractTest.java) · [`CloudGatewayExtFileRouteIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtFileRouteIntegrationTest.java) | `solid-ext-file` 静态/Nacos 路由、60s 响应超时及网关鉴权转发验证 |
| [`CloudGatewayExtNoticeContractTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtNoticeContractTest.java) · [`CloudGatewayExtNoticeRouteIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtNoticeRouteIntegrationTest.java) | `solid-ext-notice-stream`（`order: -10` / `1800000ms`）与 `solid-ext-notice` 双路由契约、SSE `?userId` 拦截及实时转发验证 |

```bash
# 离线运行网关启动壳全量单测、配置契约及架构守卫
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-gateway -am -B

# 本地单壳启动 / 状态检查（前提：先启动 system 与 auth，Nacos 与 Redis 可达）
bash scripts/cloud.sh start gateway
```

---

## 5. 完整配置清单与文档索引

- **关键配置项与环境变量**：`server.port`（`${SOLID_GATEWAY_PORT:28100}`）、`management.server.port`（`${SOLID_GATEWAY_MANAGEMENT_PORT:29100}`）、`spring.cloud.gateway.routes`、`ateng.cloud.gateway.dynamic-route.{enabled,data-id}`（`${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}`）、`ateng.cloud.gateway.endpoint.{enabled,hyphenated-path}`、`sa-token.token-name: satoken`、`ateng.boot.satoken.gateway.{allow-header,allow-super-admin-switch,super-admin-roles,exclude-paths}`、`ateng.boot.observability.security.stealth-mode`、`SOLID_DEV_WEB_PORT`、`SOLID_CORS_{ENABLED,ALLOWED_ORIGINS}`、`SOLID_ACTUATOR_{TOKEN,ALLOWED_IPS,EXPOSURE_INCLUDE}`。
- **父模块与兄弟壳**：[`../README.md`](../README.md) · [`../CONTEXT.md`](../CONTEXT.md) · [`../ateng-solid-cloud-auth/README.md`](../ateng-solid-cloud-auth/README.md) · [`../ateng-solid-cloud-system/README.md`](../ateng-solid-cloud-system/README.md)
- **后端架构决策与规格**：[`ADR-0008`](../../docs/adr/0008-cloud-shells-runtime-and-security-convergence.md) · [`Spec 5` 规格](../../docs/specs/spec5-cloud-coexistence-spec.md)
