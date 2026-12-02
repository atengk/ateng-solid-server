# ateng-solid-cloud-auth · 微服务认证启动壳

> 一句话定位：[`ateng-solid-cloud`](../README.md) 下的无数据库 Servlet/MVC 微服务认证中心启动壳（业务口 `28101` / `prod` 管理口 `29101`），同源装配 [`ateng-solid-auth`](../../ateng-solid-auth/README.md) 与 [`ateng-solid-security`](../../ateng-solid-security/README.md)，通过 Dubbo Triple 与异步审计桥实现认证闭环。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 | 启动壳组件 / 端点 | 消费契约与核心机制 | 边界防御 | 锚定测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 无库认证宿主 | `SolidCloudAuthApplication` | `@SpringBootApplication` + `@ConfigurationPropertiesScan` | 严禁 `system`/JDBC/Flyway/WebFlux | [`CloudAuthArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthArchitectureGuardTest.java) |
| Dubbo 消费桥 | `CloudAuthDubboReferenceConfiguration` | 4 个 `ReferenceBean<T>`（覆盖 17 方法；`consumer-enabled` 开关） | 零字段注入；消费端异常转 `BusinessException(503/504)` | [`CloudAuthDubboReferenceConfigurationTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthDubboReferenceConfigurationTest.java) |
| 异步审计桥 | `CloudDomainEventPublisher` + `SolidOperateLogStorageProvider` | `@Primary` 拦截 `LoginAuditEvent`；`AsyncContext.wrap` | 异常吞并记 `error`，零 MQ 零阻塞 | [`CloudDomainEventPublisherTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudDomainEventPublisherTest.java) |
| 防穿透与探针 | `/admin/auth/**`、`:29101/actuator/**` | `B27` `SameTokenGlobalFilter` + `B25` 隐身 + 20s 排空 | 无 `SA-SAME-TOKEN` 拦截；`db.enabled: false` | [`CloudAuthRuntimeAndAuditTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthRuntimeAndAuditTest.java) |

---

## 1. 模块定位与职责边界

### 1.1 无数据库纯认证宿主与编译隔离
- **彻底剥离数据源与系统域实现**：仅依赖 `ateng-solid-auth`、`ateng-solid-security`、`ateng-cloud-{nacos,dubbo}`、`ateng-boot-observability`、`commons-pool2` 与 `caffeine`（见 [`pom.xml`](./pom.xml)），**绝对禁引入 `ateng-solid-system`、MyBatis-Plus、JDBC、Flyway、`ateng-cloud-{gateway,sentinel,seata}` 或任何 WebFlux 组件**。
- **架构守卫守护**：[`CloudAuthArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthArchitectureGuardTest.java) 禁止认证壳访问持久层、系统实现、自建业务 `*Controller`/`*Mapper`、字段注入、`@Value` 与 `@RefreshScope`。

### 1.2 与单体壳及系统壳的职责对称关系
- **对网关**：接收来自 `ateng-solid-cloud-gateway` 转发的 `/admin/auth/**` 请求，在 `B27` `SameTokenGlobalFilter` 全局防穿透下校验 `SA-SAME-TOKEN`。
- **对系统壳**：经由 [`CloudAuthDubboReferenceConfiguration`](./src/main/java/io/github/atengk/solid/cloud/auth/config/CloudAuthDubboReferenceConfiguration.java) 注册的 4 个 `ReferenceBean<T>`（覆盖全部 17 个远程方法）以 Dubbo 3 Triple + Fastjson2 + `SA-SAME-TOKEN` 直连 `ateng-solid-cloud-system`。

---

## 2. 核心架构与组件清点

| 组件类 | 注解与接口 | 核心职责 |
| :--- | :--- | :--- |
| [`SolidCloudAuthApplication`](./src/main/java/io/github/atengk/solid/cloud/auth/SolidCloudAuthApplication.java) | `@SpringBootApplication(scanBasePackages = "io.github.atengk.solid")`、`@ConfigurationPropertiesScan("io.github.atengk.solid")` | 启动无库认证 MVC 容器并触发 `ateng-solid-security` `AutoConfiguration`（使 4 组安全与审计 SPI 自动激活） |
| [`CloudAuthDubboReferenceConfiguration`](./src/main/java/io/github/atengk/solid/cloud/auth/config/CloudAuthDubboReferenceConfiguration.java) | `@Configuration(proxyBeanMethods = false)`、`@ConditionalOnProperty(..., name = "consumer-enabled", matchIfMissing = true)` | 以零字段注入 `@Bean` + `@DubboReference(check = false)` 工厂方法导出 `ReferenceBean<RemoteUserService>`、`ReferenceBean<RemoteTenantService>`、`ReferenceBean<RemotePermissionService>` 与 `ReferenceBean<RemoteAuditLogService>`（后者附加 `timeout = 3000, retries = 0`） |
| [`CloudDomainEventPublisher`](./src/main/java/io/github/atengk/solid/cloud/auth/event/CloudDomainEventPublisher.java) | `@Slf4j`、`@Primary`、`@Component`（显式构造器注入 `@Qualifier("applicationTaskExecutor")`）；实现 `DomainEventPublisher` | 将 `LoginAuditEvent` 转为 12 字段 `LoginAuditCommand`，经受管 `applicationTaskExecutor` + `AsyncContext.wrap` 异步调用 `RemoteAuditLogService#recordLoginAudit`；非审计事件透传进程内 `ApplicationEventPublisher` |

---

## 3. 场景化配置与边界防御

### 3.1 `Dubbo` 消费端零字段注入装配与容错

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml)）

```yaml
dubbo:
  application:
    qos-enable: false
    register-mode: interface
  registry:
    address: nacos://${spring.cloud.nacos.server-addr}
    register-mode: interface
    username: ${SOLID_NACOS_USERNAME:}
    password: ${SOLID_NACOS_PASSWORD:}
    use-as-config-center: false
    use-as-metadata-center: false
    parameters:
      namespace: ${SOLID_NACOS_NAMESPACE:}
  consumer:
    check: false
    group: ${SOLID_DUBBO_GROUP:ateng-solid}
    version: ${SOLID_DUBBO_VERSION:1.0.0}
```

**2. 工厂方法装配示例**（提取自 [`CloudAuthDubboReferenceConfiguration`](./src/main/java/io/github/atengk/solid/cloud/auth/config/CloudAuthDubboReferenceConfiguration.java)）

```java
@Bean
@DubboReference(check = false, timeout = 3000, retries = 0)
public ReferenceBean<RemoteAuditLogService> remoteAuditLogServiceReferenceBean() {
    return new ReferenceBean<>();
}
```

**3. 边界与防御**
- 4 个引用工厂方法刻意省略硬编码 `group`/`version`，统一继承 `dubbo.consumer.{group,version}`，并固定 `check = false`，保障 `cloud-auth` 可先于提供方起盘或容忍短时重连。
- 当单测需脱离注册中心独立运行（`ateng.solid.cloud.dubbo.consumer-enabled=false`），配置类完整退避让位给本地 `@MockitoBean`；线上则开启 `ateng.cloud.dubbo.exception.translate-consumer-rpc-exception: true`，将超时或无可用提供者等 `RpcException` 转译为受管 `BusinessException`。
- `dubbo.registry.{username,password}` 置顶配置避免含 `@` 等特殊字符的密码触发参数格式校验报错；`register-mode: interface` 确保与 `cloud-system` 接口级发现精确对齐。

### 3.2 零 MQ 异步审计桥与上下文快照透传

**1. 专属配置片段**

```yaml
ateng:
  boot:
    async:
      await-termination: 15s   # 优雅停机等待受管异步线程池排空在途登录与操作审计投递
```

**2. 异步投递与事务边界流**（提取自 [`CloudDomainEventPublisher`](./src/main/java/io/github/atengk/solid/cloud/auth/event/CloudDomainEventPublisher.java)）

```java
// 1. LoginAuditEvent 在 AsyncContext.wrap 包装的虚拟/平台受管线程池中异步发往远端系统壳
taskExecutor.execute(AsyncContext.wrap(() -> remoteAuditLogService.recordLoginAudit(command)));

// 2. publishAfterCommit 遵守本地事务回调；认证域内其它非 LoginAuditEvent 事件原样透传 ApplicationEventPublisher
```

**3. 边界与防御**
- `LoginAuditEvent` 异步投递与 `@OperateLog` 经共享 `SolidOperateLogStorageProvider` 转发的 `recordOperateLog` 在远程超时、连接中断或线程池队列拒绝（`RejectedExecutionException`）时全部就地捕获并记 `error` 日志，**绝不阻塞或覆盖登录、改资料、改密及强退主响应**。
- `CloudDomainEventPublisherTest` 验证 `AsyncContext.wrap` 在跨线程后仍完整保真 `TenantContextHolder`、`UserContextHolder` 与 `MDC traceId`，且对 `null` 事件显式抛 `NullPointerException`。

### 3.3 `B27` 零信任防穿透、去库探针与 `B28`/`B25` 双端口隐身

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml) 与 [`application-prod.yml`](./src/main/resources/application-prod.yml)）

```yaml
ateng:
  boot:
    web:
      cors:
        enabled: false
    satoken:
      same-token:
        enabled: true
        global-check: ${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}
management:
  endpoint:
    health:
      group:
        readiness:
          include: readinessState,redis
```

**2. `prod` 隔离与防穿透验收矩阵**

```text
无 SA-SAME-TOKEN 直击 :28101/admin/auth/info         -> HTTP 200 + code=403（B27 全局阻断）
携带 X-Actuator-Token 击 :29101/actuator/nacosService -> HTTP 200；无 Token 击 :29101 返 HTTP 404（B25）
直击 :28101/actuator/health（prod 双端口隔离）      -> NoResourceFoundException 返 Result 404（不含 status）
```

**3. 边界与防御**
- `cloud-auth` 绝对无数据源，`management.health.db.enabled: false` 与 `readiness: readinessState,redis` 避免 Actuator 错检数据库导致 K8s/脚本探针假失败。
- 全环境强制开启 `same-token.global-check` 仅放行 `/actuator/**` 等内置控制面，阻断任何跳过边缘网关的直连访问。

---

## 4. 测试保障与运行命令

| 测试类 | 核心覆盖点 |
| :--- | :--- |
| [`CloudAuthArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthArchitectureGuardTest.java) | 无库/无 `system`/无 `gateway` 编译边界、禁止自写 `@RestController`/`*Mapper`/字段注入/`@Value`/`@RefreshScope` |
| [`CloudAuthDubboReferenceConfigurationTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthDubboReferenceConfigurationTest.java) | 4 个无字段注入 `ReferenceBean<T>` 工厂契约、`consumer-enabled=false` 退避及消费端 `RpcException` 转译 `BusinessException` |
| [`CloudDomainEventPublisherTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudDomainEventPublisherTest.java) | `LoginAuditEvent` 12 字段转 `LoginAuditCommand`、`AsyncContext` 透传、异常/拒收吞并及 `publishAfterCommit` |
| [`CloudAuthRuntimeAndAuditTest`](./src/test/java/io/github/atengk/solid/cloud/auth/CloudAuthRuntimeAndAuditTest.java) | 以 `@TestConfiguration` `MockRemoteServicesConfiguration`（`Mockito.mock(...)`）模拟 4 个远端服务拉起完整 Web 上下文，验证 `B27` 拦截/放行、异步登录与操作审计双落库及五档 YAML |

```bash
# 离线运行认证启动壳全量单测与架构守卫
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-auth -am -B

# 本地单壳启动 / 日志追踪（前提：先启动 cloud-system）
bash scripts/cloud.sh start auth
```

---

## 5. 完整配置清单与文档索引

- **关键配置项与环境变量**：`server.port`（`28101`）、`management.server.port`（`${SOLID_AUTH_MANAGEMENT_PORT:29101}`）、`dubbo.application.{qos-enable,register-mode}`、`dubbo.registry.{register-mode,username,password}`（`${SOLID_NACOS_USERNAME}` / `${SOLID_NACOS_PASSWORD}`）、`dubbo.consumer.check: false`、`ateng.cloud.dubbo.{retries,timeout,same-token,exception.translate-consumer-rpc-exception}`、`ateng.solid.cloud.auth.consumer-enabled`、`ateng.solid.tenant.enabled`（`${SOLID_TENANT_ENABLED:false}`）、`ateng.solid.auth.captcha-enabled`（`${SOLID_AUTH_CAPTCHA_ENABLED:true}`）、`ateng.boot.satoken.same-token.global-check`（`${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}`）、`ateng.solid.auth.session-handle-secret`（`${SOLID_AUTH_SESSION_HANDLE_SECRET}`）、`ateng.boot.web.cors.enabled: false`、`management.health.db.enabled: false`。
- **父模块与兄弟壳**：[`../README.md`](../README.md) · [`../CONTEXT.md`](../CONTEXT.md) · [`../ateng-solid-cloud-gateway/README.md`](../ateng-solid-cloud-gateway/README.md) · [`../ateng-solid-cloud-system/README.md`](../ateng-solid-cloud-system/README.md)
- **后端架构决策与规格**：[`ADR-0008`](../../docs/adr/0008-cloud-shells-runtime-and-security-convergence.md) · [`Spec 5` 规格](../../docs/specs/spec5-cloud-coexistence-spec.md)
