# Context Map: ateng-solid-server

`ateng-solid-server` 采用面向 `ateng-cloud` 长期同源共存的多上下文（Multi-Context）双装配架构：单体壳与 [`Spec 5`](./docs/specs/spec5-cloud-coexistence-blueprint.md) 微服务启动壳群基于同一份核心代码同源并存。本映射表作为全仓库限界上下文边界与模块依赖流向的**唯一权威入口**。

---

## Contexts

- **[Common 公共基础底座](./ateng-solid-common/CONTEXT.md)**（`ateng-solid-common`）：全局常量、公共错误码（`100000~100999` 及跨壳共享 `101005`）、基础通用枚举（`IBaseEnum`）、上下文辅助工具与领域事件端口，零业务逻辑与持久层依赖。
- **[System API 系统域契约层](./ateng-solid-system-api/CONTEXT.md)**（`ateng-solid-system-api`）：系统管理域对外纯 Java 契约接口（`RemoteUserService`、`RemoteTenantService` 含 `listAvailableTenants`、`RemotePermissionService`、`RemoteAuditLogService`、`RemoteExtensionService`、`RemoteRecipientService`），跨模块 DTO/Command 与系统域错误码（`102000~102999`）；严禁引入 Web/MyBatis/Entity/RPC 注解。
- **[Security 共享安全护栏](./ateng-solid-security/CONTEXT.md)**（`ateng-solid-security`）：跨启动壳共用的零持久层 MVC 运行时安全装配上下文，单源承载权限回源加载器、多端租户请求头校验器（含 `/app/**` 匿名租户放行与超管切租户）、`/admin/**` + `/app/**` 租户运行时可用性守卫与 `@OperateLog` 跨壳审计桥接；仅由 MVC 启动壳引入。
- **[System 系统管理域](./ateng-solid-system/CONTEXT.md)**（`ateng-solid-system`）：租户与套餐、用户、角色、菜单、部门、岗位、动态字典、系统参数、枚举管控与登录/操作日志的完整后端实现，挂载 `/admin/system/**` 接口、持有 `db/migration/system/` 迁移脚本并实现 `system-api` 全部 17 个契约方法。
- **[Auth 认证与会话中心](./ateng-solid-auth/CONTEXT.md)**（`ateng-solid-auth`）：管理端认证登录、图形验证码、防爆破锁定、密码校验、个人中心与在线会话强退（`/admin/auth/**`、`loginType="admin"`、`satoken-admin`），错误码段 `101000~101999`；只消费 `system-api` 与 `common`。
- **[Ext File 文件与附件中心](./ateng-solid-ext-file/CONTEXT.md)**（`ateng-solid-ext-file`）：Wave 1 标杆可插拔业务扩展（`/admin/ext/file/**`、错误码段 `110000~110999`、独立 Flyway `ext_file` 与种子 `51000~51004`），承载不可变附件台账、三态自适应上传、四步闭环安全闸与公开直链降级；受 `ArchitectureGuardTest` 规则 18 强制仅依赖 `common` 与 `system-api`。
- **[Ext Notice 通知公告中心](./ateng-solid-ext-notice/CONTEXT.md)**（`ateng-solid-ext-notice`）：Wave 1 可插拔消息扩展（`/admin/ext/notice/**`、错误码段 `111000~111999`、独立 Flyway `ext_notice` 与种子 `52000~52006`），承载公告与站内信、全员零扇出与惰性回执、双视角隔离及可选 SSE 实时推流；受 `ArchitectureGuardTest` 规则 18 强制仅依赖 `common` 与 `system-api`。
- **[Ext OpenAPI 开发期文档开关](./ateng-solid-ext-openapi/CONTEXT.md)**（`ateng-solid-ext-openapi`）：Wave 1 开发期可插拔接口文档扩展（零数据表、零种子、零错误码段），承载多环境开关联动、`prod` 三重物理熔断、`satoken-admin` 安全方案与非空三分组收敛，并仅在单体非生产态向前端暴露同源内嵌方案 B1 能力标记；受 `ArchitectureGuardTest` 规则 16 / 18 守护。
- **[Ext Auth OTP 验证码登录扩展](./ateng-solid-ext-auth-otp/CONTEXT.md)**（`ateng-solid-ext-auth-otp`）：Wave 2 短信与邮箱双通道验证码登录扩展（`/admin/ext/auth-otp/**`、错误码段 `112000~112999`、零数据表与零菜单种子），承载三维隔离验证码存储、静默防枚举与双层发信熔断；单体挂 `bootstrap`、Cloud 挂 `cloud-auth`，受 `ArchitectureGuardTest` 规则 18 与 `CloudAuthArchitectureGuardTest` 守护。
- **[Ext Auth Social 社交登录纯契约](./ateng-solid-ext-auth-social-api/CONTEXT.md)**（`ateng-solid-ext-auth-social-api`）：Wave 2 第三方 OAuth2/OIDC 社交登录纯契约模块（错误码段 `113000~113999`，零实现、零 Spring Web/MyBatis/Flyway 依赖），定义 `RemoteSocialBindingService` 3 项 `ownerTenantId` 显式作用域契约、`SocialBindingDTO` 与 `BindSocialAccountCommand`/`TouchSocialLoginCommand`，供认证切片与存储切片对称消费实现。
- **[Ext Auth Social 认证切片](./ateng-solid-ext-auth-social-auth/CONTEXT.md)**（`ateng-solid-ext-auth-social-auth`）：Wave 2 第三方社交登录认证与首次绑定编排扩展（`/admin/ext/auth-social/{authorize,callback}`、零数据表/Flyway），承载 7 平台标准化身份规整（`SocialIdentityNormalizer`）、`SocialTicketStore` 一次性票据、`grantType="social"` 免密签发、登录后即时绑定钩子 `SocialBindPostAuthenticateHook` 及 `prod` 6 项启动 Fail-Fast 守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-auth`，受 `ArchitectureGuardTest` 与 `CloudAuthArchitectureGuardTest` 守护。
- **[Ext Auth Social 存储与个人绑定](./ateng-solid-ext-auth-social-storage/CONTEXT.md)**（`ateng-solid-ext-auth-social-storage`）：Wave 2 社交绑定持久化与个人中心管理扩展（`/admin/ext/auth-social/bindings/**`、独立 Flyway `ext_auth_social` `order=130`、`ext_user_social` 物理行隔离 `owner_tenant_id`），承载已登录用户绑定查询/解绑、`RemoteSocialBindingService` 存储实现与 `UserDeletedEvent` 级联物理删绑；单体挂 `bootstrap`、Cloud 挂 `cloud-system` 并暴露无状态 `@DubboService` 门面，仅依赖 `common`、`system-api` 与 `ext-auth-social-api`。
- **[Ext Job Local 轻量定时任务管理](./ateng-solid-ext-job-local/CONTEXT.md)**（`ateng-solid-ext-job-local`）：Wave 2 平台级轻量定时任务与执行日志管理扩展（`/admin/ext/job-local/**`、错误码段 `114000~114999`、独立 Flyway `ext_job_local` 与平台专属种子 `53000~53006` `platform_only=1`），承载 `@LocalJob` 静态纳管、`SolidLocalJobHandler` 白名单动态任务、异步微批日志与集群单调快照及 ANSI 两步日志清理；单体挂 `bootstrap`、Cloud 挂 `cloud-system` 且网关配 `solid-ext-job-local` 零匿名独立路由，受 `ArchitectureGuardTest` 规则 18 强制仅依赖 `common` 与 `system-api`。
- **[Ext Auth MFA 多因素认证纯契约](./ateng-solid-ext-auth-mfa-api/CONTEXT.md)**（`ateng-solid-ext-auth-mfa-api`）：承载 `ext-auth-mfa` 扩展跨进程边界契约（`RemoteMfaCredentialService`、`115000~115999` 错误码、`MfaEnforcePolicy`、`SolidExtAuthMfaProperties` 与 `ExtAuthMfaEnvironmentPostProcessor`）。
- **[Ext Auth MFA 认证切片](./ateng-solid-ext-auth-mfa-auth/CONTEXT.md)**（`ateng-solid-ext-auth-mfa-auth`）：无库多因素认证协议切片，负责挑战评估（`MfaAuthChallengeEvaluator`）、互斥 `VERIFY` / `SETUP` 状态机、二阶段 `mfa` 授权策略、匿名限流首绑初始化（`/admin/ext/auth-mfa/setup/init`）与登录前扩展元数据描述符（`auth-mfa`）。
- **[Ext Auth MFA 存储与自助/管理台](./ateng-solid-ext-auth-mfa-storage/CONTEXT.md)**（`ateng-solid-ext-auth-mfa-storage`）：承载加密 `ext_user_mfa` 与 `ext_user_mfa_recovery` 持久化（Flyway 顺位 `140` + 菜单 `54000~54002`）、同时间步防重放与就地核验 RPC、个人中心/管理台治理及删人事件清除。
- **[Ext Open Platform 开放平台与出站 Webhook](./ateng-solid-ext-open-platform/CONTEXT.md)**（`ateng-solid-ext-open-platform`）：Wave 3 双向开放集成扩展（入站 `/open/**` + 管理台 `/admin/ext/open-platform/**`、错误码段 `116000~116999`、独立 Flyway `ext_open_platform` 顺位 `150` 与 4 表 + 种子 `55000~55007`），承载路径级 Fail-Closed HMAC 验签与 `@OpenPlatformScope` 授权、双密钥平滑轮换与 Redis Pub/Sub 集群热驱逐、基于 `ateng-boot-webhook` 的全链路 SSRF 防护与 DNS Pinning 投递、事务 `afterCommit` 事件驱动、15 秒租约 CAS 退避重试、熔断静默计数/手动复位与不可变死信重放，以及 `prod` 4 项安全基线 Fail-Fast 守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-system` 且网关配 `solid-ext-open-platform-{admin,ingress}` 与 `/open/**` 匿名清洗通道，与 `ext-openapi` 彻底隔离。
- **[Ext Screen 实时数据大屏中心](./ateng-solid-ext-screen/CONTEXT.md)**（`ateng-solid-ext-screen`）：Wave 3 可视化大屏与受控免登投屏扩展（`/admin/ext/screen/**`、`/public/ext/screen/**`、`ws` 双端点 `/admin/ext/screen/ws` & `/public/ext/screen/ws`，错误码段 `117000~117999`、独立 Flyway `ext_screen` 顺位 `160` 与物理双列隔离双表 + 种子 `56000~56007`），承载 `ScreenSchema v1` 强校验、白名单指标注册与 4 项零副作用演示指标、受控免登录两步解锁投屏、`share:{shareId}` 跨集群即时踢断（4002）、屏幕群组 Fail-Closed 鉴权、`1s` 无人零空转去重单点采样与 `prod` Redis/Redisson Fail-Fast 守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-system` 且网关配 `solid-ext-screen-{ws,public}` 与 `solid-ext-screen` 三路由，与 `ext-notice` 共享 `ateng-boot-realtime` 底座。
- **[Ext Message 多通道消息中心](./ateng-solid-ext-message/CONTEXT.md)**（`ateng-solid-ext-message`）：Wave 3 外部触达模板与台账中心扩展（`/admin/ext/message/**`，错误码段 `118000~118999`、独立 Flyway `ext_message` 顺位 `170` 与三表 + 种子 `57000~57005`），收敛企微/钉钉/飞书/SMS/EMAIL 五类通道、双列密文与留空编辑、扁平 `${var}` 权威预览、零 PII 在职选人与 `platform_shared` 仅限 SMS/EMAIL 受控兜底、及基于根行 CAS 的不可变人工重发闭环；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-message`），与 `ext-auth-otp` 协同共享 `ateng-boot-{sms,mail}` 底座。
- **[Ext Task Center 异步任务中心](./ateng-solid-ext-task-center/CONTEXT.md)**（`ateng-solid-ext-task-center`）：Wave 3 P1 通用异步导入导出与长耗时任务中心扩展（`/admin/ext/task-center/**`，错误码段 `119001~119018`、独立 Flyway `ext_task_center` 顺位 `180` 与 `ext_async_task` 单表 + 种子 `58000~58002`），承载 `PRESIGNED_SINGLE`/`PRESIGNED_MULTIPART`/`SERVER_PROXY` 三模自适应上传与提交一步消费安全闸、Java 虚拟线程受管执行引擎（开跑前零密文安全复核、`[B65]` 超管透传、5 分钟分布式租约与 60 秒续租、跨实例 Redis Pub/Sub 取消及两类孤儿自愈）、双层视角隔离（`/my/**` 自服务 + `/manage/**` 只读治理禁下载重跑）、`StrictEncrypt` 参数加密、只读不可变重跑、每日低峰三级清理（含 `[B67]` 前缀清扫）及 `prod` 启动 Fail-Fast 防线；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-task-center` 与 `solid-storage-local` `60s` 响应超时）。
- **[Ext Audit Diff 数据变更审计](./ateng-solid-ext-audit-diff/CONTEXT.md)**（`ateng-solid-ext-audit-diff`）：Wave 3 P1 字段级前后数据变更 Diff 审计扩展（只读 `/admin/ext/audit-diff/**`，错误码段 `121001~121006`、独立双库 Flyway `ext_audit_diff` 顺位 `200` 与 `ext_audit_diff` 只读单表 + 种子 `60000~60001`），基于 `ateng-boot-audit-diff` 与 `common/spi/audit`（`AuditDiffService`/`NoopAuditDiffService`）实现单开关自动装配联动（`ExtAuditDiffEnvironmentPostProcessor`）、8 大治理域（10 项 `bizType`）事务提交后异步直落与三道永久不可逆安全防线（`@AuditDiffField` / `SysConfigDiffFieldRedactor` / `AuditDiffItemAssembler` 对 PII `MASKED`、改密 `***[ENCRYPTED_CHANGED]`、敏感配置 `***[PROTECTED]` 遮罩）、重名菜单上下文译文、个人中心 `ownerTenantId=0` 观察隔离、每日 `03:50` 分布式锁分批清理与 `prod` 按需 Fail-Fast 守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-audit-diff`）。
- **[Ext Workflow 纯契约](./ateng-solid-ext-workflow-api/CONTEXT.md)**（`ateng-solid-ext-workflow-api`）：Wave 3 P1 轻量审批工作流纯 Java 契约切片（错误码段 `120001~120025`，零 Web/ORM/Flyway/Dubbo 侵入），定义 `RemoteWorkflowService`、`WorkflowRemoteStartCommand`、普通 `Long` 视图 DTO、`WorkflowStatusChangedEvent`、`SolidWorkflowServiceTaskHandler`、`WorkflowCategoryEnum`（`workflowCategory`）、`SolidExtWorkflowProperties` 与单开关联动环境处理器 `ExtWorkflowEnvironmentPostProcessor`。
- **[Ext Workflow 轻量审批工作流](./ateng-solid-ext-workflow/CONTEXT.md)**（`ateng-solid-ext-workflow`）：Wave 3 P1 轻量审批工作流业务与安全内核扩展（单轨双库 Flyway `ext_workflow` 顺位 `190` 建 7 张 `ext_wf_*` 引擎物理表与第 8 表 `ext_wf_attachment` + `59000~59401` 菜单权限种子；零 `ext-file` 耦合三模安全附件与 `DRAFT->BOUND` CAS 防嫁接、全 7 类选人守卫、节点动作与发起范围策略、14+3 规范表单发布强校验、4 视角 `HIDDEN` 读侧仲裁、内置 `workflow_amount_risk_tag` 与 2 套只读预设模板及 `prod` 启动 Fail-Fast 守卫），仅消费 `common`、`system-api` 与 `ext-workflow-api`。
- **[Ext Pay 统一商业支付中心](./ateng-solid-ext-pay/CONTEXT.md)**（`ateng-solid-ext-pay`）：Wave 3 P2 多租户统一商业支付与三源对账中心扩展（`/admin/ext/pay/**` 27 端点 + `@Anonymous` `/public/ext/pay/notify/{channel}/{notifyToken}` 防伪单入口原生应答、错误码段 `126001~126022`、单轨双库 Flyway `ext_pay` 顺位 `250` 建 6 表 + 种子 `65000~65011`），严格遵守 `extpay:t{tenantId}:{merchantCode}` 租户逻辑键隔离与零 `platform_shared` 跨租户混收、双列加密与停用保在途闭环、无长事务防重付/单订单锁防超退、`MOCK` HMAC-SHA256 离线全闭环、三源统一 `PayBillParser` 不可变对账、`prod` 四项 Fail-Fast 守卫，实现 `common/spi/pay`（`PayGatewayService`）与 `OpenWebhookEventDescriptor` 三项标准事件；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-pay-{notify,admin}` 与 `C22/C23` 匿名清洗及 `crypto/sign` 父键围栏解耦）。
- **[Ext Document 文档模板套打与 PDF 治理](./ateng-solid-ext-document/CONTEXT.md)**（`ateng-solid-ext-document`）：Wave 3 P2 多租户文档模板套打、双域视觉印章与 PDF 安全治理扩展（5 控制器 30 端点 `/admin/ext/document/**` 零匿名端点、错误码段 `124001~124022`、单轨双库 Flyway `ext_document` 顺位 `230` 建 3 表 `ext_doc_{template,seal,record}` + 种子 `63000~63012`），严格执行布尔 OR 推导与 `SpringEL` 物理锁死、OOXML Zip 炸弹防护、平台共享模板只读与一键克隆、`TENANT_PUBLIC`/`PERSONAL` 印章绝对隐私隔离与 `UserDeletedEvent` 自动回收及 `prod` 三项 Fail-Fast 守卫，向内实现 `common/spi/document`（`SolidDocumentService`）；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（共享 `ateng-boot-document` 托管于 `DOCUMENT_SHARED_DEP`）。
- **[Ext AI AI 知识库与企业助手](./ateng-solid-ext-ai/CONTEXT.md)**（`ateng-solid-ext-ai`）：Wave 3 P2 企业 AI 知识库、多模型加密托管、单表多行版本化提示词、企业助手与双层硬配额审计扩展（9 控制器 53 端点 `/admin/ext/ai/**` 零匿名端点、错误码段 `123001~123026`、单轨双库 Flyway `ext_ai` 顺位 `220` 建 10 张全携带 `tenant_id` 独占表与 `62000~62503` 菜单权限种子），严格执行与文档扩展对称的布尔 OR 推导与 `SpringEL=false` / `milvus.langchain4j.enabled=false` 锁死、`prod` 四项 Fail-Fast 守卫、只写掩码与 SSRF 双检、已存受限探活与 `OkHttpClient` 集群热驱逐、单表多行 `DRAFT`/`CANARY`/`PROD` 版本切流回滚与草稿物理删、8 事件命名 SSE 与跨节点物理取消，向内实现 `common/spi/ai`（`SolidAiService`）；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-ai-stream` `-10` `300s` `[C25]` SSE 绕过加密 + `solid-ext-ai` `60s`，共享 `ateng-boot-document` 托管于 `DOCUMENT_SHARED_DEP`）。
- **[Ext I18n 动态多语言无库运行时](./ateng-solid-ext-i18n-runtime/CONTEXT.md)**（`ateng-solid-ext-i18n-runtime`）：Wave 3 P2 企业动态多语言治理绝对无库运行时切片（零 ORM/Flyway/Dubbo/Servlet），收敛 `ExtI18nEnvironmentPostProcessor` 单开关联动、跨租户叠加作用域解析 `TenantAwareI18nScopeResolver`（`[tenantId, "0"]`）、批量零 N+1 动态翻译 `DynamicSolidI18nTranslator`、Cloud Auth 只读 redis 缓存防空哨兵投毒 `ReadOnlyRedisI18nL2CacheStore` 与 `prod` Fail-Fast 守卫；供 `bootstrap`、`ext-i18n` 与无库 `cloud-auth` 共同装配。
- **[Ext I18n 动态多语言治理](./ateng-solid-ext-i18n/CONTEXT.md)**（`ateng-solid-ext-i18n`）：Wave 3 P2 动态多语言主扩展（5 控制器 22 端点含 `@Anonymous` `/public/ext/i18n/{languages,bundle}` 强 `ETag` `304` + `[C23]` 私有协商头、错误码段 `125001~125016`、单轨双库 Flyway `ext_i18n` 顺位 `240` 建 2 张无软删物理表 `ext_i18n_{language,message}` + 种子 `64000~64528` 含 `64002 platform_only=1`、原子级 JSON/Excel 导进与 `feedbackToken` 防枚举、DB 权威 `I18nMessageLoader` 与 `afterCommit` 集群缓存失效同步）；单体挂 `bootstrap`、Cloud 挂 `cloud-system`。
- **[Ext SSO Server 纯契约](./ateng-solid-ext-sso-server-api/CONTEXT.md)**（`ateng-solid-ext-sso-server-api`）：Wave 3 P1 企业统一身份源纯契约切片（错误码段 `122001~122020`，零 Web/ORM/Dubbo/私钥依赖），定义 `RemoteSsoServerRuntimeService` 9 方法零私钥契约、`SolidExtSsoServerProperties`、`SsoRuntimeSyncEvent` 与 `ExtSsoServerEnvironmentPostProcessor`。
- **[Ext SSO Server 协议引擎](./ateng-solid-ext-sso-server-auth/CONTEXT.md)**（`ateng-solid-ext-sso-server-auth`）：绝对无库、零 ORM、零私钥的 OAuth 2.0 / OIDC 1.0 Core 协议切片，挂载 7 个标准 RFC/OIDC 端点与 `/admin/ext/sso-server/authorize/{inspect,confirm}` 两阶段同意桥接、方案 A 声明裁剪、运行期 Fail-Closed 复核、登出联动、Pub/Sub 热同步与单体路径级动态 CORS；单体挂 `bootstrap`、Cloud 挂 `cloud-auth`（网关 4 路由 + `anonymous-only-paths` + `C21` 动态 CORS）。
- **[Ext SSO Server 存储与治理台](./ateng-solid-ext-sso-server-storage/CONTEXT.md)**（`ateng-solid-ext-sso-server-storage`）：持独立双库 Flyway `ext_sso_server`（顺位 `210`）与三表（`ext_sso_client`、`ext_sso_jwk_key`、`ext_sso_user_consent` + 种子 `61000~61007`），托管 RSA-2048 JWK（`StrictEncrypt` 私钥零外泄）、主副双密钥宽限轮换、Redis CORS Set 投影、治理台与个人自助撤权接口；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（暴露 `RemoteSsoServerRuntimeDubboFacade`）。
- **[Ext Member 纯契约](./ateng-solid-ext-member-api/CONTEXT.md)**（`ateng-solid-ext-member-api`）：第三阶段 `Spec 11A` C 端会员底座零密钥纯 Java 契约切片（错误码段 `127001~127023`，零 Web/ORM/Redis/Flyway/Dubbo/Servlet/`wechat-mp` 依赖），定义 `RemoteMemberAuthService`（5 方法）、`RemoteMemberService`（4 只读方法）、4 项 Command、4 项零密钥 DTO、`MemberSmsOtpStore` 抽象、`SolidExtMemberProperties` 与联动压制 `ateng.boot.wechat.mp.enabled` 及三方 `sms-mail` 对称推导的 `ExtMemberEnvironmentPostProcessor`。
- **[Ext Member 无库认证切片](./ateng-solid-ext-member-auth/CONTEXT.md)**（`ateng-solid-ext-member-auth`）：绝对无库、零 ORM、零微信密钥的 C 端认证切片（`/app/auth/**` 7 端点含 6 项 `@Anonymous` 与需登录 `/logout`），承载 `satoken-app` 独立长会话（默认 `7d`/`-1s`）、短信验证码防刷与 Fail-Closed Lua 状态机、`ExtMemberAuthProdFailFastGuard`；单体挂 `bootstrap`、Cloud 挂 `cloud-auth`（`ExtMemberDubboReferenceConfiguration`）。
- **[Ext Member 存储与治理切片](./ateng-solid-ext-member-storage/CONTEXT.md)**（`ateng-solid-ext-member-storage`）：持库与微信托管切片（`/app/member/**` 5 端点 + `/admin/ext/member/**` 14 端点，双库 Flyway `ext_member` 顺位 `260` 建 3 表 `ext_member_{user,identity,client}` 与 `66000~66205` 种子），唯一注册 `SolidExtensionDescriptor(id="member", isTenantPackageGated=true)`，承载 `DbWechatMpConfigProvider` 动态配置托管与热驱逐、独立/平台聚合租户路由、独立头像守卫与只读 Redis 短信核销；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（双 `@DubboService` 门面）。
- **[Ext Mall 精简示范精品商城](./ateng-solid-ext-mall/CONTEXT.md)**（`ateng-solid-ext-mall`）：第三阶段 `Spec 11B` 可独立裁剪精简示范商城单模块（错误码段 `128001~128034`，双库 Flyway `ext_mall` 顺位 `270` 建 9 表与 `67000~67504` 种子，注册 `SolidExtensionDescriptor(id="mall", isTenantPackageGated=true)` 与 `ExtMallStartupAndProdGuard` 前置 `ext-member` 及 `prod` 三项熔断），仅向内依赖 `common`、`system-api` 与 `ext-member-api`，经 `PayGatewayService` SPI 与支付领域事件弱耦合 `ext-pay`。
- **[Ext Desktop 跨平台桌面端发版与终端治理](./ateng-solid-ext-desktop/CONTEXT.md)**（`ateng-solid-ext-desktop`）：第五阶段 `Spec 13B` 桌面端官方扩展单模块（错误码段 `129001~129013`，双库 Flyway `ext_desktop` 顺位 `280` 建 2 表 `ext_desktop_{release,device}` 与 `68000~68204` 12 条菜单种子，`isTenantPackageGated=false`），承载平台全局 SemVer 2.0 发版、Tauri v2 签名更新清单（`204`/裸 JSON）与 `/policy` 三态策略、`(tenant_id, user_id, device_id)` 四态终端台账、防伪设备密钥动作前缀 HMAC-SHA256 匿名穿透擦除回执、`UserDeletedEvent` 离职自动转 `WIPE_PENDING` 及 `prod` 守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-desktop-{public,}` 双路由与三处公开排除）。
- **[Ext Workspace 个人效率工作空间与全局检索](./ateng-solid-ext-workspace/CONTEXT.md)**（`ateng-solid-ext-workspace`）：第五阶段 `Spec 13B` 个人工作空间与聚合检索单模块（错误码段 `130001~130008`，双库 Flyway `ext_workspace` 顺位 `290` 建 3+1 表 `ext_ws_{note,todo,snippet,sync_cursor}`，零 `sys_menu` 种子预留 `69000~69999`，`isTenantPackageGated=false`），承载强锁定 `ownerTenantId` 的 Local-First 双向增量同步（`client_uid` 幂等、单调游标、自定义 SQL 墓碑拉取、便签乐观锁冲突副本 vs 待办/片段 LWW 墓碑优先）、`UserDeletedEvent` 四表物理清理、脱敏同事通讯录以及增补 `COLLEAGUE` 的 6 源虚拟线程 `1500ms` 降级全局检索；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-workspace` 强制鉴权单路由）。
- **[Ext Job 分布式任务调度扩展](./ateng-solid-ext-job/CONTEXT.md)**（`ateng-solid-ext-job`）：官方第 24 项基于 `ateng-job v1.0.0` 的双模式分布式任务调度中心单模块（`/admin/ext/job/**`，错误码段 `132000~132999`，双库 Flyway `ext_job` 顺位 `310` 仅写菜单种子 `71000~71006`、`platform_only=0`、`isTenantPackageGated=true`），与既有 `ext-job-local` 长期并存；通过 `ateng.solid.ext.job.mode` 原生互斥切换 `embedded`（默认，复用宿主库 + `ExtJobEmbeddedSecurityBridge` 直挂单 Jar 控制台零反代）与 `remote`（外接独立 `ateng-job-server` + 零库远程 Pull 执行器/HMAC + 同源受权控制台 BFF 反代与 SSE 30m 零缓冲），统一承载二维 `TenantScope × WorkerGroup` 硬隔离、六项权限映射与双模式 `prod` 启动守卫；单体挂 `bootstrap`、Cloud 挂 `cloud-system`（网关 `solid-ext-job-stream` `-10` `1800s` + `solid-ext-job` `60s`）。
- **[Bootstrap 单体装配中心](./ateng-solid-bootstrap/CONTEXT.md)**（`ateng-solid-bootstrap`）：单体聚合主启动宿主、五档配置文件（`application*.yml`）、本地事件桥接及 43 条共享核 ArchUnit 架构守卫集成点（含规则 33~35 `ext-member`、规则 36~38 `ext-mall`、规则 39~40 `common/spi/search` 与公开文件外链，以及规则 41~43 `ext-desktop`/`ext-workspace` 跨扩展零耦合、非 Web 核心包零 Servlet 与公开/管理路径 `@Anonymous` 铁律），与同仓 `ateng-solid-cloud/*` 微服务启动壳长期并存。
- **[Cloud 微服务启动壳群](./ateng-solid-cloud/CONTEXT.md)**（`ateng-solid-cloud/{gateway,auth,system}`）：基于 `ateng-cloud` 极简三件套（`gateway` + `nacos` + `dubbo`）的分布式启动壳群，仅承载边缘网关鉴权/路由、薄 `@DubboService` 门面（`autowireCandidate=false`）、跨服异步审计桥接、3 套壳边界 ArchUnit 守卫、`dubbo.application.register-mode: interface` 多协议注册隔离与停机/双端口隐身装配。

---

## Relationships

```mermaid
flowchart TD
    BOOT["ateng-solid-bootstrap<br/>(单体 MVC · 28100/29100)"]
    GW["ateng-solid-cloud-gateway<br/>(WebFlux 网关 · 28100/29100)"]
    CAUTH["ateng-solid-cloud-auth<br/>(MVC 认证壳 · 28101/29101)"]
    CSYS["ateng-solid-cloud-system<br/>(MVC 系统壳 · 28102/29102)"]

    AUTH["ateng-solid-auth<br/>(/admin/auth/** · 101xxx)"]
    EXT_FILE["ateng-solid-ext-file<br/>(/admin/ext/file/** · 110xxx)"]
    EXT_NOTICE["ateng-solid-ext-notice<br/>(/admin/ext/notice/** · 111xxx)"]
    EXT_OPENAPI["ateng-solid-ext-openapi<br/>(零库零表 · B1 同源文档 · prod 熔断)"]
    EXT_OTP["ateng-solid-ext-auth-otp<br/>(/admin/ext/auth-otp/** · 112xxx · 零库表)"]
    EXT_SOCIAL_API["ateng-solid-ext-auth-social-api<br/>(RemoteSocialBindingService · 113xxx · 纯契约)"]
    EXT_SOCIAL_AUTH["ateng-solid-ext-auth-social-auth<br/>(/authorize & /callback · 无库)"]
    EXT_SOCIAL_STORAGE["ateng-solid-ext-auth-social-storage<br/>(/bindings/** · ext_user_social)"]
    EXT_JOB_LOCAL["ateng-solid-ext-job-local<br/>(/admin/ext/job-local/** · 114xxx · 平台专属)"]
    EXT_MFA_API["ateng-solid-ext-auth-mfa-api<br/>(纯契约/属性 · 115xxx)"]
    EXT_MFA_AUTH["ateng-solid-ext-auth-mfa-auth<br/>(/setup/init & mfa grant · 无库)"]
    EXT_MFA_STORAGE["ateng-solid-ext-auth-mfa-storage<br/>(/personal/** & /admin/** · ext_user_mfa)"]
    EXT_OPEN_PLATFORM["ateng-solid-ext-open-platform<br/>(/open/** & /admin/ext/open-platform/** · 116xxx)"]
    EXT_SCREEN["ateng-solid-ext-screen<br/>(/admin/ext/screen/** & /public/ext/screen/** · 117xxx)"]
    EXT_MESSAGE["ateng-solid-ext-message<br/>(/admin/ext/message/** · 118xxx)"]
    EXT_TASK_CENTER["ateng-solid-ext-task-center<br/>(/admin/ext/task-center/** · 119xxx)"]
    EXT_WORKFLOW_API["ateng-solid-ext-workflow-api<br/>(RemoteWorkflowService · 120xxx · 纯契约)"]
    EXT_WORKFLOW["ateng-solid-ext-workflow<br/>(ext_workflow 顺位190 · ext_wf_*)"]
    EXT_AUDIT_DIFF["ateng-solid-ext-audit-diff<br/>(/admin/ext/audit-diff/** · 121xxx)"]
    EXT_SSO_API["ateng-solid-ext-sso-server-api<br/>(RemoteSsoServerRuntimeService · 122xxx · 零私钥纯契约)"]
    EXT_SSO_AUTH["ateng-solid-ext-sso-server-auth<br/>(/.well-known/* & /oauth2/* & /authorize/* · 无库)"]
    EXT_SSO_STORAGE["ateng-solid-ext-sso-server-storage<br/>(/clients, /grants, /personal/grants, /keys · ext_sso_*)"]
    EXT_PAY["ateng-solid-ext-pay<br/>(/admin/ext/pay/** & /public/ext/pay/notify/** · 126xxx)"]
    EXT_AI["ateng-solid-ext-ai<br/>(/admin/ext/ai/** · 123xxx · ext_ai 顺位220十表)"]
    EXT_DOCUMENT["ateng-solid-ext-document<br/>(/admin/ext/document/** · 124xxx · ext_doc_*)"]
    EXT_I18N_RUNTIME["ateng-solid-ext-i18n-runtime<br/>(无库运行时 · 只读L2 · 作用域解析)"]
    EXT_I18N["ateng-solid-ext-i18n<br/>(/public&admin/ext/i18n/** · 125xxx · ext_i18n_*)"]
    EXT_MEMBER_API["ateng-solid-ext-member-api<br/>(RemoteMember*Service · 127xxx · 零密钥纯契约)"]
    EXT_MEMBER_AUTH["ateng-solid-ext-member-auth<br/>(/app/auth/** · 无库 · satoken-app)"]
    EXT_MEMBER_STORAGE["ateng-solid-ext-member-storage<br/>(/app/member & /admin/ext/member · ext_member_*)"]
    EXT_MALL["ateng-solid-ext-mall<br/>(ext_mall 顺位270九表 · 128xxx · 弱耦合支付 SPI)"]
    EXT_DESKTOP["ateng-solid-ext-desktop<br/>(ext_desktop 顺位280双表 · 129xxx · Tauri更新/远程擦除)"]
    EXT_WORKSPACE["ateng-solid-ext-workspace<br/>(ext_workspace 顺位290 3+1表 · 130xxx · 同步/6源检索)"]
    EXT_JOB["ateng-solid-ext-job (拟建)<br/>(ext_job 顺位310 零业务表 · 132xxx · 外置中心BFF+零库Worker)"]
    SYS["ateng-solid-system<br/>(/admin/system/** · sys_*)"]
    SEC["ateng-solid-security<br/>(跨壳安全护栏 · 零持久层)"]
    SYS_API["ateng-solid-system-api<br/>(Remote*Service · DTO/Command · 102xxx)"]
    COMMON["ateng-solid-common<br/>(常量 · 公共枚举 · 100xxx)"]

    BOOT --> AUTH
    BOOT --> EXT_FILE
    BOOT --> EXT_NOTICE
    BOOT --> EXT_OPENAPI
    BOOT --> EXT_OTP
    BOOT --> EXT_SOCIAL_AUTH
    BOOT --> EXT_SOCIAL_STORAGE
    BOOT --> EXT_JOB_LOCAL
    BOOT --> EXT_MFA_AUTH
    BOOT --> EXT_MFA_STORAGE
    BOOT --> EXT_OPEN_PLATFORM
    BOOT --> EXT_SCREEN
    BOOT --> EXT_MESSAGE
    BOOT --> EXT_TASK_CENTER
    BOOT --> EXT_WORKFLOW
    BOOT --> EXT_AUDIT_DIFF
    BOOT --> EXT_SSO_AUTH
    BOOT --> EXT_SSO_STORAGE
    BOOT --> EXT_PAY
    BOOT --> EXT_AI
    BOOT --> EXT_DOCUMENT
    BOOT --> EXT_I18N
    BOOT --> EXT_MEMBER_API
    BOOT --> EXT_MEMBER_AUTH
    BOOT --> EXT_MEMBER_STORAGE
    BOOT --> EXT_MALL
    BOOT --> EXT_DESKTOP
    BOOT --> EXT_WORKSPACE
    BOOT --> EXT_JOB
    BOOT --> SYS
    BOOT --> SEC

    CAUTH --> AUTH
    CAUTH --> EXT_OPENAPI
    CAUTH --> EXT_OTP
    CAUTH --> EXT_SOCIAL_AUTH
    CAUTH --> EXT_MFA_AUTH
    CAUTH --> EXT_SSO_AUTH
    CAUTH --> EXT_I18N_RUNTIME
    CAUTH --> EXT_MEMBER_AUTH
    CAUTH --> SEC
    CSYS --> EXT_FILE
    CSYS --> EXT_NOTICE
    CSYS --> EXT_OPENAPI
    CSYS --> EXT_SOCIAL_STORAGE
    CSYS --> EXT_JOB_LOCAL
    CSYS --> EXT_MFA_STORAGE
    CSYS --> EXT_OPEN_PLATFORM
    CSYS --> EXT_SCREEN
    CSYS --> EXT_MESSAGE
    CSYS --> EXT_TASK_CENTER
    CSYS --> EXT_WORKFLOW
    CSYS --> EXT_AUDIT_DIFF
    CSYS --> EXT_SSO_STORAGE
    CSYS --> EXT_PAY
    CSYS --> EXT_AI
    CSYS --> EXT_DOCUMENT
    CSYS --> EXT_I18N
    CSYS --> EXT_MEMBER_STORAGE
    CSYS --> EXT_MALL
    CSYS --> EXT_DESKTOP
    CSYS --> EXT_WORKSPACE
    CSYS --> EXT_JOB
    CSYS --> SYS
    CSYS --> SEC

    AUTH -->|仅依赖纯契约| SYS_API
    EXT_FILE -->|仅依赖纯契约| SYS_API
    EXT_NOTICE -->|仅依赖纯契约| SYS_API
    EXT_OTP -->|仅依赖纯契约| SYS_API
    EXT_SOCIAL_AUTH -->|仅依赖纯契约| SYS_API
    EXT_SOCIAL_STORAGE -->|仅依赖纯契约| SYS_API
    EXT_JOB_LOCAL -->|仅依赖纯契约| SYS_API
    EXT_MFA_STORAGE -->|仅依赖纯契约| SYS_API
    EXT_OPEN_PLATFORM -->|仅依赖纯契约| SYS_API
    EXT_SCREEN -->|仅依赖纯契约| SYS_API
    EXT_MESSAGE -->|仅依赖纯契约| SYS_API
    EXT_TASK_CENTER -->|仅依赖纯契约| SYS_API
    EXT_WORKFLOW -->|仅依赖纯契约| SYS_API
    EXT_WORKFLOW -->|消费并实现契约| EXT_WORKFLOW_API
    EXT_WORKFLOW -->|发布 WorkflowStatusChangedEvent| COMMON
    EXT_WORKFLOW_API --> COMMON
    EXT_AUDIT_DIFF -->|仅依赖纯契约| SYS_API
    EXT_SSO_AUTH -->|仅依赖纯契约| SYS_API
    EXT_SSO_STORAGE -->|仅依赖纯契约| SYS_API
    EXT_PAY -->|仅依赖纯契约| SYS_API
    EXT_PAY -->|实现 PayGatewayService SPI & OpenWebhookEventDescriptor & 发布 PaySucceeded/Refunded/ClosedEvent| COMMON
    EXT_DOCUMENT -->|仅依赖纯契约| SYS_API
    EXT_AI -->|仅依赖纯契约| SYS_API
    EXT_AI -->|实现 SolidAiService SPI & 响应 UserDeletedEvent| COMMON
    EXT_DOCUMENT -->|实现 SolidDocumentService SPI & 响应 UserDeletedEvent| COMMON
    EXT_I18N --> EXT_I18N_RUNTIME
    EXT_I18N -->|仅依赖纯契约| SYS_API
    EXT_I18N --> COMMON
    EXT_I18N_RUNTIME --> COMMON
    EXT_MEMBER_AUTH -->|消费契约| EXT_MEMBER_API
    EXT_MEMBER_AUTH -->|仅依赖纯契约| SYS_API
    EXT_MEMBER_AUTH --> COMMON
    EXT_MEMBER_STORAGE -->|实现双契约| EXT_MEMBER_API
    EXT_MEMBER_STORAGE -->|仅依赖纯契约| SYS_API
    EXT_MEMBER_STORAGE --> COMMON
    EXT_MEMBER_API --> COMMON
    EXT_MALL -->|消费纯契约| EXT_MEMBER_API
    EXT_MALL -->|仅依赖纯契约| SYS_API
    EXT_MALL -->|消费 PayGatewayService SPI 与 Pay*Event| COMMON
    EXT_DESKTOP -->|仅依赖纯契约| SYS_API
    EXT_DESKTOP -->|响应 UserDeletedEvent & AuthPostLogoutHook| COMMON
    EXT_WORKSPACE -->|仅依赖纯契约 RemoteRecipientService| SYS_API
    EXT_WORKSPACE -->|消费/注册 SolidGlobalSearchProvider SPI & 响应 UserDeletedEvent| COMMON
    EXT_JOB -->|仅依赖纯契约 RemoteTenantService / RemoteExtensionService| SYS_API
    EXT_JOB --> COMMON
    SYS -->|实现契约| SYS_API
    SEC -->|仅依赖纯契约| SYS_API
    EXT_SOCIAL_AUTH -->|消费契约| EXT_SOCIAL_API
    EXT_SOCIAL_STORAGE -->|实现契约| EXT_SOCIAL_API
    EXT_SOCIAL_STORAGE -->|响应 UserDeletedEvent| COMMON
    EXT_MFA_STORAGE -->|实现契约| EXT_MFA_API
    EXT_MFA_STORAGE -->|响应 UserDeletedEvent| COMMON
    EXT_OPEN_PLATFORM -->|响应 UserDeletedEvent & 实现 OpenWebhookEventPublisher| COMMON
    EXT_SCREEN -->|实现 ScreenMetricPublisher & 注册 SolidMetricDataProvider| COMMON
    EXT_MESSAGE -->|实现 MessageSendService SPI| COMMON
    EXT_TASK_CENTER -->|实现 SolidAsyncTaskSubmitter SPI & 响应 UserDeletedEvent| COMMON
    EXT_AUDIT_DIFF -->|实现 AuditDiffService SPI| COMMON
    EXT_SSO_AUTH -->|消费零私钥契约| EXT_SSO_API
    EXT_SSO_STORAGE -->|实现 9 方法 & JWK 私钥托管| EXT_SSO_API
    EXT_SSO_STORAGE -->|响应 UserDeletedEvent| COMMON
    EXT_MFA_AUTH -->|消费契约| EXT_MFA_API
    EXT_MFA_AUTH -->|SPI 接入认证核| AUTH
    SYS -->|发布 UserDeletedEvent & 实现 SolidAsyncTaskHandler SPI & 调用 AuditDiffService SPI| COMMON
    AUTH --> COMMON
    EXT_FILE --> COMMON
    EXT_NOTICE --> COMMON
    EXT_OPENAPI --> COMMON
    EXT_OTP --> COMMON
    EXT_SOCIAL_AUTH --> COMMON
    EXT_SOCIAL_API --> COMMON
    EXT_JOB_LOCAL --> COMMON
    EXT_MFA_API --> COMMON
    EXT_SSO_API --> COMMON
    SYS --> COMMON
    SEC --> COMMON
    SYS_API --> COMMON

    GW -.->|"HTTP /.well-known/* & /oauth2/* & /app/auth/** (C26 匿名X-Tenant-Id & 6项白名单) & /admin/{auth,ext/auth-otp,ext/auth-social/{authorize,callback},ext/auth-mfa/setup,ext/sso-server/authorize}/** + SA-SAME-TOKEN"| CAUTH
    GW -.->|"HTTP /admin/{system,ext}/** & /app/member/** (30s) & /admin/ext/member/** (30s) & /app/mall/public/** (-10 · 15s) & /app/mall/** (30s) & /admin/ext/mall/** (30s) & /public/ext/desktop/** (-10 · 15s · anonymous-only-paths + 限流 + 排除加解密验签) & /admin/ext/{desktop,workspace}/** (30s) & ext/auth-social/bindings/** (-10) & ext/auth-mfa/{personal,admin}/** (-10) & ext/task-center/** (60s) & ext/workflow/** (60s) & ext/pay/** & /public/ext/pay/notify/** (C22/C23匿名清洗与围栏解耦) & ext/ai/chat/stream (-10 · 300s · C25 SSE防缓冲透传) & ext/ai/** (60s) & ext/document/** (60s · C24栅格穿透) & /public&admin/ext/i18n/** (exclude-paths+crypto/sign排除, 非anonymous-only-paths, C22/C23透传与304跳过) & ext/audit-diff/** & /open/** & /admin/ext/screen/ws & /public/ext/screen/** (C14匿名清洗) & /storage/local/download (60s)"| CSYS
    CAUTH -.->|"Dubbo 3 Triple + 异步审计 + RemoteSocialBindingService / RemoteMfaCredentialService / RemoteSsoServerRuntimeService / RemoteMemberAuthService"| CSYS
```

### 模块边界与演进铁律
1. **单向无环流与零污染**：禁止 `auth` 依赖 `system` 或 `security`；禁止 `system` 依赖 `auth` 或 `security`；禁止 `common` 反向依赖任何上层或 `security`；禁止 `system-api` 依赖 Web/ORM/RPC 注解；禁止 `cloud-gateway` 引入 Servlet/ORM/`security`/`system`/`auth`。
2. **零跨模块 JOIN 与外键**：各服务域数据库表无物理外键，`cloud-system` 默认与单体共用 `${SOLID_DB_URL}` 数据源并通过参数化 `${SOLID_FLYWAY_TABLE:flyway_schema_history}` 兼容本地同库切换与独立分库/逻辑隔离演进。
3. **零 MQ 异步审计与门面隔离**：`auth` 登录日志与 `@OperateLog` 在单体期走 Spring 本地事件/直调，在 Cloud 壳走受管异步线程池 + `Dubbo` 异步 `RemoteAuditLogService` 幂等落库（失败仅记日志不阻断主业务）；`cloud-system` 仅允许薄 `@DubboService` 门面委托原实现。

---

## Architectural Decisions

架构演进与关键技术选型索引见 **[架构决策记录看板 (docs/adr/README.md)](./docs/adr/README.md)**。
