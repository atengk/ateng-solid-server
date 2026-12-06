# ateng-solid-cloud · 微服务启动壳聚合目录

> 一句话定位：[`ateng-solid-server`](../README.md) 基于 `ateng-cloud` 极简三件套（`gateway + nacos + dubbo`）装配共享业务与安全核的微服务三壳聚合父模块（`28101`/`28102`/`28100` 对外契约与 `bootstrap` 单体 100% 对称）。

---

## 0. 对外契约与能力全景速查矩阵

| 子壳 / 配置切面 | 业务口 (`prod` 管理口) | 核心中间件与底座能力 | 关键约束与安全红线 | 锚定测试 / 配置真源 |
| :--- | :---: | :--- | :--- | :--- |
| [`ateng-solid-cloud-gateway`](./ateng-solid-cloud-gateway/README.md) | `28100` (`29100`) | `ateng-cloud-gateway` + `nacos` + `reactive redis` | 独占 WebFlux；集中鉴权、`CORS` 收口、`C9`/`C10`/`B28`、`SA-SAME-TOKEN` | [`GatewayYamlBaselineTest`](./ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/GatewayYamlBaselineTest.java) |
| [`ateng-solid-cloud-auth`](./ateng-solid-cloud-auth/README.md) | `28101` (`29101`) | `ateng-cloud-{nacos,dubbo}` + `auth` + `security` | 绝对无库/无 `system`；4 个 `ReferenceBean` + `CloudDomainEventPublisher` + `B25`/`B27` | [`CloudAuthRuntimeAndAuditTest`](./ateng-solid-cloud-auth/src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthRuntimeAndAuditTest.java) |
| [`ateng-solid-cloud-system`](./ateng-solid-cloud-system/README.md) | `28102` (`29102`) / Triple `30102` | `ateng-cloud-{nacos,dubbo}` + `system` + `security` + `ext-{file,notice}` | 6 个 `@DubboService` `DubboFacade` 隔离开箱；`register-mode: interface`；MySQL/PostgreSQL + Flyway `{system,ext_file,ext_notice}`/S3 | [`CloudSystemFacadeAndGuardTest`](./ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemFacadeAndGuardTest.java) |
| 本地共享与 Nacos 模板 | `nacos DEFAULT_GROUP` | `application-cloud-local.example.yml` + `deploy/nacos/*` | 零明文占位符；`optional:` 本地直联与 Nacos 配置集同源对齐 | [`CloudConfigTemplatesContractTest`](./ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudConfigTemplatesContractTest.java) |

---

## 1. 模块定位与职责边界

### 1.1 微服务启动壳拓扑定位
- **只做启动胶水与协议桥接，零业务域侵入**：共享业务实现（`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-security`、`ateng-solid-system`、`ateng-solid-auth`）保持零 Cloud/Dubbo/WebFlux 依赖；3 个启动壳分别承接边缘网关、认证无库壳与系统数据壳，禁止在壳内自建业务 `*Controller`、`*Mapper`、字段注入或 `@RefreshScope`。
- **精简三件套与明确延后边界**：默认接入 `ateng-cloud-gateway` + `ateng-cloud-nacos` + `ateng-cloud-dubbo`（Triple + Fastjson2）；`ateng-cloud-sentinel`、`ateng-cloud-seata` 与 MQ 中间件暂不接入，跨服登录审计与 `@OperateLog` 采用 `system-api` + Dubbo 异步 RPC 闭环。

```mermaid
flowchart LR
    WEB["ateng-solid-admin-web<br/>(:28000 /Admin UI · 零修改契约)"] --> GW["ateng-solid-cloud-gateway<br/>(WebFlux · :28100 / prod :29100)"]
    GW -->|"lb://ateng-solid-cloud-auth<br/>/admin/auth/** + SA-SAME-TOKEN"| AUTH["ateng-solid-cloud-auth<br/>(MVC 无库壳 · :28101 / prod :29101)"]
    GW -->|"lb://ateng-solid-cloud-system<br/>/admin/{system,ext}/** + /storage/local/download"| SYS["ateng-solid-cloud-system<br/>(MVC 数据壳 · :28102 / prod :29102 / Triple :30102)"]
    AUTH <-->|"Dubbo 3 Triple + Fastjson2 + SA-SAME-TOKEN<br/>(Remote*Service · register-mode: interface)"| SYS
    NACOS[("Nacos 注册/配置中心")] -.-> GW & AUTH & SYS
    REDIS[("Redis 共享令牌/路由/限流/幂等")] -.-> GW & AUTH & SYS
    MYSQL[("MySQL 8 / PostgreSQL<br/>ateng_solid + Flyway")] -.-> SYS
```

---

## 2. 核心架构与三壳对照矩阵

| 子模块 | 业务端口 (`prod` 管理口) | 内部核依赖 | 底座核心组件 | 职责摘要与关键禁止边界 |
| :--- | :---: | :--- | :--- | :--- |
| [`ateng-solid-cloud-gateway`](./ateng-solid-cloud-gateway/README.md) | `28100` (`29100`) | 无（不引入业务/安全核） | `ateng-cloud-gateway`、`ateng-cloud-nacos`、`spring-boot-starter-data-redis-reactive`、`ateng-boot-observability` | WebFlux 边缘零信任网关：静态保底与 Nacos 动态路由、`Sa-Token` 集中鉴权与 `SA-SAME-TOKEN` 签发、`CORS` 收口；**禁引入 Servlet/MVC/JDBC/Dubbo/业务核** |
| [`ateng-solid-cloud-auth`](./ateng-solid-cloud-auth/README.md) | `28101` (`29101`) | `auth`、`security`（传递 `common`+`system-api`） | `ateng-cloud-nacos`、`ateng-cloud-dubbo`、`ateng-boot-observability`、`commons-pool2`、`caffeine` | 认证无库服务壳：装配 `/admin/auth/**`、4 个 `@DubboReference` Bean、`CloudDomainEventPublisher` 异步审计桥、`B27`/`B25` 收敛；**禁引入 `system` 与 JDBC/Flyway** |
| [`ateng-solid-cloud-system`](./ateng-solid-cloud-system/README.md) | `28102` (`29102`) / Triple `30102` | `system`、`security`、`ext-file`、`ext-notice`（条件开关，默认 `false`） | `ateng-cloud-nacos`、`ateng-cloud-dubbo`、`ateng-boot-{flyway,observability,realtime}`、`commons-pool2`、`caffeine` | 系统数据服务壳：装配 `/admin/system/**`、`/admin/ext/file/**`、`/admin/ext/notice/**`（含 SSE `/admin/ext/notice/stream`）与 `/storage/local/download`、6 个 `@DubboService` `Remote*DubboFacade`、Flyway 与数据库/S3；**禁引入 `auth` 与 WebFlux** |

> 完整父子依赖管理与 BOM 排序铁律（`ateng-boot-bom` 必须置于 `ateng-cloud-bom` 之前）见 [`../pom.xml`](../pom.xml) 与 [`CONTEXT.md`](./CONTEXT.md)。

---

## 3. 场景化配置与联调矩阵

### 3.1 三壳共享配置导入链与 Nacos 模板目录

**1. 专属配置片段**（[`application-cloud-local.example.yml`](./application-cloud-local.example.yml) 与各壳 `application-dev.yml`）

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

**2. 本地共享模板与 Nacos 标准配置集清单**

```text
ateng-solid-server/
├── ateng-solid-cloud/
│   └── application-cloud-local.example.yml   # 复制为 application-cloud-local.yml（已 .gitignore）供三壳共享连接串
└── deploy/nacos/
    ├── ateng-solid-common.yaml               # 公共 Redis、Dubbo 协调参数与可观测脱敏基线
    ├── ateng-solid-cloud-gateway.yaml        # 网关 CORS、限流、动态路由开关与安全头
    ├── ateng-solid-cloud-auth.yaml           # 认证无库壳会话超时、验证码与句柄密钥占位
    ├── ateng-solid-cloud-system.yaml         # 数据源、Flyway、多租户、加密密钥与 S3 占位
    └── gateway-routes.json                   # NacosRouteDefinitionRepository 标准动态路由 JSON（solid-auth/system/storage-local）
```

**3. 边界与防御**
- `spring.config.import` **严禁** 写入基础 `application.yml`，仅按 `dev`/`prod` 分层声明，保障 `application-test.yml` 离线单测物理免疫本地文件与外部 Nacos 连接。
- 所有入库模板均由 [`CloudConfigTemplatesContractTest`](./ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudConfigTemplatesContractTest.java) 全量扫描：敏感凭据必须采用 `${SOLID_*}` 或 `YOUR_*` 大写占位符，严禁出现明文密钥、私有内网 IPv4、盘符路径或 `@RefreshScope`。

### 3.2 `Dubbo` `Triple` 跨服发现与多协议端口隔离基线

**1. 专属配置片段**（`deploy/nacos/ateng-solid-common.yaml`、`cloud-system` 与 `cloud-auth` `application.yml`）

```yaml
dubbo:
  application:
    qos-enable: false               # 关闭 22222 QoS 端口，防止同机启动 system/auth 端口冲突
    register-mode: interface        # 仅按 providers:* 接口级发现，禁止向 HTTP 同名服务注入 Triple :30102 实例
    protocol: tri                   # cloud-system 显式声明首选协议为 tri
  registry:
    register-mode: interface
    username: ${SOLID_NACOS_USERNAME:}
    password: ${SOLID_NACOS_PASSWORD:}
    use-as-config-center: false
    use-as-metadata-center: false
```

**2. 消费端异步非阻断装配约定**

```yaml
ateng:
  cloud:
    dubbo:
      retries: 0                    # 防非幂等写重试风暴
      timeout: 5000ms
      application:
        shut-wait: 10s
      exception:
        translate-consumer-rpc-exception: true
      same-token:
        enabled: true               # Triple 内网透传 SA-SAME-TOKEN，cloud-system 开启 check: true
```

**3. 边界与防御**
- **同服务名双协议防碰撞根因**：`ateng-cloud-dubbo` 默认 `registerMode = "instance"`，若不显式收敛为 `dubbo.{application,registry}.register-mode: interface`，`cloud-system` 会同时向 Nacos `ateng-solid-cloud-system` 服务注册 `:28102`（Spring Cloud HTTP）与 `:30102`（Dubbo Triple）两个实例，导致 `cloud-gateway` `lb://ateng-solid-cloud-system` 轮询将 HTTP 请求发往 Triple 端口引发 `HttpStatusException: Invoker not found`。显式锁定 `interface` 模式后，Nacos `ateng-solid-cloud-system` 仅保留纯 `:28102` HTTP 实例，而 `cloud-auth` 经由 `providers:io.github.atengk.solid.system.api.service.*` 接口发现精准直连 `:30102`。
- **`Nacos` 凭据一级字段**：`dubbo.registry.{username,password}` 显式置顶传参（不放 `parameters` Map 内），防止密码含 `@` 等符号时触发 Dubbo `ConfigValidationUtils` 参数字符集报错。

### 3.3 双态同源与生产 Fail-Fast / 双端口隔离

**1. 专属配置片段**（`application-prod.yml`）

```yaml
management:
  server:
    port: ${SOLID_SYSTEM_MANAGEMENT_PORT:29102}   # 网关 29100 / 认证 29101 / 系统 29102
    address: ${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}
ateng:
  cloud:
    nacos:
      network:
        fail-on-loopback: ${SOLID_NACOS_FAIL_ON_LOOPBACK:true}
```

**2. `prod` 必填环境变量差异矩阵**

```text
三壳通用必填: SOLID_NACOS_SERVER, SOLID_REDIS_HOST, SOLID_REDIS_PASSWORD
cloud-auth   : SOLID_AUTH_SESSION_HANDLE_SECRET（无需 DB 与 S3）
cloud-system : SOLID_DB_URL, SOLID_DB_USERNAME, SOLID_DB_PASSWORD, SOLID_CRYPTO_SECRET_KEY,
               SOLID_S3_ENDPOINT, SOLID_S3_BUCKET, SOLID_S3_ACCESS_KEY, SOLID_S3_SECRET_KEY
```

**3. 边界与防御**
- 生产环境开启 `ateng.boot.observability.security.stealth-mode: true` 与子上下文安全拦截：未携带 `X-Actuator-Token` 访问非白名单管理端点（`health,info,prometheus` 之外如 `/actuator/atengGateway`、`/actuator/nacosService`、`/actuator/pre-stop`）统一返回 `404` 隐身。
- 优雅停机遵循 `admin-web ➔ gateway ➔ auth ➔ system` 逆序编排与 3 段串行排空预算（`nacos.drain-timeout: 5s` + `web.shutdown.drain-timeout: 5s` + `dubbo.application.shut-wait: 10s` = `20s` 总排空预算，符合 `<= 20s` 上限；实测开发态/生产态全栈逆序停机耗时 `< 20s`）。

---

## 4. 测试保障与运行命令

### 4.1 离线全量单元测试与跨壳守卫
- 三壳单元测试覆盖：`GatewayArchitectureGuardTest`、`GatewayYamlBaselineTest`、`CloudConfigTemplatesContractTest`、`CloudGatewaySecurityAndObservabilityTest`、`CloudGatewayProdObservabilityStealthTest`（网关）；`CloudAuthArchitectureGuardTest`、`CloudAuthDubboReferenceConfigurationTest`、`CloudAuthRuntimeAndAuditTest`、`CloudDomainEventPublisherTest`（认证）；`CloudSystemArchitectureGuardTest`、`CloudSystemFacadeAndGuardTest`、`RemoteDubboFacadesUnitTest`（系统）。

```bash
# 在 ateng-solid-server 目录离线编译并全量运行含微服务三壳在内的 11 个 Reactor 单元
mvn clean test -B -T 1C -nsu
```

### 4.2 工作区双模式与容器运维命令（[`cloud.sh`](../scripts/cloud.sh) / [`compose.cloud.yaml`](../deploy/compose/compose.cloud.yaml)）

```bash
# 本地源码态：前置巡检 / 重构建 JAR / 全栈拉起 / 状态与优雅逆序停机（在根工作区执行）
bash scripts/solid.sh --mode cloud check
bash scripts/solid.sh --mode cloud build
bash scripts/solid.sh --mode cloud start --build
bash scripts/solid.sh --mode cloud status
bash scripts/solid.sh --mode cloud stop

# 容器编排态：在 ateng-solid-server 目录使用 Cloud 三壳 Compose 启停
docker compose -f deploy/compose/compose.cloud.yaml up -d --build
```

---

## 5. 完整环境变量清单与文档索引

- **通用基础设施变量**：`SOLID_NACOS_SERVER`、`SOLID_NACOS_NAMESPACE`、`SOLID_NACOS_USERNAME`、`SOLID_NACOS_PASSWORD`、`SOLID_NACOS_CLUSTER`、`SOLID_NACOS_FAIL_ON_LOOPBACK`、`SOLID_REDIS_{HOST,PORT,PASSWORD,DATABASE}`、`SOLID_DUBBO_{GROUP,VERSION}`、`SOLID_SAME_TOKEN_GLOBAL_CHECK`、`SOLID_TENANT_ENABLED`（默认 `false`，同步对齐 `auth`/`system` 多租户开关）、`SOLID_AUTH_CAPTCHA_ENABLED`（默认 `true`，控制认证壳图形验证码开关）。
- **分壳专属差异**：`cloud-auth` 需 `SOLID_AUTH_SESSION_HANDLE_SECRET`（零 DB）；`cloud-system` 需 `SOLID_DB_*`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_S3_*`；`prod` 三壳另需管理端口与 `SOLID_ACTUATOR_{TOKEN,ALLOWED_IPS}`。
- **子模块详档**：[`ateng-solid-cloud-gateway/README.md`](./ateng-solid-cloud-gateway/README.md) · [`ateng-solid-cloud-auth/README.md`](./ateng-solid-cloud-auth/README.md) · [`ateng-solid-cloud-system/README.md`](./ateng-solid-cloud-system/README.md)
- **模块上下文与模板**：[`CONTEXT.md`](./CONTEXT.md) · [`application-cloud-local.example.yml`](./application-cloud-local.example.yml) · [`gateway-routes.json`](../deploy/nacos/gateway-routes.json) · [`ateng-solid-common.yaml`](../deploy/nacos/ateng-solid-common.yaml) · [`ateng-solid-cloud-gateway.yaml`](../deploy/nacos/ateng-solid-cloud-gateway.yaml) · [`ateng-solid-cloud-auth.yaml`](../deploy/nacos/ateng-solid-cloud-auth.yaml) · [`ateng-solid-cloud-system.yaml`](../deploy/nacos/ateng-solid-cloud-system.yaml)
- **架构决策与规格**：[`ADR-0003`](../docs/adr/0003-monolith-and-cloud-coexistence-architecture.md) · [`ADR-0008`](../docs/adr/0008-cloud-shells-runtime-and-security-convergence.md) · [`Spec 5` 蓝图](../docs/specs/spec5-cloud-coexistence-blueprint.md) · [`Spec 5` 规格](../docs/specs/spec5-cloud-coexistence-spec.md)
