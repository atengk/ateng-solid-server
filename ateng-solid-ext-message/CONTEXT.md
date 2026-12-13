# ateng-solid-ext-message

多通道消息模板与触达中心可插拔扩展上下文（`extensionId = "message"`，后台管理路由 `/admin/ext/message/**`，错误码段 `118000 ~ 118999`）。同源装配至 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（微服务系统壳），与 `ext-auth-otp` 共享 `ateng-boot-{sms,mail}` 底座并独占装配 `ateng-boot-notification`，按规范顺位 `170` 维护独立迁移与 `57000 ~ 57005` 菜单权限种子。

---

## Language

**触达渠道 (Message Channel)**:
面向企业外部触达托管的五类通信出口（`WECOM`、`DINGTALK`、`FEISHU`、`SMS`、`EMAIL`），全量凭据入库加密托管并按租户与类型互斥维护唯一默认出口，与静态配置文件渠道物理隔离。
_Avoid_: 通用 Webhook 订阅、在业务通知中混用登录静态发码渠道、把站内信当作外部触达渠道

**消息模板 (Message Template)**:
承载多通道内容体裁（纯文本、Markdown、交互卡片、HTML）、扁平 `${var}` 变量声明契约及云短信厂商物理模板映射的可复用内容蓝图，编码创建后不可变。
_Avoid_: 富文本公告正文、带反射路径或裸输出脚本的模板表达式

**发送台账 (Delivery Log)**:
以单目标为粒度记录每次外部触达事实的审计台账，同批次共享批次标识，对外仅展示脱敏收件人与截断摘要，并在满足失败可重发条件时独立加密封存重发上下文。
_Avoid_: 整批多目标合写单行日志、在管理端回显收件人明文联系地址或渠道密钥

**平台共享兜底 (Platform Shared Fallback)**:
全局显式放行后，由平台默认租户（`tenant_id = 0`）针对 `SMS` / `EMAIL` 显式标记为共享的渠道与配套模板向无自有渠道租户提供的兜底发信机制；群机器人永久禁止跨租户共享，配额与发送台账始终归属发起租户。
_Avoid_: 允许群机器人跨租户兜底导致串群、将租户自建短信模板混投至平台共享短信渠道

**不可变重发 (Immutable Resend)**:
管理员针对非测试、未解决且累计重发未达 3 次的失败发送台账发起的人工补发动作，在根失败行原子抢占重发名额后新增关联子台账行，永不覆写历史失败记录。
_Avoid_: 原地修改覆盖历史失败日志、允许测试发送或已成功补发的记录再次重发

**共享短信与邮件基础设施 (Shared SMS & Mail Foundation)**:
由 `ext-auth-otp` 与 `ext-message` 共同按需消费的 `ateng-boot-{sms,mail}` 底座及其双扩展幂等布尔 OR 开关推导与脚手架 `SHARED_FOUNDATION_ASSETS` 引用计数裁剪机制，通过运行时逻辑命名空间隔离动态数据库渠道与静态配置渠道。
_Avoid_: 由单一扩展独占底座导致单裁误杀、让认证壳与系统壳共用未隔离的开关引发启动互锁

**受权内部联系解析 (Authorized Contact Resolution)**:
仅限服务端后台投递阶段消费的租户内启用用户联系地址批量解析边界，前端选人仅消费零联系字段的轻量摘要，杜绝手机号与邮箱在管理台下拉列表或日志中暴露。
_Avoid_: 在前端收件人选择接口直接下发手机号/邮箱、为消息中心开放按部门或角色的大规模群发扇出

---

## Boundaries

- **向内允许依赖**：仅依赖 `ateng-solid-common`、`ateng-solid-system-api`（`RemoteTenantService`、`RemoteRecipientService`、`RemoteUserService`）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-flyway`、`ateng-boot-satoken`、`ateng-boot-notification`，以及可选依赖 `ateng-boot-sms`（`<optional>true</optional>`）、`ateng-boot-mail`（`<optional>true</optional>`）与 `ateng-boot-redis`（`<optional>true</optional>`）。
- **绝对禁止依赖**：严禁依赖 `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-cloud-*`、Dubbo、Sentinel 及任何其他 `ateng-solid-ext-*` 扩展（严格 `requiresExtensions: []`）；严禁向 `TenantIgnoreTableProvider` 注册 `ext_message_channel`、`ext_message_template` 与 `ext_message_log`。
- **凭据与出站安全边界**：严禁混读静态 YAML 渠道、严禁向前端或日志输出渠道密钥与真实联系地址；群机器人出站严格执行官方域名白名单与 SSRF 内网地址阻断。
