# ADR-0019: 多通道消息中心扩展 (`ext-message`) 与共享短信/邮件底座 (`ateng-boot-{sms,mail}`) 解耦架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-13`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-system`、`ateng-solid-ext-auth-otp`、`ateng-solid-ext-message`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架裁剪与引用计数演进）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P0) 总蓝图](../../../docs/specs/phase2-wave3-p0-extensions-blueprint.md) · [`Spec 8D` 详细实施规格](../../../docs/specs/phase2-wave3-spec8d-message-center.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`atengk/ateng-solid#198`](https://github.com/atengk/ateng-solid/issues/198) · [`atengk/ateng-boot#1220` (`B53`)](https://github.com/atengk/ateng-boot/issues/1220) · [`atengk/ateng-boot#1222` (`B55`)](https://github.com/atengk/ateng-boot/issues/1222) · [`atengk/ateng-boot#1225` (`B58`)](https://github.com/atengk/ateng-boot/issues/1225) ~ [`#1228` (`B61`)](https://github.com/atengk/ateng-boot/issues/1228) · [`atengk/ateng-ui#400` (`U29`)](https://github.com/atengk/ateng-ui/issues/400)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P0) 收官扩展 **`ext-message`**（企微/钉钉/飞书/短信/邮件多通道渠道托管、`${var}` 防注入模板中心与人工重发台账）并整合 `ateng-boot-{core,web,notification,sms,mail,observability,mybatis-plus}` 与 `ateng-ui`（`U29`）时，经对现网单体/Cloud 三壳与 `ext-auth-otp` / `ext-notice` 源码实证核查，暴露出五类难以逆转的结构性张力：

1. **`ateng-boot-{sms,mail}` 与 `ext-auth-otp` 独占耦合及环境开关覆盖陷阱**：现网 `ateng-boot-sms` 与 `ateng-boot-mail` 仅由 `ateng-solid-ext-auth-otp` 直接依赖，且 `ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`deploy/nacos/ateng-solid-cloud-auth.yaml` 在 `EXT:AUTH_OTP_CFG` 中硬编码了 `ateng.boot.sms.enabled: ${SOLID_SMS_ENABLED:false}`；与此同时，`scripts/customize/extensions-manifest.mjs` 中由 `auth-otp` 独占声明了 `/ateng\.boot\.sms\./g` 与 `/ateng-boot-(?:sms|mail)/g`。若让挂载于 `cloud-system`（及单体 `bootstrap`）的 `ext-message` 直接引入二者而不解耦，将同时触发：① 单体开启 `ext-message` 但未设置 `SOLID_SMS_ENABLED=true` 时，YAML 高优先级属性覆盖 `EnvironmentPostProcessor` 导致短信被强关；② `cloud-auth` 与 `cloud-system` 共用环境变量引发双壳互锁及 `prod` 假阻断；③ `customize.sh --mode full` 单裁 `auth-otp` 时误删 `ext-message` 依赖或触发底座快照误报。
2. **多租户平台兜底下的跨租户串群与云短信模板错配风险**：若允许业务租户在无自有渠道时无条件回落平台租户（`tenant_id = 0`）默认渠道，当平台配置了内部运维企微/钉钉/飞书群机器人默认渠道时，租户的业务消息将被错误发送至平台内部群聊造成信息泄漏；此外，短信服务商物理模板 ID 强绑定云账号主体，把租户自建短信模板投递到平台共享短信账号将必然遭厂商拒发。
3. **发送列表脱敏与“人工重发”的数据矛盾及并发重复重发风险**：管理台列表与详情严禁回传明文手机号与邮箱，但如果发送台账仅保存 `receiver_masked`（如 `138****1234`），管理员对失败消息点击「重发」时将无法还原真实送达地址；同时，若每次发送无论成败均永久冗余保存整份重发载荷，或重发时直接原地覆写失败记录、缺少行级原子抢占，将引发库表膨胀、审计失真与并发连点超 3 次重发漏洞。
4. **五类异构渠道凭据加密、出站 SSRF 防线与零静态 YAML 混读边界**：企微/钉钉/飞书依赖含 `access_token` 的 Webhook URL 与可选签名密钥，短信依赖云厂商 `AccessKeySecret`，邮件依赖 SMTP 口令或授权码；若在数据库表展开 15+ 稀疏列会导致表结构臃肿，若使用非严格加解密处理器会在多节点密钥错配时将 `"v1:..."` 密文当作真凭据发出；且群机器人 Webhook 若不加域名白名单与内网地址阻断，后台渠道配置将沦为 SSRF 探测跳板。
5. **跨扩展零强耦合与 `ateng-solid-system-api` PII 隔离边界**：`ext-message` 须与 `ext-auth-otp`（`cloud-auth` 认证低延迟静态发码）及 `ext-notice`（站内信公告，`NoticeDispatchContext` 刻意不含正文）保持 `requiresExtensions: []` 零强依赖；同时 `RemoteRecipientService` 依据 `ADR-0011` 故意屏蔽了手机号与邮箱，若需支持向内部 `userId` 定向发送外部触达，必须在前端选人零暴露的前提下划定最小后端受权解析边界。

---

## 2. 核心架构决策

### 2.1 共享 `ateng-boot-{sms,mail}` 解耦、双扩展幂等 OR 推导与 `SHARED_FOUNDATION_ASSETS` 引用计数裁剪

- **决策**：
  1. **依赖上收与共享资产引用计数纳管**：完整复刻 [`ADR-0018`](./0018-ext-screen-and-shared-realtime-architecture.md) 解耦 `ateng-boot-realtime` 的范式，在 `ateng-solid-ext-auth-otp/pom.xml` 与 `ateng-solid-ext-message/pom.xml` 中将 `ateng-boot-sms` 与 `ateng-boot-mail` 统一改标为 `<optional>true</optional>`（`ateng-boot-notification` 归 `ext-message` 独占直接依赖）；将其作为共享宿主基础设施上收至 `ateng-solid-bootstrap/pom.xml`、`ateng-solid-cloud-auth/pom.xml` 与 `ateng-solid-cloud-system/pom.xml` 的 `EXT:SMS_MAIL_SHARED_DEP` 围栏中。同步在根仓 `scripts/customize/extensions-manifest.mjs` 的 `SHARED_FOUNDATION_ASSETS` 注册 `id: 'sms-mail'`（`owners: ['auth-otp', 'message']`），并将 `ateng-boot-{sms,mail}` 正则模式移出 `auth-otp` 独占声明，彻底杜绝单裁误杀。
  2. **清理硬编码 YAML 开关并采用幂等布尔 OR `EnvironmentPostProcessor`**：移除 `bootstrap`、`cloud-auth` 与 `deploy/nacos/ateng-solid-cloud-auth.yaml` 中 `EXT:AUTH_OTP_CFG` 下的硬编码 `ateng.boot.sms.enabled: ${SOLID_SMS_ENABLED:false}`（于 `EXT:SMS_MAIL_SHARED_CFG` 仅留注释）；分别在 `ext-auth-otp`（`ExtAuthOtpEnvironmentPostProcessor`，`ORDER = LOWEST_PRECEDENCE - 20`）与 `ext-message`（`ExtMessageEnvironmentPostProcessor`，`ORDER = LOWEST_PRECEDENCE - 19`）实现纯字符串低优先级默认属性源 **`"atengSolidSharedMessagingDefaults"`**（`remove` + `addLast` 幂等覆盖）：
     - `otpSmsOn = (authOtp.enabled && authOtp.sms.enabled) || isTrue("SOLID_SMS_ENABLED")`（完整保持对 `SOLID_SMS_ENABLED` 的向下兼容）；
     - `otpMailOn = authOtp.enabled && authOtp.email.enabled`；
     - `msgOn = ext.message.enabled`；
     - 推导写入 `ateng.boot.sms.enabled = otpSmsOn || msgOn`、`ateng.boot.mail.enabled = otpMailOn || msgOn || hasExplicitStaticMailHost(env)`、`ateng.boot.notification.enabled = msgOn`；并在 `msgOn == true` 时注入 `B61` `ateng.boot.observability.health.{sms,mail}.ignore-when-empty = true`、分布式限流 `ateng.boot.notification.rate-limit.distributed = true`（存在 Redis 配置时）与 `ateng.boot.sms.default-channel = load-balance`（依托 `B59` 放行纯 DB 渠道而不覆盖显式静态默认渠道）。
  3. **动静渠道命名空间隔离与底座 Pub/Sub 复用**：`ext-message` 动态渠道在三大底座注册表中的逻辑名称统一强制采用 **`extmsg:t{tenantId}:{channelCode}`** 前缀，`SmsChannelProvider` / `MailAccountProvider` / `NotificationChannelProvider` 仅响应 `extmsg:` 前缀并查询数据库解密构造运行时模型，**严禁回退读取静态 YAML 或 `ateng-solid-common.yaml`**，确保单体模式下与 `ext-auth-otp` 静态渠道 100% 物理隔离；渠道编辑/停用/删除后在 `afterCommit` 直接发布底座自带 `SmsChannelEvictEvent`、`MailAccountEvictEvent` 与 `NotificationOperations#evictChannelCache`，100% 复用底座 Redis Pub/Sub 集群热驱逐能力。

### 2.2 五类渠道收敛、双列严格加密存储与出站 SSRF/域名防线

- **决策**：
  1. **五类官方触达渠道收敛**：`ext-message` 仅支持 **`WECOM`、`DINGTALK`、`FEISHU`、`SMS`、`EMAIL`** 五类通道，**不开放 `Platform.GENERIC`**（通用对外出站回调统一归口 [`ext-open-platform`](./0017-ext-open-platform-architecture.md)）。
  2. **双列 JSON 异构建模 + `StrictEncryptTypeHandler`**：`ext_message_channel` 将非敏感配置（厂商、SMTP 主机/端口/SSL、签名、扩展码、频控与日配额等）存放在明文 `public_config_json`，将全部敏感凭据（Webhook URL（含 `access_token`）、Webhook Secret、`AccessKeySecret`、SMTP 密码 / OAuth Token）收敛为整块密文列 `secret_config_json`，标注 `@FieldEncrypt(failOnDecryptError = true)` 与 `StrictEncryptTypeHandler`（防密钥错配静默返回 `"v1:..."` 密文）。后台详情 VO 仅返回各敏感字段的“是否已配置”布尔状态与脱敏摘要；编辑按字段执行“留空不改、填写覆写”；同租户同 `channel_type` 至多 1 条 `is_default = 1`（事务内互斥清旧默认）。
  3. **群机器人官方域名白名单与 SSRF 硬拦截**：`WECOM` / `DINGTALK` / `FEISHU` 的 Webhook URL 在保存与发送/试发阶段强制执行双层防线：① 默认启用官方域名白名单（`qyapi.weixin.qq.com`、`oapi.dingtalk.com`、`open.feishu.cn`、`open.larksuite.com`），私有化企业部署需通过 `ateng.solid.ext.message.allowed-webhook-hosts` 显式授权；② 依托 `B53` `NetUtil.isInternalOrReservedAddress(InetAddress)` 阻断回环、私网、Link-Local（含 `169.254.169.254`）、CGNAT 与 IPv6 ULA 等保留地址，仅非生产环境允许通过显式开关放行本地测试 Mock 服务完成零外网 E2E 验真。

### 2.3 `platform_shared` 显式平台共享兜底与短信模板归属约束

- **决策**：
  1. 当全局 `ateng.solid.ext.message.allow-platform-fallback=true` 开启且业务租户 `T` 未配置对应通道的启用自有渠道时，**仅允许回落至平台租户（`tenant_id = 0`）中渠道类型为 `SMS` 或 `EMAIL`、处于启用状态且显式勾选 `platform_shared = 1` 的默认共享渠道**。
  2. **`WECOM` / `DINGTALK` / `FEISHU` 群机器人渠道永久禁止跨租户共享兜底**（保存时强制拒绝设 `platform_shared = 1`），彻底消除不同租户业务消息串发入平台内部群聊的安全隐患。
  3. 模板解析同步遵循“本租户启用模板优先 ➔（仅当存在可共享兜底渠道时）平台 `tenant_id = 0` 且 `platform_shared = 1` 的启用模板”；对于 `SMS` 通道，**严禁将租户自建短信模板路由到平台共享短信渠道**（因为云厂商物理 `provider_template_id` 与云账号主体绑定），强制保证模板归属方与短信渠道归属方一致；所有发信预算（`DailyBudgetBreaker` 分 `scope` 统计）与发送台账（`ext_message_log.tenant_id`）始终记入**发起请求的业务租户 `T`**。

### 2.4 单目标发送台账、按需加密重发载荷与根行 CAS 不可变重发

- **决策**：
  1. **单目标单行台账与按需加密载荷**：每次批量发信生成共享 `batch_id`，按单个送达目标落库一条 `ext_message_log`；内部 `userId` 目标中若部分用户已停用或未绑定手机号/邮箱，不阻断同批次其余有效目标，仅为该目标单独记录不可重发的 `FAILED` 台账。对外列表/详情仅展示脱敏列 `receiver_masked` 与截断摘要 `rendered_snippet`（`<= 4KB`）；**仅对 `is_test = 0` 且具备重发资格的 `FAILED` 记录**，将真实目标列 `receiver_encrypted`（`StrictEncryptTypeHandler`，永不映射至任何 VO 或日志）与完整重发快照 `resend_payload_json`（`<= 64KB`，`StrictEncryptTypeHandler` 加密存储）落库，`SUCCESS` 与测试发送留空 `NULL` 防止库表无谓膨胀。
  2. **根行 CAS 原子抢占与不可变重发**：每条重发链由首条发送记录的 `root_log_id` 锚定；管理员发起重发时先对根记录执行数据库条件更新（`WHERE id = :rootId AND tenant_id = :tenantId AND status = 'FAILED' AND is_test = 0 AND retry_resolved = 0 AND retry_count < 3`），抢占成功方可使用加密快照新增一条关联重发子记录（`retry_from_log_id`），并在任意一次重发成功后置根行 `retry_resolved = 1`（彻底阻断并发连点超 3 次与已成功条目重复重发，同时保留 100% 不可变历史审计轨迹）。
  3. **低峰 ANSI 两步物理清理**：内建每日 `03:45` 调度任务（与 `ext-open-platform` `03:30` 及 `ext-job-local` 错峰），通过 Redis 分布式锁单点执行两步法分批删除超期 `log-retention-days`（默认 `30` 天）的历史发送台账（每批 `1000` 条、单轮上限 `500` 批）。

### 2.5 轻量编程式 SPI（`MessageSendService`）、受权内部联系解析与双轨模板编辑器

- **决策**：
  1. **`ateng-solid-common` 下沉极简 `MessageSendService` SPI**：在 `io.github.atengk.solid.common.spi.message` 定义纯 POJO `Serializable` 接口 `MessageSendService`（提供同步 `send`、异步 `sendAsync` 与事务提交后 `sendAfterCommit` 三方法）及由 `MessageCommonAutoConfiguration` 默认兜底注册的 `NoopMessageSendService`。未提前拆建 `-api` 跨服模块，在保持 `requiresExtensions: []` 下使同进程内核与二开模块仅弱依赖 `common` 即可编程式发信、裁剪即静默跳过；`ext-auth-otp` 与 `ext-notice` 继续完全独立运转，互零侵入。
  2. **后端受权解析 `RemoteUserService#listContactAddresses` vs 前端零 PII 选人**：在 `ateng-solid-system-api` 新增 `RemoteUserService#listContactAddresses(Long tenantId, List<Long> userIds)`（`cloud-system` 1:1 补齐 Dubbo Facade），强制校验租户过滤、`deleted = 0`、`status = 0` 与单批上限 `<= 100`，且返回 DTO 屏蔽 `toString()`；管理台发送抽屉选人严禁调用此方法，统一复用既有 `RemoteRecipientService#listActiveUserOptions`（零联系字段）。
  3. **防注入 `${var}` 唯一权威渲染与双轨对称 UI**：前后端统一采用 `B53` `TemplateRenderUtil` 扁平 `${var}` 语法（禁 `$!{var}` 裸输出与 `.` 反射路径），保存校验抽取全部引用变量强匹配 `variable_schema_json`，权威预览 `POST /admin/ext/message/templates/preview` 允许占位示例填充与返回缺参提醒，正式发送强制 `MissingVariableStrategy.STRICT` 拒止缺参；群机器人显式 `@all` 需模板显式授权 `allow_mention_all = 1` 且管理台试发强制禁 `@all`。自研端直接消费 `U29` `<AtengTemplateEditor>`，VBen 端严守 [`ADR-0010`](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) 零 `@atengk/*` 红线在模块内 1:1 对称实现轻量变量 Chip 插入与 `<iframe sandbox="">` HTML 邮件预览。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **共享 `sms`/`mail` 装配** | 在 `ext-message` 强引 `sms`/`mail` 且维持 `auth-otp` 独占正则与 `SOLID_SMS_ENABLED` 绑定 | 单体未开 `SOLID_SMS_ENABLED` 时短信被强关；双壳共存互锁；`customize.sh --mode full` 单裁任一方即引发依赖误删或底座快照报错 |
| **渠道类型边界** | 开放 `ateng-boot-notification` 的 `Platform.GENERIC` 通用 Webhook 渠道 | 与 [`ext-open-platform`](./0017-ext-open-platform-architecture.md) 出站 Webhook（双密钥签名/租约重试/熔断/死信重放）职责重叠，引入多余安全维护面 |
| **渠道表字段结构** | 将五类渠道所有厂商/SMTP/Webhook 属性摊平为 15+ 物理列 | 表结构高度稀疏、每增一类参数均需多数据库 Flyway DDL 变更，采用公开配置 + 严格加密凭据双列 JSON 更易演进与审计隔离 |
| **平台多租户兜底** | 无条件回落平台 `tenant_id = 0` 默认渠道 | 会导致业务租户消息串发进平台内部企微/钉钉运维群泄密，且租户自建短信模板混投平台账号必遭云厂商拒收 |
| **重发与日志存储** | 原地覆写失败行 / 仅存 `receiver_masked` / 所有日志永久全量存加密正文 | 原地覆写破坏审计轨迹、仅存脱敏串无法重发、全量冗余加密载荷导致日志表膨胀；仅对非测试失败行加密存重发载荷配合根行 CAS 最均衡 |
| **外部触发抽象** | 像 `ext-auth-social` 一样拆出 `-api` 模块并新设 Dubbo 接口，或强行耦合 `ext-notice` | `ext-message` 无 `cloud-auth` 跨壳切分需求，下沉极简 POJO SPI 至 `common` 即可满足同进程编程发信零依赖降级，且避免破坏 `ext-notice` 零正文契约 |
| **前端模板编辑器与重发规模** | 引入 `@atengk/editor-vue`（TipTap+Docx）/ Monaco，或开放按部门/角色万级扇出与自动 MQ 重试队列 | 富文本与短信/群机器人有限体裁错配且体积臃肿、违反 VBen 禁 `@atengk/*`；万级营销扇出与重型 MQ 队列超出后台企业触达边界 |

---

## 4. 关联后果与约束

1. **对共享内核、系统契约与既有 `ext-auth-otp`**：`ateng-solid-common` 新增 `io.github.atengk.solid.common.spi.message.*` 与 `MessageCommonAutoConfiguration`（裁剪即静默 `SKIPPED`）；`ateng-solid-system-api` 与 `cloud-system` 新增 `RemoteUserService#listContactAddresses`（仅服务端调用）；`ext-auth-otp` 解除对 `ateng-boot-{sms,mail}` 的独占依赖与 YAML 硬编码开关并新增 `ExtAuthOtpEnvironmentPostProcessor`（向下 100% 兼容 `SOLID_SMS_ENABLED`），同步微调 `CloudAuthExtAuthOtpIntegrationTest` 既有字面量配置断言。
2. **对脚手架 `customize.sh` 与底座协同**：根仓 `scripts/customize/extensions-manifest.mjs` 的 `SHARED_FOUNDATION_ASSETS` 新增 `sms-mail` 共享资产条目并注册 `message` 扩展清单，确保单裁 `auth-otp`、单裁 `message` 与双裁归零三种组合均通过 `--mode full` 与 `guards.mjs` 回归。
3. **对底座联调与 `main` 发版门禁**：`Spec 8D` 消费 `ateng-boot` `B53`/`B55`/`B58~B61`（`1.2.2-SNAPSHOT`）与 `ateng-ui` `U29`（本地 Yalc），外部三底座源码维持绝对只读；`dev` 分支允许携带联调版本推进全量编码与测试，合入 `main` 与正式发版前必须待三底座正式发布并锁回正式版本号。
