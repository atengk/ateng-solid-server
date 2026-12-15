# ateng-solid-ext-notice 通知公告与站内信扩展模块

> 一句话定位：Wave 1 可插拔消息域扩展（路由前缀 `/admin/ext/notice/**`，业务错误码段 `111000~111999`，独立 Flyway 模块 `ext_notice`），提供正交的公告与站内信体裁、全员零扇出广播与惰性幂等回执、个人侧与管理侧双视角隔离、`NoticeSendService` 内部发信契约及可控 SSE 实时推流通道；严格受 `ateng.solid.ext.notice.enabled=true`（默认 `false`）条件守卫，零耦合系统核心实现。

---

## 0. 对外契约、安全引擎与端点全景速查

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 管理端生命周期与回执查询 | [`ExtNoticeController`](./src/main/java/io/github/atengk/solid/ext/notice/controller/ExtNoticeController.java)<br/>[`ExtNoticeManageService`](./src/main/java/io/github/atengk/solid/ext/notice/service/ExtNoticeManageService.java) | `GET /admin/ext/notice/page` (`ext:notice:list`)<br/>`GET /admin/ext/notice/{id}` (`ext:notice:list`)<br/>`POST /admin/ext/notice` (`ext:notice:create`, `@OperateLog`)<br/>`PUT /admin/ext/notice/{id}` (`ext:notice:update`, `@OperateLog`)<br/>`PUT /admin/ext/notice/{id}/publish` (`ext:notice:publish`, `@OperateLog`)<br/>`PUT /admin/ext/notice/{id}/cancel-schedule` (`ext:notice:publish`, `@OperateLog`)<br/>`PUT /admin/ext/notice/{id}/revoke` (`ext:notice:revoke`, `@OperateLog`)<br/>`DELETE /admin/ext/notice/{ids}` (`ext:notice:delete`, `@OperateLog`)<br/>`GET /admin/ext/notice/{id}/receipts/page` (`ext:notice:list`) | 支持 `DRAFT`/`SCHEDULED`/`PUBLISHED`/`REVOKED` 四态严格 CAS 流转；仅 `DRAFT`/`SCHEDULED` 允许编辑，仅 `DRAFT`/`REVOKED` 允许批量删（默认上限 `50`）；`bizUrl` 仅放行单斜杠站内相对路由；定时发布由 [`ExtNoticeScheduleJob`](./src/main/java/io/github/atengk/solid/ext/notice/job/ExtNoticeScheduleJob.java) 跨租户扫描触发，超限退回 `DRAFT` 并记录 `fail_reason` | [`ExtNoticeLifecycleAndFlywayIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtNoticeLifecycleAndFlywayIntegrationTest.java)<br/>[`CloudSystemExtNoticeEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtNoticeEnabledIntegrationTest.java) |
| 只读目标选择器 | [`ExtNoticeController`](./src/main/java/io/github/atengk/solid/ext/notice/controller/ExtNoticeController.java)<br/>`RemoteRecipientService` | `GET /admin/ext/notice/targets/depts` (`ext:notice:create` OR `update`)<br/>`GET /admin/ext/notice/targets/roles` (`ext:notice:create` OR `update`)<br/>`GET /admin/ext/notice/targets/users` (`ext:notice:create` OR `update`, `limit <= 100`) | 仅查询当前工作租户在用部门树、在用角色与正常在职用户非敏感摘要；定向人群超过 `max-target-users`（默认 `5000`）时立即阻断并抛 `111007` | [`ExtNoticeLifecycleAndFlywayIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtNoticeLifecycleAndFlywayIntegrationTest.java)<br/>[`CloudSystemExtNoticeAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtNoticeAssemblyIntegrationTest.java) |
| 个人收件箱、未读聚合与已读/隐藏 | [`ExtNoticeInboxController`](./src/main/java/io/github/atengk/solid/ext/notice/controller/ExtNoticeInboxController.java)<br/>[`ExtNoticeInboxService`](./src/main/java/io/github/atengk/solid/ext/notice/service/ExtNoticeInboxService.java)<br/>[`ExtNoticeReceiptBatchWriter`](./src/main/java/io/github/atengk/solid/ext/notice/support/ExtNoticeReceiptBatchWriter.java) | `GET /admin/ext/notice/inbox/page` (`@SaCheckLogin`)<br/>`GET /admin/ext/notice/inbox/recent` (`@SaCheckLogin`)<br/>`GET /admin/ext/notice/inbox/{id}` (`@SaCheckLogin`)<br/>`GET /admin/ext/notice/unread-count` (`@SaCheckLogin`)<br/>`PUT /admin/ext/notice/inbox/{id}/read` (`@SaCheckLogin`)<br/>`PUT /admin/ext/notice/inbox/read-all` (`@SaCheckLogin`)<br/>`PUT /admin/ext/notice/inbox/{id}/hide` (`@SaCheckLogin`) | 个人视角严格锁定登录人归属租户 `ownerTenantId`（超管观察态锁定 `0L`）且校验归属租户套餐权限；`ALL` 公告仅展示 `publish_time >= user.createTime` 记录；列表/抽屉不返回大正文，单条详情自动幂等标为已读；`hide` 绝不篡改 `is_read` | [`ExtNoticeInboxAndSseIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtNoticeInboxAndSseIntegrationTest.java)<br/>[`ExtNoticeContextSupportTest`](./src/test/java/io/github/atengk/solid/ext/notice/support/ExtNoticeContextSupportTest.java) |
| 可控 SSE 实时通道与前置安全守卫 | [`ExtNoticeSseGuardInterceptor`](./src/main/java/io/github/atengk/solid/ext/notice/interceptor/ExtNoticeSseGuardInterceptor.java)<br/>[`SseNoticeChannelSender`](./src/main/java/io/github/atengk/solid/ext/notice/spi/SseNoticeChannelSender.java) | `GET /admin/ext/notice/stream`（底座 `AtengSseController` 托管）<br/>`ateng.solid.ext.notice.realtime-enabled`<br/>`ateng.boot.realtime.*` | `SseGuardWebMvcConfiguration` 在 `AtengSseController` 存在时恒挂拦截器（order `15`），拒绝 `?userId`/`?tenantId` 伪造参数，校验 `enabled && realtime-enabled` 双开与 `ownerTenantId` 套餐权限；事务提交后仅推轻量 [`NoticeSseEnvelopeVO`](./src/main/java/io/github/atengk/solid/ext/notice/vo/NoticeSseEnvelopeVO.java)（不含正文） | [`ExtNoticeSseGuardAndSenderUnitTest`](./src/test/java/io/github/atengk/solid/ext/notice/interceptor/ExtNoticeSseGuardAndSenderUnitTest.java)<br/>[`ExtNoticeInboxAndSseIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtNoticeInboxAndSseIntegrationTest.java)<br/>[`CloudGatewayExtNoticeRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtNoticeRouteIntegrationTest.java) |
| 内部发信契约、通道 SPI 与自动装配 | [`NoticeSendService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/notice/NoticeSendService.java)<br/>[`NoticeChannelSender`](./src/main/java/io/github/atengk/solid/ext/notice/spi/NoticeChannelSender.java)<br/>[`ExtNoticeAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/notice/autoconfigure/ExtNoticeAutoConfiguration.java)<br/>[`SolidExtNoticeProperties`](./src/main/java/io/github/atengk/solid/ext/notice/properties/SolidExtNoticeProperties.java) | `ateng.solid.ext.notice.enabled`<br/>`FlywayModuleRegistration` (`ext_notice`)<br/>`SolidExtensionDescriptor` (`notice`) | `NoticeSendService` 默认生成 `MESSAGE` 体裁支持业务域直发/定时；`NoticeChannelSender` 支持多实现扩展且失败仅记日志不回滚主库；注册独立迁移表 `flyway_schema_history_ext_notice` 与菜单种子 `52000~52006` | [`SolidExtNoticePropertiesTest`](./src/test/java/io/github/atengk/solid/ext/notice/properties/SolidExtNoticePropertiesTest.java)<br/>[`CloudGatewayExtNoticeContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtNoticeContractTest.java)<br/>[`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离**：本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api` 及必需的 `ateng-boot-{web,mybatis-plus,satoken,flyway,realtime}`，**严禁反向依赖** `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security` 或任何启动壳与 Cloud/Dubbo 依赖（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 18 硬守卫）。
- **双层可选（编译期裁剪 + 运行期双开关）**：
  - **运行期开关**：`ateng.solid.ext.notice.enabled` 默认 `false`（对应环境变量 `SOLID_EXT_NOTICE_ENABLED`）；`realtime-enabled` 与 `ateng.boot.realtime.enabled` 均默认 `false`（对应 `SOLID_EXT_NOTICE_REALTIME_ENABLED`）。主开关关闭时不装配业务控制器、服务、定时调度、独立 Flyway 迁移与扩展描述符，接口返回 `404`；即便误开子开关，`ExtNoticeSseGuardInterceptor` 也会前置拦截 `111009`。
  - **编译期裁剪**：支持通过工作区 `customize.sh --extensions none` 按 `# === EXT:NOTICE_DEP/CFG/COMPOSE ===` 围栏与扩展清单整体剥离。
- **双态同源共享**：单体宿主 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system` 均复用同一份扩展模块；Cloud 网关壳 `ateng-solid-cloud-gateway` 在默认路由与 Nacos `gateway-routes.json` 中为 `/admin/ext/notice/stream` 预置优先路由 `solid-ext-notice-stream`（`order: -10`，`response-timeout: 1800000`），并为 `/admin/ext/notice/**` 预置路由 `solid-ext-notice`（`order: 0`）。

---

## 2. 核心架构与流转状态机

```mermaid
flowchart LR
    DRAFT["DRAFT 草稿<br/>(可编辑 / 可批量删)"] -->|"create(PUBLISH) / update / publish()"| PUB["PUBLISHED 已发布<br/>(只读 / 不可删除)"]
    DRAFT -->|"create(SCHEDULE) / publish(futureTime)"| SCH["SCHEDULED 待发布<br/>(可编辑 / 可退回草稿)"]
    SCH -->|"cancel-schedule"| DRAFT
    SCH -->|"ExtNoticeScheduleJob CAS 扫描到期"| PUB
    SCH -->|"定时触发人数超 max-target-users"| DRAFT
    PUB -->|"revoke() 不可逆撤回"| REV["REVOKED 已撤回<br/>(终态对全员隐身 / 可批量删)"]
```

```mermaid
sequenceDiagram
    participant Admin as 发布端 / NoticeSendService
    participant Svc as ExtNoticeManageService
    participant DB as ext_notice & ext_notice_receipt
    participant Async as extNoticeAsyncExecutor
    participant SSE as SseNoticeChannelSender (可选)
    participant Inbox as 个人收件箱 / 铃铛

    Admin->>Svc: 发布通知 (ALL 或 DEPT/ROLE/USER)
    Svc->>DB: 写入或 CAS 更新 PUBLISHED + snapshot_recipient_count
    Note over Svc,DB: 事务提交 (afterCommit)
    alt 定向投递 (DEPT / ROLE / USER)
        Svc->>Async: 异步分批预写回执 (receipt-batch-size)
        Async->>DB: 查存量并补插未读回执 (唯一键兜底)
    else 全员零扇出 (ALL)
        Note over DB: 零预插回执；Inbox 查询按 publish_time >= user.createTime 动态聚合
    end
    opt enabled=true 且 realtime-enabled=true
        Svc->>SSE: 派发轻量 NoticeSseEnvelopeVO (不含正文)
        SSE-->>Inbox: event="notice" 推送至归属租户 SSE 会话
    end
    Inbox->>DB: read / hide 惰性幂等更新或补插回执 (hide 绝不改写 is_read)
```

---

## 3. 核心能力实现（配置 · 调用 · 边界闭环）

### 3.1 独立 Flyway 迁移、正交模型与全员零扇出边界

1. **数据库表与独立迁移脚本**：
   - MySQL 8.x & H2 MySQL 脚本：[`mysql/V1.0.0__ext_notice_init.sql`](./src/main/resources/db/migration/ext_notice/mysql/V1.0.0__ext_notice_init.sql)
   - PostgreSQL 15+ 脚本：[`postgresql/V1.0.0__ext_notice_init.sql`](./src/main/resources/db/migration/ext_notice/postgresql/V1.0.0__ext_notice_init.sql)
   - 核心表为 `ext_notice`（含 `tenant_id`、`notice_type`、`level`、`status`、`target_type`、`target_ids`、`snapshot_recipient_count`、`fail_reason`、`deleted`）与 `ext_notice_receipt`（唯一键 `uk_ext_notice_receipt_pair(tenant_id, notice_id, user_id)` 承载 `is_read` 与 `is_hidden` 双独立标志），同时幂等写入 7 条确定性菜单与按钮权限种子（主键 `52000~52006`，挂载于 `parent_id = 2000` 基础配置目录，`platform_only = 0` 支持租户套餐分配）：
     - `52000`：通知公告（`/ext/notice`，视图 `ext/notice/index`）
     - `52001`：`ext:notice:list` · `52002`：`ext:notice:create` · `52003`：`ext:notice:update` · `52004`：`ext:notice:publish` · `52005`：`ext:notice:revoke` · `52006`：`ext:notice:delete`
2. **核心业务边界**：
   - **体裁与范围正交**：[`NoticeTypeEnum`](./src/main/java/io/github/atengk/solid/ext/notice/enums/NoticeTypeEnum.java)（`ANNOUNCEMENT`/`MESSAGE`）与 [`NoticeTargetTypeEnum`](./src/main/java/io/github/atengk/solid/ext/notice/enums/NoticeTargetTypeEnum.java)（`ALL`/`DEPT`/`ROLE`/`USER`）完全正交组合；4 个业务枚举均通过 `@EnumAlias` 接入统一 `/admin/system/enums` 字典体系。
   - **全员零扇出与新员工过滤**：`ALL` 投递在发布时不预写入回执行，仅在个人收件箱与未读数查询时过滤 `publish_time >= user.createTime`，避免历史全员公告污染新入职用户未读数。
   - **安全 `bizUrl` 校验**：[`ExtNoticeContextSupport.validateAndNormalizeBizUrl`](./src/main/java/io/github/atengk/solid/ext/notice/support/ExtNoticeContextSupport.java) 仅放行单斜杠开头的纯站内相对路径，拦截 `http://`、`//`、`..`、`\`、`?`、`#`、`:` 及控制字符（违规抛 `111005`）。

### 3.2 生命周期流转、定时触发与内部发信契约

1. **专属配置片段（`application-local.example.yml` / `application.yml`）**：

```yaml
ateng:
  solid:
    ext:
      notice:
        enabled: ${SOLID_EXT_NOTICE_ENABLED:false}
        realtime-enabled: ${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}
        max-target-users: 5000                         # 单次定向展开上限 [1, 50000]
        schedule-poll-interval: 30s                    # 定时发布扫描间隔 (> 0)
        receipt-batch-size: 500                        # 定向回执异步批写大小 [1, 1000]
        inbox-recent-limit: 8                          # 顶栏抽屉默认最大返回条数 [1, 50]
        batch-delete-max-size: 50                      # 单次批量删除上限 [1, 100]
```

2. **管理端与内部业务域调用示例**：

```java
// 业务域通过注入 NoticeSendService 发送站内信（支持立即发布或定时发送）
Long noticeId = noticeSendService.sendNotice(
        NoticeSendCommand.builder()
                .tenantId(tenantId)
                .title("组织权限变更提醒")
                .content("您的部门归属已由管理员调整，请刷新工作台确认菜单权限。")
                .level(NoticeLevelEnum.IMPORTANT.getCode())
                .targetType(NoticeTargetTypeEnum.USER.getCode())
                .targetIds(List.of(targetUserId))
                .bizUrl("/system/user")
                .build()
);
```

3. **边界与防御**：
   - `ExtNoticeManageService` 全部写状态流转均采用数据库级 `WHERE status = ...` 条件 CAS 更新，防止管理操作与定时扫描并发竞争重复发布；
   - `ExtNoticeScheduleJob` 每次跨租户扫描最多拉取 `100` 条到期 `SCHEDULED` 记录，逐条切入记录所属 `tenantId` 实时重算部门/角色在职人数；若人数已超过 `max-target-users`，自动退回 `DRAFT` 并写入 `fail_reason`，单条异常隔离不阻塞同批次其他租户；
   - 已发布通知仅支持 `revoke` 不可逆撤回（立即从全员收件箱与未读数隐身，并保留既有回执事实供审计）；仅 `DRAFT` 与 `REVOKED` 状态允许批量删除。

### 3.3 个人双视角隔离、惰性回执与受控 SSE 实时推流

1. **专属配置片段（`ateng.boot.realtime.*` 与网关路由）**：

```yaml
ateng:
  boot:
    realtime:
      # 与 ext.notice.realtime-enabled 联动控制；保持禁用 WebSocket 与通配 CORS
      enabled: ${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}
      websocket:
        enabled: false
      sse:
        enabled: true
        path: /admin/ext/notice/stream
        default-timeout: 30m
      cors:
        allowed-origins: []
        allow-credentials: false
      auth:
        login-type: admin
        token-name: satoken-admin
        allow-anonymous: false
      heartbeat:
        interval: 25s
```

2. **实时推送契约与拦截矩阵**：
   - 前端携带 `satoken-admin` 请求头（不使用 URL query 参数传身份）通过 `fetch` 流式连接 `GET /admin/ext/notice/stream`，后端在事务提交后推送 `event = "notice"` 的 [`NoticeSseEnvelopeVO`](./src/main/java/io/github/atengk/solid/ext/notice/vo/NoticeSseEnvelopeVO.java)（仅含 `noticeId`/`title`/`noticeType`/`level`/`publishTime`/`bizUrl`，严禁携带完整正文）；
   - `GET /admin/ext/notice/stream?userId=1` 或 `?tenantId=1` ➔ [`ExtNoticeSseGuardInterceptor`](./src/main/java/io/github/atengk/solid/ext/notice/interceptor/ExtNoticeSseGuardInterceptor.java) 直接抛 `111009` 拒绝；
   - `realtime-enabled=false` 或登录人归属租户未购 `notice` 套餐 ➔ 拦截器 Fail-Closed 抛出 `111009`。

3. **边界与防御**：
   - **双视角物理隔离**：管理端操作（`/admin/ext/notice/{page,detail,...}`）跟从当前工作租户 `TenantContextHolder`；个人侧接口（`/admin/ext/notice/inbox/**`、`/unread-count`、`/stream`）统一通过 [`ExtNoticePersonalAccessSupport`](./src/main/java/io/github/atengk/solid/ext/notice/support/ExtNoticePersonalAccessSupport.java) 锁定登录人归属租户 `ownerTenantId`（平台超管跨租户观察态锁定 `0L`），不会因切换观察租户而切断本人铃铛与 SSE。
   - **个人隐藏不伪造已读**：`PUT /admin/ext/notice/inbox/{id}/hide` 仅写 `is_hidden = 1` 与 `hidden_time`，若原先为未读或无回执行则保持 `is_read = 0`，确保管理端阅读统计真实准确。
   - **一键全部已读两步收敛**：[`ExtNoticeInboxService.markAllRead`](./src/main/java/io/github/atengk/solid/ext/notice/service/ExtNoticeInboxService.java) 先批量更新当前已有未读且未隐藏回执，再为尚未落库回执的可见 `ALL` 公告分批幂等补插已读回执（受 `uk_ext_notice_receipt_pair` 唯一键并发兜底）。

---

## 4. 扩展点与非功能防线

- **可插拔 SPI**：
  - [`ExtNoticeAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/notice/autoconfigure/ExtNoticeAutoConfiguration.java) 注册 `SolidExtensionDescriptor`（`extensionId = "notice"`、`exposeBeforeLogin = false`、`isMonolithOnlyForFrontend = false`、`isTenantPackageGated = true`）与 `FlywayModuleRegistration`（`moduleName = "ext_notice"`）；
  - 内部业务模块可通过注入 [`NoticeSendService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/notice/NoticeSendService.java) 发送站内信/通知；
  - 外部通道扩展只需注册自定义 [`NoticeChannelSender`](./src/main/java/io/github/atengk/solid/ext/notice/spi/NoticeChannelSender.java) Bean（如邮件、企微、钉钉），将在主库事务提交后由专用受管线程池 [`extNoticeAsyncExecutor`](./src/main/java/io/github/atengk/solid/ext/notice/autoconfigure/ExtNoticeAutoConfiguration.java) 异步派发，通道异常仅记告警日志绝不回滚通知主记录。
- **跨库零方言与安全防线**：
  - 全部 `LIKE` 模糊检索走 `ExtNoticeContextSupport.applyContainsLike`（统一 `ESCAPE '!'`），回执批写走标准 SQL 查存量 + 唯一键冲突兜底（兼容 MySQL / PostgreSQL / H2）；
  - `SseNoticeChannelSender` 向多用户推送时按受控分块迭代调用 `RealtimeTemplate.sendToUser(userId, ownerTenantId, message)`，全员广播走单次 `sendToTenant`。

---

## 5. 完整配置清单、错误码附录与关联文档

### 5.1 全量配置字典（`ateng.solid.ext.notice.*`）

| 配置键 | 默认值 | 校验边界 / 说明 |
| :--- | :--- | :--- |
| `enabled` | `false` | 扩展模块总开关（对应 `SOLID_EXT_NOTICE_ENABLED`） |
| `realtime-enabled` | `false` | SSE 实时触达子开关（对应 `SOLID_EXT_NOTICE_REALTIME_ENABLED`，仅在 `enabled=true` 时生效） |
| `max-target-users` | `5000` | 单次定向发送允许展开的最大正常在职接收人数（范围 `[1, 50000]`） |
| `schedule-poll-interval` | `30s` | 定时发布扫描任务固定轮询间隔（须为正时长） |
| `receipt-batch-size` | `500` | 定向回执异步分批写入单批上限（范围 `[1, 1000]`） |
| `inbox-recent-limit` | `8` | 顶栏最近通知抽屉默认最大返回条数（范围 `[1, 50]`） |
| `batch-delete-max-size` | `50` | 单次批量逻辑删除最大允许通知条数（范围 `[1, 100]`） |

### 5.2 业务错误码附录（`111000~111999`）

| 枚举常量 | 错误码 | 默认提示文案 |
| :--- | :---: | :--- |
| `NOTICE_NOT_FOUND` | `111001` | 通知记录不存在 |
| `NOTICE_STATUS_NOT_ALLOWED` | `111002` | 当前通知状态不允许执行该操作 |
| `NOTICE_DELETE_STATUS_FORBIDDEN` | `111003` | 仅草稿或已撤回状态的通知允许删除 |
| `NOTICE_DELETE_BATCH_TOO_LARGE` | `111004` | 单次批量删除通知数量超出上限 |
| `NOTICE_BIZ_URL_INVALID` | `111005` | 跳转路径仅允许以单斜杠开头的合法站内相对路由 |
| `NOTICE_TARGET_REQUIRED` | `111006` | 非全员投递时必须指定至少一个有效投递目标 |
| `NOTICE_TARGET_USERS_EXCEEDED` | `111007` | 目标接收人数超出单次发送上限 |
| `NOTICE_SCHEDULE_TIME_REQUIRED` | `111008` | 定时发布时间不能为空且必须晚于当前时间 |
| `NOTICE_REALTIME_FORBIDDEN` | `111009` | 通知实时通道未启用或无权访问 |

### 5.3 关联文档与模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0011`](../docs/adr/0011-ext-notice-hybrid-receipt-and-sse-isolation.md)
- 单体本地敏感配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务本地共享配置模板：[`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- 服务端架构总览：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
