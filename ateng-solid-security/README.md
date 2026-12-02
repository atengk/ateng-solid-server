# ateng-solid-security · 跨启动壳共享安全护栏薄模块

> 一句话定位：[`ateng-solid-server`](../README.md) 同源双装配体系（5 模块共享业务与安全核 + `bootstrap` 单体壳 + `cloud` 微服务三壳）的零持久层 MVC 运行时安全护栏模块，统一装配 `Sa-Token` 权限装载、超管切租户复核、`101005` 租户实时拦截与 `@OperateLog` 跨壳桥接 SPI。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 | 特性 / 组件 | SPI / 拦截器 / 配置键 | 边界条件与错误码 | 锚定测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 自动装配 | `SolidSecurityAutoConfiguration` | `@AutoConfiguration(before = {AtengWebAutoConfiguration, AtengSaTokenAutoConfiguration})` | `@ConditionalOnBean` + `@ConditionalOnMissingBean` 按需让位 | [`SolidSecuritySpiTest`](./src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) |
| 权限回源 | `SolidUserRolePermissionLoader` | `UserRolePermissionLoader` 三参重载 ➔ `RemotePermissionService` | 仅限 `admin` 登录体系；`null`/非数字返回 `[]` | [`SolidSecuritySpiTest`](./src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) |
| 超管切租户 | `TenantHeaderSwitchValidatorImpl` | `TenantHeaderSwitchValidator` + `ateng.solid.tenant.enabled` | 非法格式/关闭态切非 `0`/不可用抛 `100002`，绝不注销 `"0"` 会话 | [`SolidSecuritySpiTest`](./src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) |
| 运行时拦截 | `TenantAvailabilityInterceptor` + `SolidSecurityWebMvcConfigurer` | `/admin/**`（排除 `captcha`/`login`/`logout`），`order = 10` | 不可用非平台会话调用 `LoginHelper.logout("admin")` 并抛 `101005` | [`SolidSecuritySpiTest`](./src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) |
| 操作审计桥 | `SolidOperateLogStorageProvider` | `OperateLogStorageProvider` ➔ `RemoteAuditLogService#recordOperateLog` | 经 `ClientAgentFormatUtil` 统一 UA 粒度，映射 21 字段 `OperateAuditCommand` + UUID；异常记 `error` 不阻断 | [`SolidOperateLogStorageProviderTest`](./src/test/java/io/github/atengk/solid/security/SolidOperateLogStorageProviderTest.java) |

---

## 1. 模块定位与职责边界

### 1.1 核心职责与运行约束
- **只守边界，零持久层与零缓存客户端侵入**：仅依赖 [`ateng-solid-common`](../ateng-solid-common/README.md)、[`ateng-solid-system-api`](../ateng-solid-system-api/README.md)、`ateng-boot-web` 与 `ateng-boot-satoken`，所有跨域查询与审计投递全部经由 `Remote*Service` 契约接口执行，从而同时兼容单体同进程 Bean 直调与微服务 Dubbo Triple RPC 代理。
- **双层 ArchUnit 硬隔离（规则 16 与 17）**：[`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 明确阻断本模块引用 `ateng-solid-system`、`ateng-solid-auth`、`ateng-cloud-*`、MyBatis-Plus/JDBC 持久层、Spring Data Redis / Redisson 以及 Servlet 包以外的非拦截器耦合。

### 1.2 允许与禁止边界矩阵
| 维度 | 允许依赖与行为 | 绝对禁令 |
| :--- | :--- | :--- |
| **内部模块** | `ateng-solid-common`、`ateng-solid-system-api` | 严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*` |
| **底座依赖** | `ateng-boot-web`、`ateng-boot-satoken`（可选 `spring-boot-autoconfigure`） | 严禁引入持久层（`com.baomidou..`、`javax.sql..`、`spring-jdbc`）、Redis（`spring-data-redis`、`redisson`、`ateng-boot-redis`）与 `ateng-cloud-*` |
| **扩展形态** | 暴露条件自动装配 Bean 与 Spring MVC `HandlerInterceptor` | 严禁自建业务 Controller、Mapper、领域实体或直接发布静态工具状态 |

> 延伸背景与模块边界契约详见 [`CONTEXT.md`](./CONTEXT.md)、依赖坐标详见 [`pom.xml`](./pom.xml)、同源双装配守则见 [`../docs/agents/cloud-readiness.md`](../docs/agents/cloud-readiness.md)。

---

## 2. 核心架构与组件清点

本模块通过标准 Spring Boot 自动装配清单 [`AutoConfiguration.imports`](./src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports) 注册 [`SolidSecurityAutoConfiguration`](./src/main/java/io/github/atengk/solid/security/SolidSecurityAutoConfiguration.java)，全部 Bean 按依赖契约与缺失条件按需装配：

| 组件类 | 实现 / 注册角色 | 消费契约与核心能力 | 默认激活条件 |
| :--- | :--- | :--- | :--- |
| [`SolidSecurityAutoConfiguration`](./src/main/java/io/github/atengk/solid/security/SolidSecurityAutoConfiguration.java) | `@AutoConfiguration` | 通过方法参数注入配合 `@ConditionalOnBean` 与 `@ConditionalOnMissingBean` 按需装配 4 组安全与审计 SPI Bean（含 Web 拦截器配置） | 随 `AutoConfiguration.imports` 自动加载 |
| [`SolidUserRolePermissionLoader`](./src/main/java/io/github/atengk/solid/security/SolidUserRolePermissionLoader.java) | `UserRolePermissionLoader` | 消费 `RemotePermissionService`，实现三参 `loadRoles` / `loadPermissions` / `loadDirectPermissionsByUserId` 1:1 透传委派（`super_admin` `*:*:*` 由 `ateng-solid-system` `RemotePermissionServiceImpl` 返回） | `@ConditionalOnBean(RemotePermissionService.class)` |
| [`TenantHeaderSwitchValidatorImpl`](./src/main/java/io/github/atengk/solid/security/TenantHeaderSwitchValidatorImpl.java) | `TenantHeaderSwitchValidator` | 消费 `RemoteTenantService` 与 `SolidTenantProperties`，校验超级管理员切换 `X-Tenant-Id` 目标租户合法性与可用性 | `@ConditionalOnBean(RemoteTenantService.class)` |
| [`TenantAvailabilityInterceptor`](./src/main/java/io/github/atengk/solid/security/TenantAvailabilityInterceptor.java) | `HandlerInterceptor` | 消费 `RemoteTenantService` 与 `SolidTenantProperties`，对已停用或过期非平台租户实时注销当前会话并抛 `101005` | `@ConditionalOnWebApplication(SERVLET)` + `@ConditionalOnBean(RemoteTenantService.class)` |
| [`SolidSecurityWebMvcConfigurer`](./src/main/java/io/github/atengk/solid/security/SolidSecurityWebMvcConfigurer.java) | `WebMvcConfigurer` | 按 `order = 10` 注册 `TenantAvailabilityInterceptor` 至 `/admin/**`（排除 `/admin/auth/{captcha,login,logout}`） | 随 `TenantAvailabilityInterceptor` 同启 |
| [`SolidOperateLogStorageProvider`](./src/main/java/io/github/atengk/solid/security/SolidOperateLogStorageProvider.java) | `OperateLogStorageProvider` | 经 `ClientAgentFormatUtil` 统一归一化 `browser`/`os` 粒度，将 `OperateLogModel` 映射为 21 字段 `OperateAuditCommand` 并投递 `RemoteAuditLogService#recordOperateLog` | `@ConditionalOnBean(RemoteAuditLogService.class)` |

---

## 3. 场景化应用示例与边界防御

### 3.1 `Sa-Token` 权限装载与超管切租户 SPI

**1. 专属配置片段**

```yaml
ateng:
  boot:
    satoken:
      super-admin-roles:
        - super_admin
  solid:
    tenant:
      enabled: ${SOLID_TENANT_ENABLED:false}
```

**2. 装配与契约消费示例**（提取自 [`SolidUserRolePermissionLoader`](./src/main/java/io/github/atengk/solid/security/SolidUserRolePermissionLoader.java) 与 [`TenantHeaderSwitchValidatorImpl`](./src/main/java/io/github/atengk/solid/security/TenantHeaderSwitchValidatorImpl.java)）

```java
// 1. 权限装载：parseUserId / resolveTenantId 解析复合 ID 与有效租户（缺省先读 TenantContextHolder 再回落 PLATFORM_TENANT_ID）
Long parsedUserId = parseUserId(loginId);
Long resolvedTenantId = resolveTenantId(tenantId);
List<String> roleKeys = remotePermissionService.getRoleKeysByUserId(resolvedTenantId, parsedUserId);

// 2. 切租户复核：匿名/非数字/负数、未开启多租户却切非 0 租户或目标不可用均直接抛 BusinessException(100002)，合法返回 true
if (!remoteTenantService.isTenantAvailable(tenantId)) {
    throw new BusinessException(CommonBizResultCode.INVALID_TENANT_SWITCH);
}
return true;
```

**3. 边界与防御**
- `SolidUserRolePermissionLoader` 对非 `admin` 登录体系、空入参或 `Long.parseLong` 抛出 `NumberFormatException` 的非数字 ID 防御性短路返回空集合 `Collections.emptyList()`，不向上游穿透 RPC 或解析异常。
- 仅做契约透传与上下文租户补全；`super_admin` 全权限 `*:*:*` 展开与去重合并统一收敛在服务端 [`RemotePermissionServiceImpl`](../ateng-solid-system/src/main/java/io/github/atengk/solid/system/service/remote/RemotePermissionServiceImpl.java)。
- `TenantHeaderSwitchValidatorImpl` 拒绝匿名用户、空白/非数字或小于 `0` 的目标 `tenantId`；多租户关闭（`!tenantProperties.isEnabled()`）时仅放行平台租户 `0L`（非 `0L` 直接拒切）；格式合法且通过 `RemoteTenantService#isTenantAvailable` 校验后返回 `true`，任一失败统一抛出 `BusinessException(CommonBizResultCode.INVALID_TENANT_SWITCH)`（`100002`，永不返回 `false` 亦不注销超管自身 `"0"` 会话）。

### 3.2 多租户请求级实时熔断拦截（`101005`）

**1. 专属配置片段**

```yaml
ateng:
  solid:
    tenant:
      enabled: ${SOLID_TENANT_ENABLED:true}   # SolidTenantProperties Java 类默认 false；bootstrap/Cloud 模板按需覆写开启
```

**2. 拦截器链序与排除路径**（提取自 [`SolidSecurityWebMvcConfigurer`](./src/main/java/io/github/atengk/solid/security/SolidSecurityWebMvcConfigurer.java) 与 [`TenantAvailabilityInterceptor`](./src/main/java/io/github/atengk/solid/security/TenantAvailabilityInterceptor.java)）

```java
registry.addInterceptor(tenantAvailabilityInterceptor)
        .addPathPatterns("/admin/**")
        .excludePathPatterns(
                "/admin/auth/captcha",
                "/admin/auth/login",
                "/admin/auth/logout"
        )
        .order(10);
```

**3. 边界与防御**
- 执行顺序锁定在 `order = 10`，确保运行于 `AtengSaTokenInterceptor` 与 `AtengSaTokenTenantInterceptor` 之后、能安全读取登录态与工作租户上下文；平台租户 `0L` 与未登录匿名请求直接放行，绝不误伤。
- 当目标租户不可用（含多租户已关闭但会话归属非平台租户，或开启多租户时 `remoteTenantService.isTenantAvailable(tenantId)` 返回 `false`）时，调用 `LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE)` 销毁当前失效会话，随后立即抛出携带 `SolidConstants.TENANT_UNAVAILABLE_CODE`（编码 `101005`）与 `SolidConstants.TENANT_UNAVAILABLE_MSG` 的 `BusinessException`（线程上下文清理交由底座拦截器统一收口）。
- 网关层故意不实现 `GatewayTenantSwitchValidator`，统一由 `cloud-auth` 与 `cloud-system` 两壳装配的本拦截器及 `TenantHeaderSwitchValidatorImpl` 基于 `RemoteTenantService` 权威实时判定。

### 3.3 零持久层操作审计跨壳桥接

**1. 专属配置片段**

```yaml
ateng:
  boot:
    web:
      operate-log:
        enabled: true   # 开启 @OperateLog 切面采集后由 SolidOperateLogStorageProvider 统一转交
```

**2. 21 字段契约转换流**（提取自 [`SolidOperateLogStorageProvider`](./src/main/java/io/github/atengk/solid/security/SolidOperateLogStorageProvider.java)）

```java
Long effectiveTenantId = parseLongOrDefault(logModel.getTenantId(), SolidConstants.PLATFORM_TENANT_ID, "tenantId");
Long userId = parseLongOrDefault(logModel.getUserId(), null, "userId");
String extraJson = logModel.getExtra() != null && !logModel.getExtra().isEmpty()
        ? JsonUtil.toJsonString(logModel.getExtra())
        : null;
// 优先从已采集的原始 User-Agent 补全版本号，统一操作审计与登录审计展示粒度
ClientAgentSnapshot agent = ClientAgentFormatUtil.resolveOrFallback(
        logModel.getUserAgent(),
        logModel.getBrowser(),
        logModel.getOs()
);
OperateAuditCommand cmd = OperateAuditCommand.builder()
        .eventId(UUID.randomUUID().toString())
        .traceId(logModel.getTraceId())
        .tenantId(effectiveTenantId)
        .userId(userId)
        .userName(logModel.getUserName())
        .module(logModel.getModule())
        .operateType(logModel.getOperateType() != null ? logModel.getOperateType().getCode() : null)
        // ... 共 21 个字段：description、requestMethod、requestUrl、clientIp、operateLocation、browser(agent.browser())、os(agent.os())、requestParams、responseResult、status、costTime、errorMsg 等
        .extraJson(extraJson)
        .operateTime(logModel.getOperateTime())
        .build();
remoteAuditLogService.recordOperateLog(cmd);
```

**3. 边界与防御**
- 每次落库桥接主动生成全局唯一 UUID 作为 `eventId` 供服务端（`RemoteAuditLogServiceImpl`）执行 24 小时幂等去重；不传递任何异步线程无法感知的 Servlet 对象。
- 通过 `ClientAgentFormatUtil.resolveOrFallback` 补全带版本号的浏览器与操作系统指标并在无原始 `User-Agent` 时安全截断回退，确保操作审计与登录审计展示粒度一致。
- 捕获 `RemoteAuditLogService#recordOperateLog` 抛出的全部 `RuntimeException` 并就地记 `error` 日志，确保在微服务网络抖动、Dubbo 超时或下游不可用时**绝不阻断或覆盖业务主链路响应**。

---

## 4. 测试保障与运行命令

| 测试类 | 覆盖范围与核心断言 |
| :--- | :--- |
| [`SolidSecuritySpiTest`](./src/test/java/io/github/atengk/solid/security/SolidSecuritySpiTest.java) | 验证 `SolidUserRolePermissionLoader` 体系隔离、前缀 ID 与租户上下文兜底；`TenantHeaderSwitchValidatorImpl` 开关与 `100002` 拒切；`TenantAvailabilityInterceptor` 强退并抛 `101005`；`SolidSecurityAutoConfiguration` 按需条件装配与冲突让位（`@ConditionalOnMissingBean`） |
| [`SolidOperateLogStorageProviderTest`](./src/test/java/io/github/atengk/solid/security/SolidOperateLogStorageProviderTest.java) | 验证 `OperateLogModel` 到 21 字段 `OperateAuditCommand` 无损转换、原始 UA 版本号归一化与超长回退截断、唯一 `eventId` 生成、空对象短路保护及远程 RPC 异常吞并与业务零阻断 |

```bash
# 在 ateng-solid-server 目录单独运行 security 离线单元测试与全局 ArchUnit 第 16-17 条守卫
mvn test -pl ateng-solid-security,ateng-solid-bootstrap -am -B
```

---

## 5. 扩展边界与完整配置 / 错误码附录

- **扩展边界**：4 组 Bean 均标注 `@ConditionalOnMissingBean`，各启动壳或下游扩展模块（`ext-*`/`biz-*`）如需定制策略只需声明同类型 Bean 即可零入侵替换；拦截器链 `order = 10` 固定让位于认证校验之后。
- **关联配置与错误码**：
  - `ateng.solid.tenant.enabled`（[`SolidTenantProperties`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/properties/SolidTenantProperties.java)，Java 默认 `false`）：控制 `TenantHeaderSwitchValidatorImpl` 与 `TenantAvailabilityInterceptor` 多租户放行/阻断语义。
  - `100002`（`CommonBizResultCode.INVALID_TENANT_SWITCH`）：超管非法切换目标租户或目标不可用时抛出（不注销超管 `"0"` 会话）。
  - `101005`（`SolidConstants.TENANT_UNAVAILABLE_CODE`）：普通租户失效/过期/降回单租户时先强退会话再抛出。
- **架构决策与文档索引**：[`CONTEXT.md`](./CONTEXT.md) · [`ADR-0001`](../docs/adr/0001-five-module-cloud-ready-topology.md) · [`ADR-0008`](../docs/adr/0008-cloud-shells-runtime-and-security-convergence.md) · [`cloud-readiness.md`](../docs/agents/cloud-readiness.md) · [`Spec 5` 蓝图](../docs/specs/spec5-cloud-coexistence-blueprint.md) · [`Spec 5` 规格](../docs/specs/spec5-cloud-coexistence-spec.md)
