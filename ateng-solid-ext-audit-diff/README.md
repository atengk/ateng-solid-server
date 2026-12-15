# ateng-solid-ext-audit-diff (字段级数据变更 Diff 审计模块)

> 可插拔字段级前后数据变更 Diff 审计扩展：基于 `ateng-boot-audit-diff` 底座与 `ateng-solid-common` 轻量 SPI，在主业务事务提交后异步捕获管理台核心治理域与个人中心的字段级精确变动并只读持久化至独立 `ext_audit_diff` 表，兼顾三道永久不可逆安全防线、同 `traceId` 操作日志双向联动与双端双态热插拔。

---

## 0. 模块总览与定位

`ateng-solid-ext-audit-diff` 是面向管理台操作可观测性与合规回溯场景的可选扩展模块。模块默认处于**关闭且静默退让**状态；开启后通过独立只读控制器 `/admin/ext/audit-diff/**` 对外提供列表分页、单条详情、`traceId` 聚合与业务类型目录 4 个只读查询端点，并以独立 Flyway namespace `ext_audit_diff`（顺位 `200`）管理自有表与 `60000~60001` 确定性菜单权限种子。

| 核心导航 | 文档 / 配置路径 | 职责边界 |
| :--- | :--- | :--- |
| 模块术语表 | [`CONTEXT.md`](./CONTEXT.md) | 领域术语表、三道安全防线口径与编码禁忌（*Avoid*） |
| 服务端上下文拓扑 | [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) | 后端多模块依赖拓扑、Cloud 三壳分工与架构铁律 |
| 架构决策记录 | [`ADR-0021`](../docs/adr/0021-ext-audit-diff-architecture.md) | 单表只读落盘、SPI 退避与双前端第 6 壳位关键决策依据 |
| 模块构建清单 | [`pom.xml`](./pom.xml) | 本模块 Maven 坐标与底座依赖真源（仅依赖 `common` 与 `system-api`） |

---

## 1. 核心能力矩阵

| 能力域 | 核心实现 | 关键保障与约束 |
| :--- | :--- | :--- |
| **SPI 解耦与默认退让** | `common/spi/audit`（`AuditDiffService` / `NoopAuditDiffService`） | 扩展裁剪或未启用时核心 `system` 零条件注入编译通过，主业务写链路零侵入 |
| **单开关自动装配联动** | `ExtAuditDiffEnvironmentPostProcessor` + `ExtAuditDiffAutoConfiguration` | 仅需配置单一开关 `ateng.solid.ext.audit-diff.enabled=true`，自动激活 `ateng.boot.audit-diff.enabled` 及事务后异步派发默认参数 |
| **双态同源装配** | 单体 `bootstrap` / 微服务 `cloud-system` + 网关 `solid-ext-audit-diff` | 全量复用同一套控制器、存储桥接与清理调度；Cloud 网关统一拦截匿名流量并透传 `SA-SAME-TOKEN` |
| **三道永久不可逆防线** | `AuditDiffServiceImpl` + `SysConfigDiffFieldRedactor` + `AuditDiffItemAssembler` | **防线 1（PII 脱敏）**：手机号/邮箱等内存判等后直接按 `SensitiveType` 掩码（`protectionMode=MASKED`）；**防线 2（密文字段）**：用户密码等不落原始密文，仅记 `***[ENCRYPTED_CHANGED]`（`ENCRYPTED`）；**防线 3（敏感配置）**：匹配内置正则及 `redacted-config-keys` 的系统参数自动遮蔽为 `***[PROTECTED]`（`PROTECTED`） |
| **事务零幻影与异常旁路** | `dispatch.after-commit=true` + `dispatch.async=true` + 旁路捕获 | 主事务回滚不产生幻影 Diff；审计计算/反序列化或异步落盘异常仅告警旁路，绝不阻塞主业务 |
| **语义化译文与集合归并** | `SystemAuditDiffLabelResolver` + `AuditDiffItemAssembler` | 菜单重名消歧输出 `上级名 / 菜单名`、`bizLabel` 快照记录可读名称快照；详情与 `by-trace` 出参将集合元素 `ADDED`/`REMOVED` 明细归并压缩并保留 `truncated` 标记 |
| **个人中心与套餐正交** | `tenantIdOverride` 归属隔离 + `60000~60001`（`isTenantPackageGated=true`） | 个人资料修改固定归属操作人 `ownerTenantId`（平台超管为 `0`），防止观察态串联跨租户泄露；**套餐未授仅拦截只读查询页面与 API，不影响底层核心业务留痕写入** |
| **低峰自动清理与生产守卫** | `AuditDiffCleanupScheduler` + `ExtAuditDiffProdFailFastGuard` | 每日 `03:50` 基于 Redis 分布式锁（`BATCH_SIZE=1000`、`MAX_BATCHES=500`）跨租户分批硬删过期记录；`prod` 且 `enabled=true` 时校验 Redis 与锁能力就绪 |

---

## 2. 工程目录结构与核心组件

```text
ateng-solid-ext-audit-diff/
├── CONTEXT.md                                                       # 模块域上下文词汇表与编码防线
├── README.md                                                        # 本文档：模块门面手册
├── pom.xml                                                          # Maven 构建清单
└── src/
    ├── main/
    │   ├── java/io/github/atengk/solid/ext/auditdiff/
    │   │   ├── autoconfigure/ExtAuditDiffAutoConfiguration.java     # 单开关条件装配、异步清理调度与生产守卫 Bean 注册
    │   │   ├── controller/AuditDiffQueryController.java             # /admin/ext/audit-diff 只读 4 端点控制器
    │   │   ├── engine/
    │   │   │   ├── AuditDiffInternalKeys.java                       # 内部扩展上下文传输键常量（bizLabel / configKey / tenantIdOverride）
    │   │   │   ├── AuditDiffItemAssembler.java                      # diff_items_json 反序列化、集合多值芯片归并（ADDED/REMOVED）与截断状态组装
    │   │   │   ├── AuditDiffRedactorContext.java                    # ThreadLocal 绑定 sys.config configKey，驱动防线 3 动态遮蔽
    │   │   │   ├── AuditDiffServiceImpl.java                        # AuditDiffService SPI 真实实现，承载防线 1/2 判等掩码与集合多集差集计算
    │   │   │   ├── ExtAuditDiffStorageProvider.java                 # 底座 AuditDiffStorageProvider SPI 实现，切换 TenantContext 异步落盘 ext_audit_diff
    │   │   │   ├── SolidAuditDiffOperatorProvider.java              # 底座 AuditDiffOperatorProvider SPI 实现，解析账号/RunAs/原始操作人
    │   │   │   └── SysConfigDiffFieldRedactor.java                  # 防线 3 实现（AuditDiffFieldRedactor）：匹配 8 类敏感键模式及自定义 key
    │   │   ├── entity/ExtAuditDiff.java                             # ext_audit_diff 持久层实体（实现 TenantAware<Long>，无逻辑删除）
    │   │   ├── enums/ExtAuditDiffResultCode.java                    # 121001~121006 业务错误码枚举
    │   │   ├── env/ExtAuditDiffEnvironmentPostProcessor.java        # atengSolidExtAuditDiffDefaults 环境后置处理器（单开关联动底座参数）
    │   │   ├── guard/ExtAuditDiffProdFailFastGuard.java             # 仅非默认关闭态且处于 prod Profile 时校检 Redis 与清理锁可用性
    │   │   ├── mapper/ExtAuditDiffMapper.java                       # MyBatis-Plus Mapper（含跨租户过期分批硬删 SQL 方法）
    │   │   ├── properties/SolidExtAuditDiffProperties.java          # ateng.solid.ext.audit-diff.* 配置属性及边界校验
    │   │   ├── request/AuditDiffPageQuery.java                      # 分页查询参数模型（含时间范围、traceId、bizType、operateType 等）
    │   │   ├── scheduler/
    │   │   │   ├── AuditDiffCleanupLock.java                        # 清理任务分布式互斥锁抽象接口
    │   │   │   ├── AuditDiffCleanupScheduler.java                   # 每日定时分批清理调度器
    │   │   │   └── RedisAuditDiffCleanupLock.java                   # 基于 StringRedisTemplate SET NX PX + Lua 安全释放的互斥锁实现
    │   │   ├── service/AuditDiffQueryService.java                   # 多租户严格隔离查询服务（分页摘要、详情、同 trace 聚合、bizType 目录）
    │   │   └── vo/                                                  # AuditDiffSummaryVO / DetailVO / ItemVO / TraceListVO / BizTypeVO
    │   └── resources/
    │       ├── META-INF/
    │       │   ├── spring.factories                                 # 注册 ExtAuditDiffEnvironmentPostProcessor
    │       │   └── spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
    │       └── db/migration/ext_audit_diff/
    │           ├── mysql/V1.0.0__ext_audit_diff_init.sql            # ext_audit_diff MySQL 建表与 60000~60001 种子
    │           └── postgresql/V1.0.0__ext_audit_diff_init.sql       # ext_audit_diff PostgreSQL 建表与 60000~60001 种子
    └── test/java/io/github/atengk/solid/ext/auditdiff/              # 6 组离线单测（H2/Mockito）
```

---

## 3. 核心架构、接口契约与配置清单

### 3.1 系统协同架构图

```mermaid
flowchart LR
    ENV["ExtAuditDiffEnvironmentPostProcessor<br/>单开关联动 ateng.boot.audit-diff.*"] --> AUTO["ExtAuditDiffAutoConfiguration"]
    SYS["ateng-solid-system<br/>SystemAuditDiffRecorder<br/>(@Transactional 业务域)"] -->|调用 Common SPI| SPI["AuditDiffService /<br/>NoopAuditDiffService"]
    SPI -->|ext=on| IMPL["AuditDiffServiceImpl<br/>防线 1/2 判等掩码 & 集合差集"]
    IMPL --> TPL["ateng-boot-audit-diff<br/>AuditDiffTemplate<br/>(afterCommit + Async)"]
    TPL -->|SysConfigDiffFieldRedactor 防线 3| STORE["ExtAuditDiffStorageProvider<br/>TenantContextHolder 切换租户直落"]
    STORE --> DB[("ext_audit_diff<br/>只读单表")]
    CTRL["AuditDiffQueryController<br/>/admin/ext/audit-diff/**"] -->|@SaCheckLogin +<br/>ext:audit-diff:list| QS["AuditDiffQueryService<br/>行级租户隔离"]
    QS --> DB
    QS --> ASM["AuditDiffItemAssembler<br/>集合芯片归并出参"]
```

### 3.2 只读 REST 接口契约 (`/admin/ext/audit-diff`)

控制器类级别声明 `@SaCheckLogin` 与 `@SaCheckPermission("ext:audit-diff:list")`，全端点仅开放 HTTP `GET` 只读检索（非 `GET` 写请求由框架返回 `405 Method Not Allowed`），严格遵循 `ext` 扩展套餐门控，并在跨租户越权或记录缺失时统一抛出 `121001` 防枚举：

| 方法与路径 | 入参模型 | 返回载荷 | 关键语义与边界校验 |
| :--- | :--- | :--- | :--- |
| `GET /admin/ext/audit-diff/page` | `AuditDiffPageQuery` | `PageResult<AuditDiffSummaryVO>` | 支持时间区间（禁超窗/倒挂，触发 `121002`）、`traceId`、`bizType`、`bizId`、`operateType`、`operatorUserName` 分页筛选 |
| `GET /admin/ext/audit-diff/{id:\d+}` | 路径参数 `id` | `AuditDiffDetailVO` | 附带经 `AuditDiffItemAssembler` 归并后的结构化 `items`（标量前后值、保护模式与集合芯片增减明细） |
| `GET /admin/ext/audit-diff/by-trace` | `traceId`、`limit` | `AuditDiffTraceListVO` | 供核心 `OperLogDetailDrawer` `'oper-log-detail'` 插槽与追溯面板联动调用；`traceId` 为空触发 `121004`；`limit` 默认 `20`，受 `max-trace-query-limit` 上限裁剪并反馈 `truncated` |
| `GET /admin/ext/audit-diff/biz-types` | 无 | `List<AuditDiffBizTypeVO>` | 返回已注册内置业务对象类型编码及中文展示名称列表，供前端筛选下拉使用 |

### 3.3 配置属性清单 (`ateng.solid.ext.audit-diff.*` 与单开关联动)

1. **模块自有配置（`SolidExtAuditDiffProperties`）**：

| 配置键 | 默认值 | 环境变量映射 | 约束与行为说明 |
| :--- | :--- | :--- | :--- |
| `ateng.solid.ext.audit-diff.enabled` | `false` | `SOLID_EXT_AUDIT_DIFF_ENABLED` | 全局单开关；`false` 时装配全量退让，`NoopAuditDiffService` 兜底 |
| `ateng.solid.ext.audit-diff.retention-days` | `180` | `SOLID_EXT_AUDIT_DIFF_RETENTION_DAYS` | 历史审计数据保留天数；非正数或非法值触发启动/校验错误 `121005` |
| `ateng.solid.ext.audit-diff.cleanup-cron` | `0 50 3 * * ?` | `SOLID_EXT_AUDIT_DIFF_CLEANUP_CRON` | 历史过期清理定时表达式；每日低峰执行，错峰于异步任务中心清理（`03:45`）之后 |
| `ateng.solid.ext.audit-diff.max-trace-query-limit` | `50` | — | `/by-trace` 单次允许返回条数上限，强制约束区间 `[1, 100]` |
| `ateng.solid.ext.audit-diff.redacted-config-keys` | `[]` | — | 扩展追加敏感系统参数精确 key 或前缀匹配规则（在默认 8 类敏感键模式之上叠加防线 3 遮蔽） |

2. **单开关联动规则（`ExtAuditDiffEnvironmentPostProcessor` · PropertySource 名称 `atengSolidExtAuditDiffDefaults`）**：
   - 当 `ateng.solid.ext.audit-diff.enabled=false`（默认）：显式压低底座 `ateng.boot.audit-diff.enabled=false`（未显式覆写前提下）。
   - 当 `ateng.solid.ext.audit-diff.enabled=true`：自动打开 `ateng.boot.audit-diff.enabled=true`，并绑定默认 `dispatch.after-commit=true`、`dispatch.async=true`、`record-when-unchanged=false`、`max-value-length=2048`、`max-diff-items=200`。

### 3.4 专属业务错误码 (`ExtAuditDiffResultCode`, 121xxx)

| 枚举常量 | 错误码 | 触发场景说明 |
| :--- | :--- | :--- |
| `AUDIT_DIFF_NOT_FOUND` | `121001` | 指定审计记录不存在或属于其他租户（防跨租户存在性枚举） |
| `AUDIT_DIFF_TIME_RANGE_INVALID` | `121002` | 分页检索起止时间参数倒挂或查询范围不合法 |
| `AUDIT_DIFF_QUERY_INVALID` | `121003` | 分页查询参数或游标参数非法 |
| `AUDIT_DIFF_TRACE_ID_INVALID` | `121004` | `/by-trace` 请求缺失有效 `traceId` 或格式合法性校验失败 |
| `AUDIT_DIFF_CONFIG_INVALID` | `121005` | `SolidExtAuditDiffProperties` 边界参数校验失败（如保留天数或 `max-trace-query-limit` 越界） |
| `AUDIT_DIFF_DESERIALIZE_FAILED` | `121006` | `diff_items_json` 结构解析异常降级标识 |

### 3.5 核心治理覆盖域与数据库/菜单种子

- **10 项内置 `bizType`（覆盖 8 大核心管理域及多租户平台域）**：`sys_user`（含个人中心修改）、`sys_role`、`sys_menu`、`sys_dept`、`sys_post`、`sys_tenant`、`sys_tenant_package`、`sys_config`、`sys_dict_type`、`sys_dict_data`。
- **独立表与索引（Flyway 模块 `ext_audit_diff` · 顺位 `200`）**：
  - `ext_audit_diff`（无逻辑删除字段与乐观锁）：主键 `id`、多租户 `tenant_id`、非唯一 `trace_id`、`biz_type` / `biz_name` / `biz_id` / `biz_label`、`SMALLINT operate_type`（对齐 `OperateTypeEnum.code`）、操作人与 `run_as` 快照、计数与截断标记、`change_summary`、`diff_items_json`、`extra_json` 与 `occurred_at`。
  - 5 个复合/检索索引：`idx_ext_diff_tenant_time`、非唯一 `idx_ext_diff_tenant_trace`（支持同 `traceId` 1:N 聚合）、`idx_ext_diff_tenant_biz`、`idx_ext_diff_tenant_operator`、`idx_ext_diff_occurred_at`。
- **确定性菜单与权限种子（`platform_only=0`）**：
  - `60000`：`数据变更审计`（父级 `4000` 审计安全目录，路由 `/ext/audit-diff`，组件 `ext/audit-diff/index`）。
  - `60001`：`变更审计查询`（权限标识 `ext:audit-diff:list`）。

---

## 4. 多租户隔离、双态装配与安全防御边界

1. **行级多租户与跨壳观察隔离**：
   - 管理后台增删改落盘使用当前操作工作租户；平台共享表（租户管理、租户套餐等）固定落盘为 `tenant_id = 0`；
   - **个人中心（`SystemAuditDiffRecorder`）**：用户修改个人资料与密码时，通过 `tenantIdOverride` 显式绑定操作人所属 `ownerTenantId`（平台超管固定为 `0`），确保超管在观察态切换至租户 B 修改自己个人资料时，审计 Diff 不会意外落入租户 B 引发隐私越权。
2. **双态装配与零信任网关路由**：
   - 单体模式挂载至 `ateng-solid-bootstrap`；Cloud 微服务模式挂载至 `ateng-solid-cloud-system`，并由 `ateng-solid-cloud-gateway` 配置路由 `solid-ext-audit-diff` 转发 `/admin/ext/audit-diff/**` 且注入 `SA-SAME-TOKEN`。内部系统壳无合法 `SA-SAME-TOKEN` 直击返回 `403`。
3. **清理并发互斥与生产 Fail-Fast**：
   - `AuditDiffCleanupScheduler` 使用 Redis `SET NX PX`（锁键 `solid:ext:audit-diff:cleanup-lock`，TTL `30m`，Lua Compare-And-Delete 解锁），每轮按 `BATCH_SIZE = 1000` 最多循环 `MAX_BATCHES = 500` 批跨租户分批清除超期记录。
   - `ExtAuditDiffProdFailFastGuard` 严格门控：仅当 `enabled=true` 且处于 `prod` Profile 时校验 Redis 连接及清理锁就绪，开发测试态与 `ext=off` 均不阻碍启动。

---

## 5. 验证锚点与常用开发命令

### 5.1 自动化测试锚点索引

- **公共内核 SPI 测试（`ateng-solid-common`）**：`AuditDiffCommonSpiTest`
- **模块离线单测（`ateng-solid-ext-audit-diff`）**：
  - `AuditDiffItemAssemblerTest`（标量 + 集合芯片归并、截断标记与异常容错）
  - `SysConfigDiffFieldRedactorTest`（内置 8 类模式与自定义敏感键防线 3 测试）
  - `ExtAuditDiffEnvironmentPostProcessorTest`（单开关联动与显式覆写优先级）
  - `ExtAuditDiffProdFailFastGuardTest`（非生产放行、关闭态放行与生产 Fail-Fast）
  - `SolidExtAuditDiffPropertiesTest`（配置属性默认值与合法性边界）
  - `AuditDiffCleanupSchedulerTest`（分布式锁获取/释放、`BATCH_SIZE=1000`、`MAX_BATCHES=500` 分批与异常隔离）
- **集成与 Cloud 契约测试**：
  - 单体：`ExtAuditDiffLifecycleAndApiIntegrationTest`、`SystemGovernanceAuditDiffIntegrationTest`
  - Cloud 系统壳：`CloudSystemExtAuditDiffAssemblyIntegrationTest`、`CloudSystemExtAuditDiffEnabledIntegrationTest`
  - Cloud 网关：`CloudGatewayExtAuditDiffContractTest`、`CloudGatewayExtAuditDiffRouteIntegrationTest`

### 5.2 常用开发与全栈命令

```bash
# 1. 仅编译与运行模块离线单测（在 ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-audit-diff test -B

# 2. 执行聚合工作区级全栈双端双态 @ext-audit-diff 黑盒验收（在根工作区执行）
bash scripts/solid.sh test all --suite ext-audit-diff
bash scripts/solid.sh test all --mode cloud --suite ext-audit-diff
```
