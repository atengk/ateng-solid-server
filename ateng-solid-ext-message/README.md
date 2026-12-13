# ateng-solid-ext-message · 多通道消息模板与触达中心模块

> 一句话定位：`ateng-solid` 的可插拔外部多通道消息模板与触达中心模块（[`ADR-0019`](../docs/adr/0019-ext-message-and-shared-sms-mail-architecture.md) · `extensionId = "message"` · Flyway 顺位 `170` · 菜单 `57000~57005` · 错误码 `118001~118022`），统一收敛企微 / 钉钉 / 飞书群机器人、云短信与 SMTP 邮件五类外部通道配置，复用并隔离共享短信/邮件底座，提供零明文密钥保管、防注入模板权威预览、零 PII 内部选人混发、受控平台兜底及基于根行 CAS 的不可变人工重发全链路能力。

---

## 0. 对外契约与能力全景速查矩阵

| 接口前缀 / 核心 SPI | 核心路径 / 方法 | 权限码 / 暴露域 | 核心职责 | 入口实现源码 |
| :--- | :--- | :--- | :--- | :--- |
| `/admin/ext/message/channels` | `GET /page`, `GET /options`, `GET /{id}`<br>`POST`, `PUT /{id}`, `PUT /{id}/status`, `DELETE /{id}`, `POST /test` | `ext:message:list`<br>`ext:message:channel` | 五类通道增改删、互斥默认、留空不变与显式清除密钥、未保存或合并库内密文实时试发（记 `is_test=1`） | [`MessageChannelController.java`](./src/main/java/io/github/atengk/solid/ext/message/controller/MessageChannelController.java) |
| `/admin/ext/message/templates` | `GET /page`, `GET /options`, `GET /{id}`<br>`POST`, `PUT /{id}`, `PUT /{id}/status`, `DELETE /{id}`<br>`POST /preview` | `ext:message:list`<br>`ext:message:template`<br>`POST /preview` 为 `ext:message:list` | 通道×体裁合法校验、扁平 `${var}` 防注入扫描、唯一后端权威预览渲染与逻辑删除 | [`MessageTemplateController.java`](./src/main/java/io/github/atengk/solid/ext/message/controller/MessageTemplateController.java) |
| `/admin/ext/message` | `GET /recipient-users`<br>`POST /send` | `ext:message:send` | 零 PII 在职内部用户搜索（`<=50`）、显式目标与内部用户混发、手动业务发信与 `isTest=true` 试发 | [`MessageSendController.java`](./src/main/java/io/github/atengk/solid/ext/message/controller/MessageSendController.java) |
| `/admin/ext/message/logs` | `GET /page`, `GET /{id}`<br>`POST /{id}/resend` | `ext:message:log`<br>`resend` 为 `ext:message:send` | 单目标审计台账多维分页检索、脱敏正文摘要详情，及根行 CAS 并发保护不可变重发（最多 `3` 次） | [`MessageLogController.java`](./src/main/java/io/github/atengk/solid/ext/message/controller/MessageLogController.java) |
| 编程式内部发信门面 | `MessageSendService#send(MessageSendCommand)` | Common SPI 内部接口（覆盖 `NoopMessageSendService`） | 供系统与其它业务模块在开关开启时直接同步投递多通道模板消息并自动记入发送台账 | [`ExtMessageSendService.java`](./src/main/java/io/github/atengk/solid/ext/message/service/ExtMessageSendService.java) |
| 运行时动态渠道供给器 | `DynamicSmsChannelProvider` · `DynamicMailAccountProvider` · `DynamicNotificationChannelProvider` | `extmsg:t{tenantId}:{channelCode}` | 按规范逻辑命名空间从 DB 懒加载并内存解密渠道配置，严守静态配置与 `ext-auth-otp` 物理零污染 | [`DynamicSmsChannelProvider.java`](./src/main/java/io/github/atengk/solid/ext/message/provider/DynamicSmsChannelProvider.java) |
| 生命周期、自推导与定时清理 | `ExtMessageEnvironmentPostProcessor` · `ExtMessageProdFailFastGuard` · `MessageLogCleanupScheduler` | Spring 启动阶段 & 每日 `03:45` 定时调度 | OR 布尔推导激活三大底座及安全默认值、`prod` 环境 4 项安全底线 Fail-Fast 阻断与 Redis 分布式锁分批清理 | [`ExtMessageEnvironmentPostProcessor.java`](./src/main/java/io/github/atengk/solid/ext/message/env/ExtMessageEnvironmentPostProcessor.java) |

---

## 1. 模块定位与依赖边界

- **极简独立域与同源双装配**：模块内聚实体、Flyway 脚本、服务与控制器，向内仅依赖 `ateng-solid-common` 与 `ateng-solid-system-api`（`RemoteTenantService`、`RemoteRecipientService`、`RemoteUserService`），不反向依赖 `system`、`auth`、`security` 或任何其他 `ext-*` 模块（`requiresExtensions = []`）；同时装配在单体壳 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system` 中，Cloud 网关通过 `solid-ext-message`（`Path=/admin/ext/message/**`）路由转发并保持 `SA-SAME-TOKEN` 零信任保护。
- **词汇与上下文约定**：完整通用语言与禁用边界详见 [`CONTEXT.md`](./CONTEXT.md)；多端集成与依赖坐标真源以 [`pom.xml`](./pom.xml) 为准。
- **命名空间严格物理隔离**：所有动态数据库渠道统一封装为逻辑名称 `extmsg:t{tenantId}:{channelCode}`；三大供给器仅认领该前缀请求，静态 YAML 与 `ext-auth-otp` 登录短信/邮件渠道均不落入此命名空间，并在变更后通过 [`MessageChannelEvictPublisher.java`](./src/main/java/io/github/atengk/solid/ext/message/support/MessageChannelEvictPublisher.java) 在事务提交后（`afterCommit`）跨节点热驱逐缓存。
- **开关默认与双扩展 OR 推导**：总开关 `ateng.solid.ext.message.enabled` 默认 `false`；关闭时不注册控制器、不建任务、不触发迁移。[`ExtMessageEnvironmentPostProcessor.java`](./src/main/java/io/github/atengk/solid/ext/message/env/ExtMessageEnvironmentPostProcessor.java) 联立 `ext-auth-otp` 与 `ext-message` 幂等推导 `ateng.boot.{sms,mail,notification}.enabled` 并注入纯 DB 运行所需的 `allow-empty-accounts=true` 等安全默认值。

---

## 2. 核心领域闭环与架构逻辑

### 2.1 多通道渠道双列隔离与留空编辑 (`MessageChannelService` / `MessageChannelCodec`)

```text
  新增/编辑上行 ──▶ 通道类型合法校验 (WECOM/DINGTALK/FEISHU/SMS/EMAIL, 禁 GENERIC & MOCK)
                       │
                       ├──▶ 群机器人 Webhook ──▶ MessageWebhookSecurityGuard (HTTPS + 白名单 + DNS防SSRF)
                       │
                       ▼
           public_config_json (明文JSON)  +  secret_config_json (StrictEncrypt 密文 "v1:...")
                       │
           编辑留空凭据时自动合并库内原密文，或依据 clear* 标志位精确清除；详情/分页永不回显明文
```

1. **五类通道与互斥默认**：支持 `WECOM`、`DINGTALK`、`FEISHU`、`SMS`（15 家官方驱动且显式拒绝 `MOCK`）、`EMAIL`（SMTP / `AUTO`/`PASSWORD`/`XOAUTH2`/`NONE`）；编码 `[a-z0-9][a-z0-9_-]{0,63}` 创建后不可变；同租户同类型下最多一个 `is_default = 1`。
2. **连通性试发安全记账**：`/channels/test` 支持未保存草稿直测或编辑态合并库内已解密凭据执行测试；固定记入 `ext_message_log` 且置 `is_test = 1`、`retryable = 0`，并在邮件测试留空 `testReceiver` 时仅执行 SMTP 握手诊断。
3. **占用删除保护**：若渠道仍被未删除模板绑定 `channel_id`，删除渠道将被拦截并抛出 `118005`（`MESSAGE_CHANNEL_IN_USE`）。

### 2.2 模板防御校验与权威渲染预览 (`MessageTemplateRenderEngine`)

1. **通道 × 体裁严格正交**：`WECOM`/`DINGTALK`/`FEISHU` 允许 `TEXT`、`MARKDOWN`、`CARD`；`SMS` 仅允许 `TEXT`（且按 `variableSchema` 声明顺序映射厂商位置参数）；`EMAIL` 仅允许 `TEXT`、`HTML`；越界抛出 `118012`。
2. **扁平 `${var}` 与防注入**：仅允许扁平标识符 `^[A-Za-z_][A-Za-z0-9_]*$`；阻断含 `.` 反射路径、`$!{}` 裸输出及未在 `variableSchema` 显式声明的占位符（`118013`）。
3. **唯一后端权威预览 (`POST /preview`)**：按 `显式传入值 > exampleValue > defaultValue > 保留占位符(记录 missingVariables)` 回退渲染并按通道转义（HTML 体裁由服务端防御 XSS 并由前端隔离于 `<iframe sandbox="">` 渲染）。

### 2.3 发信编排、零 PII 选人、平台共享兜底与不可变重发 (`ExtMessageSendService` / `MessageLogService`)

1. **零 PII 选人与混发去重**：`GET /recipient-users` 通过 `RemoteRecipientService` 仅返回 `{ userId, username, nickname, deptId, deptName }`（单次上限 `50` 条，绝对不含手机号/邮箱）；后端发信前统一按最大 `100` 目标数拦截，内部用户真实联系方式仅于投递瞬间在服务端解析并用 `****` 脱敏入库与回执。
2. **渠道路由优先级与平台兜底边界**：依次按`显式指定渠道(仅限当前租户)` -> `模板绑定自有渠道` -> `租户同通道默认启用渠道` -> `受控平台共享兜底`解析；**平台共享兜底仅在 `allow-platform-fallback = true` 且无同类型自有启用渠道时，面向明确标记 `platform_shared = 1` 的平台 (`tenant_id = 0`) `SMS`/`EMAIL` 生效**：
   - 群机器人永久禁止设置 `platform_shared = 1`（`118008`）或跨租户兜底（`118017`）；
   - 租户自建 `SMS` 模板（`tenant_id != 0` 且未标平台共享）若路由落至平台共享短信渠道，将被厂商模板归属锁拦截抛出 `118018`（`MESSAGE_SMS_TEMPLATE_CHANNEL_MISMATCH`）；
   - 借用平台渠道发信时，日志行 `tenant_id` 记为**发起租户**、`channel_tenant_id` 记为 `0`，实现计费审计归属透明。
3. **单目标不可变台账与根行 CAS 重发**：
   - `isTest = true` 试发强禁 `@all`（`118015`）并置 `retryable = 0`；正式发信失败且网关返回可重发异常时，加密封存 `receiver_encrypted` 与 `resend_payload_json`（<= `64KB`），**一旦成功即清空该两列**；
   - `POST /logs/{id}/resend` 在原根日志行（`root_log_id`）上以数据库原子 CAS 递增 `retry_count`（上限 `3`）并校验 `is_test = 0`、`retryable = 1`、`retry_resolved = 0`（违反抛出 `118021`），随后按当前最新渠道状态投递并**新增一条重发子日志行**（`retry_from_log_id` 指向来源日志，`root_log_id` 继承根日志）；补发成功后将根行标记 `retry_resolved = 1` 并抹除敏感暂存密文。
4. **短信成本日熔断与低峰历史清理**：发信前调用 [`SmsChannelFoundationAdapter.java`](./src/main/java/io/github/atengk/solid/ext/message/support/SmsChannelFoundationAdapter.java) 校验渠道及租户维度日预算（超限抛 `118019`）；[`MessageLogCleanupScheduler.java`](./src/main/java/io/github/atengk/solid/ext/message/scheduler/MessageLogCleanupScheduler.java) 每天默认 `03:45` 抢占 Redis 分布式锁（`solid:ext:message:log-cleanup-lock`）按 `1000` 条/批（单轮上限 `500` 批）物理清理过期日志。

---

## 3. 安全护栏与非功能底线

| 护栏名称 | 实现类 | 防御机制 |
| :--- | :--- | :--- |
| 生产启动 Fail-Fast 守卫 | [`ExtMessageProdFailFastGuard.java`](./src/main/java/io/github/atengk/solid/ext/message/guard/ExtMessageProdFailFastGuard.java) | `prod` Profile 下强制校验：1）必须装配 `StringRedisTemplate`（禁单机内存限流降级）；2）`allow-private-webhook-in-non-prod` 必须为 `false`；3）`ateng.boot.mybatis-plus.crypto.secret-key` 必须非空、无占位符且合法；4）`ateng.boot.notification.rate-limit.distributed` 不得为 `false` |
| Webhook 出站白名单与防 SSRF | [`MessageWebhookSecurityGuard.java`](./src/main/java/io/github/atengk/solid/ext/message/support/MessageWebhookSecurityGuard.java) | 强制要求官方 `https://`、命中企微/钉钉/飞书默认域名或显式 `allowed-webhook-hosts`、执行 DNS 解析并阻断回环/私网/云元数据地址 (`169.254.169.254`) 与禁止 HTTP 跳转（仅非 `prod` 且显式 `allow-private-webhook-in-non-prod=true` 放行本地测试） |
| 凭据与收件地址最小化 | [`MessageChannelCodec.java`](./src/main/java/io/github/atengk/solid/ext/message/support/MessageChannelCodec.java) · [`ExtMessageSendService.java`](./src/main/java/io/github/atengk/solid/ext/message/service/ExtMessageSendService.java) | 渠道凭据双列密文持久化且接口/日志零明文回显；`/recipient-users` 零手机/邮箱；发送成功态台账清空 `receiver_encrypted` 与 `resend_payload_json`；失败原因摘要执行脱敏拦截与截断 |
| 租户物理隔离 | Flyway + MyBatis-Plus 租户拦截器 | `ext_message_channel`、`ext_message_template`、`ext_message_log` 均未进入忽略表清单，全部受行级租户隔离守护；平台兜底受双层开关与租户可用性前置检核制约 |

---

## 4. 完整配置项、错误码与数据结构附录

### 4.1 核心配置项清单 (`ateng.solid.ext.message.*`)

> 配置真源：[`SolidExtMessageProperties.java`](./src/main/java/io/github/atengk/solid/ext/message/properties/SolidExtMessageProperties.java) 与默认配置模板 [`application.yml`](../ateng-solid-bootstrap/src/main/resources/application.yml)。

| 配置键 | 类型 | 默认值 / 占位示例 | 约束与说明 |
| :--- | :--- | :--- | :--- |
| `ateng.solid.ext.message.enabled` | `boolean` | `${SOLID_EXT_MESSAGE_ENABLED:false}` | 模块总开关（关闭时不装配业务 Bean、接口与调度任务） |
| `ateng.solid.ext.message.allow-platform-fallback` | `boolean` | `${SOLID_EXT_MESSAGE_ALLOW_PLATFORM_FALLBACK:false}` | 是否允许无自有通道租户回落平台 (`tenant_id=0`) 的 `platform_shared=1` `SMS`/`EMAIL` 渠道 |
| `ateng.solid.ext.message.max-receivers-per-batch` | `int` | `100` | 单次触发收件目标上限（含显式列表与内部用户聚合后，有效范围 `1~500`） |
| `ateng.solid.ext.message.max-resend-attempts` | `int` | `3` | 失败根台账单链累计最大人工重发次数（原子 CAS 保护） |
| `ateng.solid.ext.message.max-resend-payload-bytes` | `int` | `65536` | 失败可重发台账 `resend_payload_json` 允许的 UTF-8 上限字节 |
| `ateng.solid.ext.message.rendered-snippet-max-chars` | `int` | `4096` | 发送台账渲染摘要截断上限字符数 |
| `ateng.solid.ext.message.default-sms-daily-quota` | `long` | `0` | 租户默认短信每日发送预算（`0` 表示继承短信底座全局默认阈值） |
| `ateng.solid.ext.message.webhook-host-whitelist-enabled` | `boolean` | `true` | 是否开启群机器人 Webhook 官方域名与白名单校验 |
| `ateng.solid.ext.message.allowed-webhook-hosts` | `List<String>` | `[]` | 额外允许的私有化部署企微/钉钉/飞书 Webhook 域名白名单 |
| `ateng.solid.ext.message.allow-private-webhook-in-non-prod` | `boolean` | `false` | 仅限非 `prod` 本地测试放行回环/私网 Mock Webhook；`prod` 启用立即启动阻断 |
| `ateng.solid.ext.message.log-retention-days` | `int` | `30` | `ext_message_log` 历史审计台账物理留存天数（`>=1`） |
| `ateng.solid.ext.message.log-cleanup-cron` | `String` | `"0 45 3 * * ?"` | 每日低峰分批物理清理 `ext_message_log` 任务的 Cron 表达式 |

### 4.2 模块专属业务错误码 (`ExtMessageResultCode`, `118001 ~ 118022`)

> 错误码真源：[`ExtMessageResultCode.java`](./src/main/java/io/github/atengk/solid/ext/message/enums/ExtMessageResultCode.java)。

| 错误码 | 枚举名 | 默认提示信息与触发条件 |
| :--- | :--- | :--- |
| `118001` | `MESSAGE_EXTENSION_DISABLED` | 消息中心扩展未开启 |
| `118002` | `MESSAGE_CHANNEL_NOT_FOUND` | 消息渠道不存在或无权访问 |
| `118003` | `MESSAGE_CHANNEL_DISABLED` | 消息渠道已停用 |
| `118004` | `MESSAGE_CHANNEL_CODE_EXISTS` | 同一租户内渠道编码已存在 |
| `118005` | `MESSAGE_CHANNEL_IN_USE` | 渠道仍被有效消息模板绑定引用，请先解绑后再删除 |
| `118006` | `MESSAGE_CHANNEL_CONFIG_INVALID` | 消息渠道配置参数非法（含通道编码格式非法或选用禁用的 `MOCK` 厂商） |
| `118007` | `MESSAGE_WEBHOOK_URL_BLOCKED` | 群机器人 Webhook 地址未通过安全校验（非 HTTPS、未命中白名单或命中私网/SSRF） |
| `118008` | `MESSAGE_CHANNEL_SHARE_FORBIDDEN` | 仅平台默认租户（`tenant_id = 0`）的短信/邮件通道允许标记为平台共享 |
| `118009` | `MESSAGE_TEMPLATE_NOT_FOUND` | 消息模板不存在或无权访问 |
| `118010` | `MESSAGE_TEMPLATE_DISABLED` | 消息模板已停用 |
| `118011` | `MESSAGE_TEMPLATE_CODE_EXISTS` | 同一租户内消息模板编码已存在 |
| `118012` | `MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID` | 消息模板正文体裁与适用通道不匹配 |
| `118013` | `MESSAGE_TEMPLATE_VARIABLE_INVALID` | 模板变量声明或占位符表达式不合法（含 `.` 反射路径、`$!{}` 或未声明变量） |
| `118014` | `MESSAGE_TEMPLATE_VARIABLE_MISSING` | 正式发送缺少模板必填变量参数 |
| `118015` | `MESSAGE_MENTION_ALL_FORBIDDEN` | 当前模板或测试发送模式禁止全员提醒（`@all`） |
| `118016` | `MESSAGE_RECEIVER_INVALID` | 接收目标列表为空、格式非法或超出单次上限（`100`） |
| `118017` | `MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE` | 平台共享消息渠道未就绪或未授权使用平台兜底 |
| `118018` | `MESSAGE_SMS_TEMPLATE_CHANNEL_MISMATCH` | 租户自建短信模板不能使用平台共享短信渠道，请配置租户自有短信渠道 |
| `118019` | `MESSAGE_DAILY_QUOTA_EXCEEDED` | 短信通道或租户今日发送配额已达上限 |
| `118020` | `MESSAGE_LOG_NOT_FOUND` | 消息发送记录不存在 |
| `118021` | `MESSAGE_LOG_RESEND_NOT_ALLOWED` | 当前发送记录不支持重发或已达重发上限（测试记录、已闭环或超 `3` 次） |
| `118022` | `MESSAGE_DELIVERY_FAILED` | 消息外部投递失败 |

### 4.3 数据结构与种子菜单权限（Flyway `ext_message` 顺位 `170`）

> DDL 真源：[`V1.0.0__ext_message_init.sql` (MySQL)](./src/main/resources/db/migration/ext_message/mysql/V1.0.0__ext_message_init.sql) · [`V1.0.0__ext_message_init.sql` (PostgreSQL)](./src/main/resources/db/migration/ext_message/postgresql/V1.0.0__ext_message_init.sql)。

- **`ext_message_channel`**：多通道配置表，物理分离 `public_config_json`（公开参数）与 `secret_config_json`（密文凭据），维护 `(tenant_id, channel_code, deleted)` 唯一索引及 `is_default`、`platform_shared` 标记。
- **`ext_message_template`**：消息模板表，存储 `channel_type`、`channel_id`、`content_type`、`provider_template_id`、`title_template`、`content_template`、`variable_schema_json`、`card_config_json` 与 `allow_mention_all`、`platform_shared` 约束。
- **`ext_message_log`**：单目标不可变台账表，以 `batch_id` 串联批次、`root_log_id` + `retry_from_log_id` 串联重发链，独立存储 `receiver_masked`、`rendered_snippet`、`retry_count`、`retry_resolved` 与可重发失败行按需加密字段 `receiver_encrypted` / `resend_payload_json`（成功后置空）。
- **`sys_menu` 确定性种子（`57000 ~ 57005`，挂载 `2000 基础配置` 目录，`platform_only = 0`）**：
  - `57000` 消息中心（菜单路径 `/ext/message`，组件 `ext/message/index`）
  - `57001` 消息中心查询（`ext:message:list`）
  - `57002` 渠道配置管理（`ext:message:channel`）
  - `57003` 消息模板管理（`ext:message:template`）
  - `57004` 消息发送与重发（`ext:message:send`）
  - `57005` 发送记录查询（`ext:message:log`）

---

## 5. 文档自检清单

- [x] 目录骨架清晰，包含 `0. 对外契约与能力全景速查矩阵` 且全量接口/SPI 已覆盖
- [x] 配置键（`ateng.solid.ext.message.*`）、错误码（`118001~118022`）及菜单种子（`57000~57005`）与后端源码及 DDL 1:1 对齐
- [x] 外部依赖与框架版本不写死版本号，统指 [`pom.xml`](./pom.xml) 真源
- [x] 内部引用全数采用相对路径，无 `file:///` 或本地盘符绝对路径
- [x] 凭据与收件人示例仅使用语义占位或说明文字，零明文密钥
