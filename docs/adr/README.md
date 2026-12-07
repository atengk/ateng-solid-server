# 架构决策记录 (Architecture Decision Records - ADR)

本目录记录 `ateng-solid-server` 后端服务工程的关键架构决策（ADR）。

## 决策矩阵总览 (Decision Matrix)

| 编号 | 决策标题 | 状态 | 核心收益与权衡 | 关联模块 | 详细文档 |
| :---: | :--- | :---: | :--- | :--- | :---: |
| **0001** | **5 模块同源双装配架构与 `*-api` 物理契约层设计（`Spec 5` 演进为基础 6 模块 + Cloud 三壳）** | 🟢 Accepted | 增设纯 Java 契约模块 `ateng-solid-system-api`（裸 DTO + `BusinessException`），并在 `Spec 5` 经 `ADR-0008` 平滑增设共享安全薄模块 `ateng-solid-security`（构成 5 模块共享核 + `bootstrap` 单体壳 + Cloud 三壳），支撑双态同源并存 | 全域模块 | [查看](./0001-five-module-cloud-ready-topology.md) |
| **0002** | **6 位分段业务错误码与持久层零外键防冲突基线** | 🟢 Accepted | 确立 `100xxx/101xxx/102xxx` 分段错误码、`BaseLogicEntity`/`BaseFullEntity` 防软删重建冲突与 `tenant_id BIGINT` (`TenantAware<Long>`) 零物理外键建模基线（多数据库方言与小整型开关演进见 [`ADR-0009`](./0009-multi-database-and-flyway-vendor-architecture.md)；`2026-11-30` 增补显式 `tenant_id` 纵深防御契约） | `common`, `system-api`, `system`, `auth`, `bootstrap` | [查看](./0002-error-code-and-persistence-baseline.md) |
| **0003** | **后端单体与 `ateng-cloud` 微服务长期同源共存架构** | 🟢 Accepted | 确立同仓“共享业务与安全核 + `bootstrap` 单体壳 + `ateng-solid-cloud/*` 微服务壳”长期共存布局、极简三件套异步 RPC 桥接与 Flyway 随域参数化方案 | 全域模块、`security`、`bootstrap`、`ateng-solid-cloud` | [查看](./0003-monolith-and-cloud-coexistence-architecture.md) |
| **0004** | **联系字段确定性加密（`@FieldEncrypt`）与精确检索边界** | 🟢 Accepted | 确立 `sys_user`/`sys_dept` 联系字段统一确定性 SIV 加密、`ContactFieldCrypto` 收口封装、列宽放宽（`128`/`255`）及手机号精确检索权衡 | `system`、`bootstrap` | [查看](./0004-deterministic-field-encryption-and-search-boundary.md) |
| **0005** | **多环境配置分层、Redis 双池化装配与虚线程连接池定容基线** | 🟢 Accepted | 确立 `base+dev+test+prod+local` 五档隔离（`local` 仅随 `dev` 导入、`prod` 强凭据零默认值 Fail-Fast）、BOM 引入 `commons-pool2` 激活 Lettuce+Redisson 双池与 HikariCP 三档定容；`preStop` 运维端点安全演进见 [`ADR-0007`](./0007-observability-and-actuator-governance.md)，`SOLID_DB_URL` 净切演进见 [`ADR-0009`](./0009-multi-database-and-flyway-vendor-architecture.md) | `bootstrap`（联动 `admin-web`） | [查看](./0005-multi-env-configuration-and-pool-baseline.md) |
| **0006** | **`ateng-boot-redis` 核心能力收敛、两级缓存分级与可选自适应降级基线** | 🟢 Accepted | 沉淀上层可选 Redis 自适应门面零改底座，全量收口至 `ateng.boot.redis.key-prefix`（`solid:`），启用 `Caffeine` + `TwoLevelCacheManager` 加速权限/字典/参数，`TenantStatusCache` 走纯 L2 `RedisCacheTemplate`，收敛初始化锁/审计幂等/集群导入信号量/批注双键与 `@RateLimiter` 限流基线 | `system`、`auth`、`bootstrap` | [查看](./0006-redis-capability-convergence-and-adaptive-degradation.md) |
| **0007** | **基于 `ateng-boot-observability` 的可观测管理面与双端口 Actuator 治理基线** | 🟢 Accepted | 仅 `bootstrap` 接入 `ateng-boot-observability`，确立 `prod` 物理双端口（`29100` & `127.0.0.1`，原 `8081` 已按根仓 `ADR-0009` 演进）、子上下文 404 隐身安全防线、`preStop` 收口与慢请求排噪、Liveness/Readiness 分级（排除 `storage` & 禁原生 `db` & 15s 缓存）、`build-info`、Prometheus `env` 标签及 `scripts/server.sh` `--mgmt-port` / `readiness` 探活联动 | `bootstrap`、`scripts/server.sh` | [查看](./0007-observability-and-actuator-governance.md) |
| **0008** | **微服务启动壳运行时、共享安全护栏与零信任收敛决策** | 🟢 Accepted | 抽取零持久层 `ateng-solid-security`（含租户可用性守卫跨壳复用）、确立 `system-api` + Dubbo 异步 RPC 零 MQ 审计与 `eventId` 幂等、锁定 `gateway+nacos+dubbo` 极简三件套与全环境 `Same-Token`/`B28`/`C9`/`C10` 零信任收敛、默认同库参数化 Flyway 与 `<= 20s` 停机预算收口；全栈默认端口后由根仓 `ADR-0009` 收口至 `28xxx`/`29xxx`/`30102` | `security`、`ateng-solid-cloud/*`、`system-api`、`system`、`bootstrap`、`scripts/cloud.sh` | [查看](./0008-cloud-shells-runtime-and-security-convergence.md) |
| **0009** | **多数据库架构适配、Flyway `{vendor}` 分层迁移与配置解耦决策** | 🟢 Accepted | 确立 MySQL 8.x + PostgreSQL 双一等公民与开放扩展架构；Flyway 拆分为 `{vendor}` 方言 DDL + `common` 标准种子双目录并默认内置双驱动（关联底座 `B29`）；持久层 6 个布尔开关列统一收敛为 `Integer`（`0`/`1`）、修复驼峰别名与三参 `CONCAT`、净切 `SOLID_DB_URL` 并建立 H2 双模 + 真实 PG 三层验证矩阵 | `system`、`bootstrap`、`cloud-system`、`scripts` | [查看](./0009-multi-database-and-flyway-vendor-architecture.md) |
| **0010** | **文件中心（`ext-file`）不可变附件台账、原始流分片代理与四步 Fail-Closed 安全闸决策** | 🟢 Accepted | 确立 `ext_file` 不可变台账（禁 `sha256` 秒传与在线切 `PRIVATE↔PUBLIC`）、内核头像守卫硬解耦、公开直链降级、`SERVER_PROXY` 有界流分片代理（守住全局 `5MB` Multipart）、`B40` 预签名端点保留、Redis Lua Fail-Closed 会话及 `confirm` `listParts` + `8KB` 魔数安全闸 | `ext-file`、`system`、`bootstrap`、`cloud-system`、`cloud-gateway` | [查看](./0010-ext-file-immutable-ledger-and-upload-guard.md) |
| **0011** | **通知公告中心（`ext-notice`）混合零扇出回执、双视角隔离与 SSE 收口决策** | 🟢 Accepted | 确立正交体裁与不可逆撤回终态、全员零扇出与惰性幂等回执（隐藏不伪造已读）、跨库零方言批写、`AdminProfileDTO.createTime` + `RemoteRecipientService` 权限解耦、及 `B36`/`B41`（`#1202` 闭环）SSE 鉴权拦截与前端单例防断连策略 | `ext-notice`、`system-api`、`system`、`bootstrap`、`cloud-system`、`cloud-gateway` | [查看](./0011-ext-notice-hybrid-receipt-and-sse-isolation.md) |
| **0012** | **开发期接口文档开关（`ext-openapi`）同源内嵌方案 B1、零网关聚合与生产三重熔断决策** | 🟢 Accepted | 确立三壳共享装配、前置 `ExtOpenApiEnvironmentPostProcessor` 单开关联动与 `prod` Fail-Fast 阻断、零网关聚合 + `dev` 静态白名单、Nginx 零代理 + Vite 代理围栏、非空分组及 `contentWindow.fetch` 动态跟态退让 | `ext-openapi`、`bootstrap`、`cloud-auth`、`cloud-system`、`cloud-gateway` | [查看](./0012-ext-openapi-b1-embed-and-prod-circuit-breaker.md) |
| **0013** | **认证共享内核深接缝下沉与验证码登录扩展 (`ext-auth-otp`) 自建存储决策** | 🟢 Accepted | 将 `AuthKernelSupport`/`AuthPostAuthenticateHook`/`ResolvedAuthTenant`/`LoginLockedException` 下沉至 `common` 并物理隔离 `tenantIdHeader`；`ext-auth-otp` 自建三维隔离 `OtpCodeStore` 仅弱注入底座纯发信能力，配合通道隔离锁键、静默防枚举写冷却、非侵入式 SMS 开关与 `prod` 启动期 Fail-Fast | `common`、`auth`、`system-api`、`ext-auth-otp`、`bootstrap`、`cloud-auth`、`cloud-gateway` | [查看](./0013-auth-kernel-seam-and-ext-auth-otp-store.md) |

---

## 维护准则

1. 仅在新增独立业务域模块、引入新中间件基础设施或变更核心架构契约时新建 ADR。
2. 局部优化优先修订既有 ADR，并同步维护本索引表与 [`CONTEXT-MAP.md`](../../CONTEXT-MAP.md)。
