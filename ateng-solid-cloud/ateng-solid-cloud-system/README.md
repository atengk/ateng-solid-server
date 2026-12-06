# ateng-solid-cloud-system · 微服务系统数据启动壳

> 一句话定位：[`ateng-solid-cloud`](../README.md) 下的系统管理域数据宿主启动壳（HTTP 端口 `28102` / `prod` 管理口 `29102` / Dubbo Triple 端口 `30102`），同源装配 [`ateng-solid-system`](../../ateng-solid-system/README.md)、[`ateng-solid-security`](../../ateng-solid-security/README.md) 及 Wave 1 可插拔扩展（[`ext-file`](../../ateng-solid-ext-file/README.md)、[`ext-notice`](../../ateng-solid-ext-notice/README.md)），导出 6 个 `@DubboService` `DubboFacade` 门面并托管 MySQL/Flyway/Redis/S3 基础设施。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 | 启动壳组件 / 端点 | 核心机制与配置 | 边界防御 | 锚定测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 数据宿主与隔离 | `SolidCloudSystemApplication` | `@EnableDubbo` + `BeanFactoryPostProcessor` | 将 `facade.*` 设为 `autowireCandidate=false` 防注入冲突 | [`CloudSystemArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemArchitectureGuardTest.java) |
| 远程契约门面 | 6 个 `Remote*DubboFacade`（26 方法） | `@DubboService`、`protocol: tri`、`register-mode: interface` | Nacos 注册表剥离 `:30102` 防网关 HTTP 流量错投 | [`RemoteDubboFacadesUnitTest`](./src/test/java/io/github/atengk/solid/cloud/system/RemoteDubboFacadesUnitTest.java) |
| HTTP 与本地下载防穿透 | `/admin/system/**`、`/admin/ext/file/**`（`ext-file.enabled=true`）、`/admin/ext/notice/**`（含 SSE `/admin/ext/notice/stream`，`ext-notice.enabled=true`）、`/storage/local/download` | `B27` `SameTokenGlobalFilter` + `db/migration/{system,ext_file,ext_notice}/{vendor}` | 无 `SA-SAME-TOKEN` 返 `403`；`101005` 跨壳同样有效；`presign-endpoint` 独立签发公网直传链；SSE 守卫校验 `?userId`/`?tenantId` 伪造 | [`CloudSystemFacadeAndGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemFacadeAndGuardTest.java) · [`CloudSystemExtFileEnabledIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtFileEnabledIntegrationTest.java) · [`CloudSystemExtNoticeEnabledIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtNoticeEnabledIntegrationTest.java) |
| 双端口与最后下线 | `:29102/actuator/**` | `readiness.include` 锁定 3 项 + `20s` 排空预算 | 主业务口隔断 Actuator；无 Token 返 `404`（`B25`） | [`CloudSystemFacadeAndGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemFacadeAndGuardTest.java) |

---

## 1. 模块定位与职责边界

### 1.1 双协议共存与启动壳隔离原则
- **薄 `@DubboService` 门面 + 零业务重写**：系统壳核心逻辑 100% 来自 `ateng-solid-system`、`ateng-solid-security` 与可选扩展模块；自身仅提供 [`SolidCloudSystemApplication`](./src/main/java/io/github/atengk/solid/cloud/system/SolidCloudSystemApplication.java) 与 `facade` 包下 6 个 1:1 透传门面，禁止重写业务 Service、新建 `@RestController` 或 `*Mapper`。
- **架构守卫守护**：[`CloudSystemArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemArchitectureGuardTest.java) 严禁引入 `ateng-solid-auth`、WebFlux、`ateng-cloud-{gateway,sentinel,seata}`、字段注入、`@Value` 与 `@RefreshScope`，且硬性约束 `@DubboService` **仅允许** 标注于 `facade` 包下类名以 `DubboFacade` 结尾的类中。

---

## 2. 核心架构与组件清点

| 组件类 | 注解 / 机制 | 职责与契约对齐明细 |
| :--- | :--- | :--- |
| [`SolidCloudSystemApplication`](./src/main/java/io/github/atengk/solid/cloud/system/SolidCloudSystemApplication.java) | `@SpringBootApplication`、`@AutoConfigurationPackage`、`@ConfigurationPropertiesScan`、`@EnableDubbo(scanBasePackages = "...facade")` | 通过静态 `BeanFactoryPostProcessor dubboFacadeAutowireIsolationPostProcessor()` 将 `facade.*` 标记为 `autowireCandidate=false`，避免与原生 `Remote*ServiceImpl` 发生按类型自动注入冲突或自注入 |
| [`RemoteUserDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteUserDubboFacade.java) | `@DubboService` · 实现 `RemoteUserService` | 1:1 透传 **8** 个方法：`getAuthUserByUsername`、`getAuthUserById`、`getAdminProfile`、`getPersonalProfile`、`updatePersonalProfile`、`uploadAvatar`、`updatePasswordHash`、`upgradePasswordHash` |
| [`RemoteTenantDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteTenantDubboFacade.java) | `@DubboService` · 实现 `RemoteTenantService` | 1:1 透传 **3** 个方法：`getTenantByCode`、`getTenantById`、`isTenantAvailable` |
| [`RemotePermissionDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemotePermissionDubboFacade.java) | `@DubboService` · 实现 `RemotePermissionService` | 1:1 透传 **4** 个方法：`getRoleKeysByUserId`、`getPermissionsByRoleKey`、`getDirectPermissionsByUserId`、`getRouteMenusByUserId` |
| [`RemoteAuditLogDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteAuditLogDubboFacade.java) | `@DubboService` · 实现 `RemoteAuditLogService` | 1:1 透传 **2** 个方法：`recordLoginAudit`、`recordOperateLog` |
| [`RemoteExtensionDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteExtensionDubboFacade.java) | `@DubboService` · 实现 `RemoteExtensionService` | 1:1 透传 **2** 个方法：`listSystemExtensions`、`resolveTenantGrantedExtensions` |
| [`RemoteRecipientDubboFacade`](./src/main/java/io/github/atengk/solid/cloud/system/facade/RemoteRecipientDubboFacade.java) | `@DubboService` · 实现 `RemoteRecipientService` | 1:1 透传 **7** 个方法：`listActiveDeptOptions`、`listActiveRoleOptions`、`listActiveUserOptions`、`listUsersByIds`、`resolveActiveUserIdsByDeptIds`、`resolveActiveUserIdsByRoleIds`、`resolveActiveUserIdsByUserIds` |

---

## 3. 场景化配置与边界防御

### 3.1 `Dubbo` `Triple` 服务端暴露与多协议注册隔离

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml)）

```yaml
dubbo:
  application:
    qos-enable: false
    register-mode: interface
    protocol: tri
  registry:
    address: nacos://${spring.cloud.nacos.server-addr}
    register-mode: interface
    username: ${SOLID_NACOS_USERNAME:}
    password: ${SOLID_NACOS_PASSWORD:}
    use-as-config-center: false
    use-as-metadata-center: false
    parameters:
      namespace: ${SOLID_NACOS_NAMESPACE:}
  protocol:
    name: tri
    port: ${SOLID_DUBBO_PORT:30102}
    serialization: fastjson2
  provider:
    group: ${SOLID_DUBBO_GROUP:ateng-solid}
    version: ${SOLID_DUBBO_VERSION:1.0.0}
ateng:
  cloud:
    dubbo:
      same-token:
        enabled: true
        check: true
```

**2. `Autowire` 隔离后置处理器示例**（提取自 [`SolidCloudSystemApplication`](./src/main/java/io/github/atengk/solid/cloud/system/SolidCloudSystemApplication.java)）

```java
@Bean
static BeanFactoryPostProcessor dubboFacadeAutowireIsolationPostProcessor() {
    return beanFactory -> {
        for (String beanName : beanFactory.getBeanDefinitionNames()) {
            BeanDefinition bd = beanFactory.getBeanDefinition(beanName);
            String className = bd.getBeanClassName();
            if (className != null && className.startsWith(FACADE_PACKAGE_PREFIX)) {
                bd.setAutowireCandidate(false);
            }
        }
    };
}
```

**3. 边界与防御**
- **HTTP 与 Triple 注册表物理隔离**：配置 `dubbo.{application,registry}.register-mode: interface` 与 `dubbo.application.protocol: tri`，使 Nacos 服务 `ateng-solid-cloud-system` **严格只注册 `:28102` HTTP 实例**，绝不混入 `:30102`，防止网关 `lb://ateng-solid-cloud-system` 错发 HTTP 流量至 Triple Netty 端口；4 个 RPC 服务另通过 `providers:io.github.atengk.solid.system.api.service.*` 接口级注册供 `cloud-auth` 订阅。
- **Facade 去注入候选防碰撞**：将 `@DubboService` Facade 置为 `autowireCandidate=false`，使 `ateng-solid-security` 及内部 Bean 注入 `Remote*Service` 时确定命中原生 `Remote*ServiceImpl`，而不影响 Dubbo `ServiceBean` 按名称导出远程服务。
- **`Same-Token` 提供者验签**：`ateng.cloud.dubbo.same-token.check: true` 配合 `B27` `ateng.boot.satoken.same-token.global-check`，确保 HTTP `/admin/system/**`、`/storage/local/download` 与 Triple `30102` 双口均拒绝绕过网关或伪造 `SA-SAME-TOKEN` 的直连调用。

### 3.2 `Flyway` 域迁移、S3/`local` 双储与共享租户拦截

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml)）

```yaml
spring:
  flyway:
    enabled: false
    locations:
      - classpath:db/migration/system/{vendor}
    table: ${SOLID_FLYWAY_TABLE:flyway_schema_history}
ateng:
  boot:
    web:
      enum:
        enabled: true
        endpoint-enabled: false
        scan-packages:
          - io.github.atengk.solid
          - io.github.atengk.boot.core.audit
    storage:
      local:
        download-endpoint-enabled: true
        upload-endpoint-enabled: false
```

**2. 多模态行为边界对照**

```text
GET /storage/local/download?path=...&...     -> 携带 SA-SAME-TOKEN 经网关放行下载；无 SameToken 直击 :28102 返 403
携带已停用/过期租户合法会话直连 /admin/system/** -> 经 security TenantAvailabilityInterceptor 强退并抛 101005
GET /admin/system/enums                       -> SysEnumController 接管（关闭底座原生 /api/system/enums）
```

**3. 边界与防御**
- `ateng-solid-system` 自持 `classpath:db/migration/system/{vendor}` 方言各自完整迁移脚本；与单体共享本地测试库时保持 `flyway_schema_history` 默认表名免迁移冲突，独立微服务拆库则通过 `SOLID_FLYWAY_TABLE` 参数化定制。
- 上传头像/附件由 `ateng.boot.storage.type` 控制（默认 `s3` 对接 RustFS/MinIO，回退 `local` 时仅开启加密签名下载端点 `download-endpoint-enabled: true` 并关闭直传上传端点）。

### 3.3 双端口隔离、`B25` 隐身防御与停机排空收口

**1. 专属配置片段**（[`application.yml`](./src/main/resources/application.yml) 与 [`application-prod.yml`](./src/main/resources/application-prod.yml)）

```yaml
management:
  endpoint:
    health:
      group:
        readiness:
          include: readinessState,dynamicDatasource,redis
ateng:
  boot:
    async:
      await-termination: 15s
    web:
      shutdown:
        drain-timeout: 5s
  cloud:
    nacos:
      drain-timeout: 5s
    dubbo:
      application:
        shut-wait: 10s
```

**2. 生产双端口与停机时序**

```text
business port :28102  /actuator/health               -> NoResourceFoundException 返 Result 404（不含 status）
mgmt port     :29102  /actuator/health/readiness     -> HTTP 200（readinessState, dynamicDatasource, redis）
mgmt port     :29102  /actuator/nacosService         -> 无 Token 404（B25 隐身）；带 X-Actuator-Token 200
停机顺序                                              -> 最后下线，预留 5s 摘流 + 10s Triple 排空
```

**3. 边界与防御**
- `readiness` 探针在基础 `application.yml` 中通过 `management.endpoint.health.group.readiness.include: readinessState,dynamicDatasource,redis` 与 `management.health.db.enabled: false` 锁定就绪检查项（排除不稳定外部对象存储及原生单库默认指示器；`application-test.yml` 另外设置 `ateng.boot.observability.health.storage.enabled: false`）。
- `prod` 环境下未配置或非法调用 `/actuator/pre-stop`、`/actuator/nacosService` 由 `ActuatorEndpointSecurityFilter` 直接返回 `404`。

---

## 4. 测试保障与运行命令

| 测试类 | 核心覆盖点 |
| :--- | :--- |
| [`CloudSystemArchitectureGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemArchitectureGuardTest.java) | `@DubboService` 限 `facade`、`DubboFacade` 命名校验、禁 `auth`/WebFlux/`gateway`/字段注入/`@Value`/`@RefreshScope` |
| [`RemoteDubboFacadesUnitTest`](./src/test/java/io/github/atengk/solid/cloud/system/RemoteDubboFacadesUnitTest.java) | 4 个 `*DubboFacade` 覆盖全部 17 个远程契约方法的 1:1 参数与返回值透传单元测试 |
| [`CloudSystemFacadeAndGuardTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemFacadeAndGuardTest.java) | H2 + Flyway 全上下文启动：验证 Autowire 隔离、门面导出、`101005` 租户熔断、`B27` `/storage/local/download` 与五档 YAML |
| [`CloudSystemExtFileAssemblyIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtFileAssemblyIntegrationTest.java) · [`CloudSystemExtFileEnabledIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtFileEnabledIntegrationTest.java) | 验证 `ext-file` 开关双态装配、Flyway 独立迁移表与 `/admin/ext/file/**` 集成闭环 |
| [`CloudSystemExtNoticeAssemblyIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtNoticeAssemblyIntegrationTest.java) · [`CloudSystemExtNoticeEnabledIntegrationTest`](./src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtNoticeEnabledIntegrationTest.java) | 验证 `ext-notice` 开关双态装配、Flyway 独立迁移表、SSE 守卫与 `/admin/ext/notice/**` 集成闭环 |

```bash
# 离线运行系统启动壳全量单测与架构守卫
mvn test -pl ateng-solid-cloud/ateng-solid-cloud-system -am -B

# 本地单壳启动 / 重启调试
bash scripts/cloud.sh start system
```

---

## 5. 完整配置清单与文档索引

- **关键配置项与环境变量**：`server.port`（`${SOLID_SYSTEM_PORT:28102}`）、`management.server.port`（`${SOLID_SYSTEM_MANAGEMENT_PORT:29102}`）、`dubbo.application.{qos-enable,register-mode,protocol}`（`tri`）、`dubbo.protocol.{name,port,serialization,payload}`（`${SOLID_DUBBO_PORT:30102}`/`fastjson2`）、`dubbo.registry.{register-mode,username,password}`、`ateng.boot.mybatis-plus.tenant.enabled` 与 `ateng.solid.tenant.enabled`（统一绑定 `${SOLID_TENANT_ENABLED:false}`）、`ateng.boot.satoken.same-token.global-check`（`${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}`）、`ateng.boot.web.cors.enabled: false`、`ateng.boot.web.enum.endpoint-enabled: false`、`management.health.db.enabled: false`、`management.endpoint.health.group.readiness.include`、`SOLID_DB_*`、`SOLID_CRYPTO_SECRET_KEY`、`SOLID_S3_*`。
- **父模块与兄弟壳**：[`../README.md`](../README.md) · [`../CONTEXT.md`](../CONTEXT.md) · [`../ateng-solid-cloud-gateway/README.md`](../ateng-solid-cloud-gateway/README.md) · [`../ateng-solid-cloud-auth/README.md`](../ateng-solid-cloud-auth/README.md)
- **后端架构决策与规格**：[`ADR-0008`](../../docs/adr/0008-cloud-shells-runtime-and-security-convergence.md) · [`Spec 5` 规格](../../docs/specs/spec5-cloud-coexistence-spec.md)
