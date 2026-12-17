# ateng-solid-ext-ai

AI 知识库、多模型加密托管、单表多行版本化提示词、企业助手、双层硬配额与脱敏审计可插拔扩展上下文（`extensionId = "ai"`，单轨双库 Flyway 模块 `ext_ai` 顺位 `220` 建 10 张租户隔离表及 `62000 ~ 62503` 菜单权限种子，专属错误码段 `123001 ~ 123026`）。通过 `ExtAiEnvironmentPostProcessor` 执行与 `ext-document` 对称的共享文档底座布尔 OR 推导、最高优先级永久锁死 `SpringEL = false` 与 `ateng.boot.milvus.langchain4j.enabled = false`；现已落地全栈能力与 `SolidAiService` SPI 实现。

## Language

- **AI 服务口 (AI Service SPI)**：定义于 `ateng-solid-common` 的纯 Java 抽象对话、知识检索与提示词渲染边界（含缺省 `NoopSolidAiService` 空实现），由 `SolidAiServiceImpl` 在启用态接管实现，遵循工作租户隔离、调用人可见性交集校验及 `allow-platform-model-fallback` 平台模型回落开关。
  _Avoid_：在核心模块或其他扩展中直接依赖 `ateng-boot-ai`、`ateng-boot-milvus` 或跨模块注入 `ext-ai` 内部服务。

- **平台只读共享模型 (Platform Shared AI Model)**：由平台默认零租户非观察态（`ownerTenantId == 0 && workTenantId == 0`）托管并显式标记 `platform_shared = 1` 向全平台租户只读开放的模型配置资产；业务租户仅能按只读消费，严禁编辑、删停、探活或克隆导出加密凭据（违者返回 `123005`）。
  _Avoid_：将平台模型明文或密文密钥克隆到业务租户表、允许观察态设共享或直接回传 `apiKey` / `customHeaders` 明文。

- **版本化提示词 (Versioned Prompt)**：在单表 `ext_ai_prompt` 内按同一 `(tenant_id, prompt_code)` 递增 `version_no` 托管多行 `DRAFT` / `CANARY` / `PROD` 记录的提示词资产；同编码通过 `FOR UPDATE` 行锁保证至多唯一一行 `PROD`，支持一键切流与历史回滚、`DRAFT` 物理删除防碰撞、平台模板一键克隆至本租户及被启用助手引用删空保护（`123010`）。
  _Avoid_：原地覆盖已发布 `PROD` 正文或用逻辑删除清理草稿行导致同版本唯一索引碰撞。

- **双模有界 RAG 知识库 (Dual-Mode Bounded RAG Knowledge Base)**：绝对租户隔离且严禁跨租户 `platform_shared`，支持 `ALL_TENANT` / `SPECIFIED_DEPT_ROLE` / `PRIVATE` 三档可见性；创建时锁定 `retrieval_mode`（`HYBRID` / `BM25_ONLY`）及嵌入模型维度快照（换模必须通过 `index_version + 1` 异步重建并在完成后原子切换）。默认 `db` 模式持久切片与小端 `float32[]` 向量至 `ext_ai_kb_chunk` 并通过 `DbBoundedVectorIndexCache` 懒加载；可选 `milvus` 模式默认开启 `tenant_id` 分区键；支持异构多库按模型分组向量化 + RRF 融合 + 重排。
  _Avoid_：允许知识库设 `platform_shared`、全表无界加载全部租户切片引发 OOM、跳过重建流程就地修改维度模型或在未重算向量时返回陈旧命中。

- **三模文档摄取与 5 分钟租约自愈 (Three-Mode Upload & Lease-Bounded Ingestion)**：复刻 `PRESIGNED_SINGLE` / `PRESIGNED_MULTIPART` / `SERVER_PROXY` 上传协议，严检 20MB 上限、8KB 魔数、OOXML Zip 炸弹与同库 SHA-256 防重（`123013`），严格区分 24h 孤儿暂存前缀 `ext-ai/tmp/`（保留真实小写扩展名）与永久归档前缀 `ext-ai/kb/`；显式禁用视觉多模态转述与自动死循环重试。
  _Avoid_：使用 `.tmp` 伪扩展名绕过 MIME 规则、将 `ext-ai/kb/` 纳入定时清理、或针对超时/失败文档做后台无限重试。

- **只写掩码凭据与 SSRF 双检 (Write-Only Masked Credential & Dual SSRF Guard)**：写入/更新模型时对密钥与附加请求头采用 `StrictEncryptTypeHandler` 加密持久化，保存期与运行期均经 `AiEndpointSsrfGuard` 拦截私网、回环、云元数据与未授权内网地址（`123004`），探活仅面向已落库模型 ID 且强限 `10` 秒超时，并回收旧模型 `OkHttpClient` 连接池。
  _Avoid_：开放传入任意未保存 URL 的裸探活接口、在操作日志 `sys_oper_log` 留下 `apiKey`/`customHeaders` 明文或保留陈旧连接池。

- **企业助手与强隐私会话 (Enterprise Assistant & Strict Private Session)**：单租户首访自动懒初始化内置通用助手（`built_in = 1`, `assistant_code = "default"`，防删改编码 `123018`）；助手写侧强制检验绑定知识库可见性且严禁非 `PRIVATE` 助手绑定 `PRIVATE` 知识库（`123017`）；个人会话与消息绝对锁定 `(tenant_id, user_id)`，拒绝任何他人读写与跨租户观察态发起对话（`123019`）。
  _Avoid_：把观察态放进个人聊天会话、在助手绑定层放过私有知识库外泄或对内置助手开放删除入口。

- **命名 SSE 与跨节点物理取消 (Named SSE & Cross-Node Stream Cancellation)**：`/admin/ext/ai/chat/stream` 首帧输出 `event: meta` 及响应头 `X-Ai-Stream-Id`/`X-Ai-Session-Id`/`X-Accel-Buffering: no`，按需输出 `rag_retrieved` / `reasoning` / `text` / `citation`（摘录 `<= 300` 字） / `guardrail_replaced` / `done`（`"[DONE]"`）；纯库组装上下文受轮数与 Token 预算约束；支持末尾 `regenerateMessageId` 替换重生成及基于流归属校验（`123020`）+ Redis Pub/Sub 的跨节点物理断流并落库 `CANCELLED`。
  _Avoid_：使用 `Flux<String>` 匿名块混合输出或允许任意账号猜解 `streamId` 中止他人生成任务。

- **双层硬配额与永久脱敏审计 (Dual-Layer Quota & Immutable Masked Audit)**：基于无软删物理表 `ext_ai_quota_policy` 实现 `USER_OVERRIDE` 优先于 `TENANT_DEFAULT`（`NULL` 不限、`0` 禁止、`> 0` 硬限；精确触发 `123021~123024`），物理删除即刻恢复默认基线；`ext_ai_audit_log` 写入前强制经 `AiPiiMasker` 脱敏并截断 `<= 256` 字，仅只读开放并受凌晨 `04:00` 加锁定时任务（分批清理过时审计 + `ext-ai/tmp/` 孤儿清理）与 `UserDeletedEvent` 联动策略守护（离职删会话、私有助手与私有库而永久保留审计流水）。
  _Avoid_：在审计库留存未脱敏密文明文、把 `UserDeletedEvent` 波及审计流水表、或将永久归档目录 `ext-ai/kb/` 误纳入定期清除范围。

## Boundaries

- **向内允许依赖**：`ateng-solid-common`、`ateng-solid-system-api`（纯契约）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken`、`ateng-boot-flyway`、`ateng-boot-storage`、`ateng-boot-document`、`ateng-boot-excel`、`ateng-boot-ai`、`ateng-boot-milvus` 及可选 `ateng-boot-redis`。
- **绝对禁止依赖**：`ateng-solid-system` 实现、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任何 sibling `ext-*` 模块（`requiresExtensions: []`）、`@Autowired`/`@Resource` 字段注入、`@Value`/`@RefreshScope` 与 `@Anonymous` 端点；非 `controller` 包禁止依赖 `jakarta.servlet..` 与 `LoginHelper`/`StpUtil`。
- **双态与生产红线**：同源挂入 `bootstrap` 与 `cloud-system`，绝不挂入 `cloud-auth`；`ext-ai` 关闭态零装配、零建表、零菜单、零巡检定时；`prod` 启用态强校验主加密密钥、分布式 `StringRedisTemplate`、Milvus 显式地址及白名单非通配无云元数据红线。
