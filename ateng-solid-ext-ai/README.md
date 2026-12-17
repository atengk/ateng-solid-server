# ateng-solid-ext-ai AI 知识库与企业助手模块

本模块是 `ext-ai`（AI 知识库、多模型加密托管、单表多行版本化提示词、企业助手、双层硬配额与永久脱敏审计扩展）在双态（单体 `bootstrap` 与分布式 `cloud-system`）共享业务内核下的**全功能主实现、单轨双库 Flyway 迁移（顺位 `220` 建 10 张全携带 `tenant_id` 独占表与 `62000 ~ 62503` 菜单权限种子）、9 控制器 53 端点（全 `/admin/ext/ai/**` 零匿名白名单）、`db`/`milvus` 双模有界向量检索与命名 SSE 流引擎**；并通过 [`SolidAiService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/ai/SolidAiService.java) 面向内部业务域与行业扩展开放零 Servlet / 零引擎耦合的对话、知识检索与提示词渲染契约。

---

## 0. 对外契约与能力全景速查矩阵

| 控制器 / 能力域 | 路由前缀 / 载体 | 端点数 | 核心权限 / 门控 | 设计约束与安全红线 | 实现与测试锚点 |
| :--- | :--- | :---: | :--- | :--- | :--- |
| 多模型加密托管 | [`AiModelController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiModelController.java) (`/admin/ext/ai/models`) | 8 | `ext:ai:model:{list,manage}` + `options` 复合 OR | `CHAT`/`EMBEDDING`/`RERANK` 三型纳管；`apiKey` 与 `customHeaders` `StrictEncryptTypeHandler` 加密写后只写掩码；保存/运行 SSRF 双检（`123004`）；平台模型只读共享（`123005`）；仅面向已落库模型 ID 强限 `10s` 探活 | [`AiModelService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiModelService.java) · [`AiModelProbeExecutor`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiModelProbeExecutor.java) · [`AiModelTestProbeUnitTest`](./src/test/java/io/github/atengk/solid/ext/ai/service/AiModelTestProbeUnitTest.java) |
| 版本化提示词 | [`AiPromptController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiPromptController.java) (`/admin/ext/ai/prompts`) | 8 | `ext:ai:prompt:{list,manage}` + `assistant:manage` | 单表 `ext_ai_prompt` 按 `(tenant_id, prompt_code)` 托管多行 `DRAFT`/`CANARY`/`PROD`；行锁保证唯一 `PROD` 与切流回滚；`DRAFT` 物理删防碰撞；平台模板克隆与引用删空拦截（`123010`） | [`AiPromptService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiPromptService.java) · [`ExtAiCacheCoordinatorTest`](./src/test/java/io/github/atengk/solid/ext/ai/support/ExtAiCacheCoordinatorTest.java) |
| 双模有界知识库 | [`AiKbController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiKbController.java) (`/admin/ext/ai/kbs`) | 8 | `ext:ai:kb:{list,manage}` + `assistant:manage` | 绝对租户隔离严禁 `platform_shared`；建后锁死 `retrieval_mode`/`embeddingDimension`；换模经 `index_version+1` 异步重建原子切流；异构多库按模型分组向量化 + RRF + OpenAI/DashScope 重排 | [`AiKbService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiKbService.java) · [`AiRagRetrievalService`](./src/main/java/io/github/atengk/solid/ext/ai/rag/AiRagRetrievalService.java) · [`DbBoundedVectorIndexCacheAndFusionTest`](./src/test/java/io/github/atengk/solid/ext/ai/rag/DbBoundedVectorIndexCacheAndFusionTest.java) |
| 文档摄取与切片 | [`AiKbDocController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiKbDocController.java) (`/admin/ext/ai/kbs`) | 9 | `ext:ai:kb:{list,manage}` | 三模自适应上传（`PRESIGNED_SINGLE`/`PRESIGNED_MULTIPART`/`SERVER_PROXY`）+ 手工 FAQ；`20MB`/5 格式魔数/OOXML Zip 炸弹防线与 SHA-256 防重（`123013`/`123014`）；`5m` 租约自愈；切片在线编辑重算向量 | [`AiKbDocService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiKbDocService.java) · [`AiKbIngestionExecutor`](./src/main/java/io/github/atengk/solid/ext/ai/rag/AiKbIngestionExecutor.java) · [`AiKbDocSecurityGuardTest`](./src/test/java/io/github/atengk/solid/ext/ai/support/AiKbDocSecurityGuardTest.java) |
| 企业助手编排 | [`AiAssistantController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiAssistantController.java) (`/admin/ext/ai/assistants`) | 7 | `ext:ai:assistant:{list,manage}` + `chat:use` | 租户首访懒初始化 `default` 助手（防删改码 `123018`）；写侧强制助手 × 知识库可见性交集防御，非 `PRIVATE` 禁绑私库（`123017`）；支持显式清空模型/提示词覆盖 | [`AiAssistantService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiAssistantService.java) · [`ExtAiUserDeletedListenerTest`](./src/test/java/io/github/atengk/solid/ext/ai/listener/ExtAiUserDeletedListenerTest.java) |
| 个人隐私会话 | [`AiSessionController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiSessionController.java) (`/admin/ext/ai/sessions`) | 5 | `ext:ai:chat:use` | 绝对锁定 `(tenant_id, user_id)`；拒绝他人查看、改删及超管跨租户观察态发起会话（`123019`）；支持置顶、重命名与历史消息按时间正序回放 | [`AiSessionService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiSessionService.java) · [`ExtAiAssistantChatQuotaAuditIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAiAssistantChatQuotaAuditIntegrationTest.java) |
| 流式对话与取消 | [`AiChatController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiChatController.java) (`/admin/ext/ai/chat`) | 2 | `ext:ai:chat:use` | `POST /stream` 输出 8 类命名 SSE 与 `X-Ai-Stream-Id`/`X-Ai-Session-Id`/`X-Accel-Buffering: no`；支持 `regenerateMessageId` 末尾重生成与跨节点 `cancel/{streamId}`（归属校验 `123020`） | [`AiChatStreamService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiChatStreamService.java) · [`AiStreamCancelCoordinatorTest`](./src/test/java/io/github/atengk/solid/ext/ai/engine/AiStreamCancelCoordinatorTest.java) |
| 双层硬配额管控 | [`AiQuotaController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiQuotaController.java) (`/admin/ext/ai/quotas`) | 4 | `ext:ai:quota:{list,manage}` + `chat:use` | `USER_OVERRIDE` 优先于 `TENANT_DEFAULT`（`NULL`=不限、`0`=禁调、`>0`=硬上限）；精确拦截 `123021~123024`；`ext_ai_quota_policy` 物理删除即时恢复默认 | [`AiQuotaEnforcementService`](./src/main/java/io/github/atengk/solid/ext/ai/quota/AiQuotaEnforcementService.java) · [`ExtAiQuotaPolicyResolverAndEnforcementTest`](./src/test/java/io/github/atengk/solid/ext/ai/quota/ExtAiQuotaPolicyResolverAndEnforcementTest.java) |
| 只读脱敏审计 | [`AiAuditController`](./src/main/java/io/github/atengk/solid/ext/ai/controller/AiAuditController.java) (`/admin/ext/ai/audit`) | 2 | `ext:ai:audit:list` | 仅只读分页与统计汇总；入库前经 `AiPiiMasker` 脱敏手机号/密钥并截断 `<=256` 字；`UserDeletedEvent` 保留审计；每日 `04:00` 清理仅扫 `ext-ai/tmp/` 绝不触碰 `ext-ai/kb/` | [`AiAuditService`](./src/main/java/io/github/atengk/solid/ext/ai/audit/AiAuditService.java) · [`AiAuditServiceAndCleanupTest`](./src/test/java/io/github/atengk/solid/ext/ai/audit/AiAuditServiceAndCleanupTest.java) |
| SPI、环境联动与生产熔断 | [`SolidAiService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/ai/SolidAiService.java) · [`ExtAiEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/ai/env/ExtAiEnvironmentPostProcessor.java) · [`ExtAiProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/ai/guard/ExtAiProdFailFastGuard.java) | 3 SPI 方法 + 4 守卫 | `@ConditionalOnProperty(enabled=true)` | `ext.ai \|\| ext.document` OR 推导 `ateng.boot.document.enabled`；高优锁死 `SpringEL=false` 与 `milvus.langchain4j.enabled=false`；`prod` 强制检加密密钥、Redis、`milvus` 地址与 SSRF 白名单红线 | [`AiCommonSpiTest`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/ai/AiCommonSpiTest.java) · [`ExtAiEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/ai/env/ExtAiEnvironmentPostProcessorTest.java) · [`ExtAiProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/ai/guard/ExtAiProdFailFastGuardTest.java) |

---

## 1. 模块定位、表结构与权限种子

- **双态装配边界**：通过 [`ExtAiAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/ai/autoconfigure/ExtAiAutoConfiguration.java) 自动装配于单体 [`ateng-solid-bootstrap`](../ateng-solid-bootstrap/README.md) 与分布式 [`ateng-solid-cloud-system`](../ateng-solid-cloud/ateng-solid-cloud-system/README.md)（**绝不挂入 `cloud-auth`**）；关闭或裁剪时回退 [`NoopSolidAiService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/ai/NoopSolidAiService.java)。
- **模块独立与底座协同**：不依赖任何其他扩展模块（`requiresExtensions: []`），与 `ext-document` 共同持有共享文档底座引用计数资产（`DOCUMENT_SHARED_DEP`）。
- **租户套餐门控描述符**：`extensionId = "ai"`，`exposeBeforeLogin = false`，`isMonolithOnlyForFrontend = false`，`isTenantPackageGated = true`。
- **单轨双库 Flyway 迁移**（顺位 `220`，历史表 `flyway_schema_history_ext_ai`，零表加入 `TenantIgnoreTableProvider`）：
  - MySQL 脚本：[`V1.0.0__ext_ai_init.sql`](./src/main/resources/db/migration/ext_ai/mysql/V1.0.0__ext_ai_init.sql)
  - PostgreSQL 脚本：[`V1.0.0__ext_ai_init.sql`](./src/main/resources/db/migration/ext_ai/postgresql/V1.0.0__ext_ai_init.sql)

### 1.1 数据库 10 张租户隔离表模型（6 软删 + 4 无软删物理表）

| 表名 | 软删策略 | 职责定位 | 关键约束与索引 |
| :--- | :---: | :--- | :--- |
| `ext_ai_model` | 软删 (`deleted`) | 多模型加密托管台账 | 唯一索引 `uk_ext_ai_model_code_del (tenant_id, model_code, deleted)`；`api_key`/`custom_headers_json` 密文持久化 |
| `ext_ai_prompt` | 软删 (`deleted`) + 草稿物理删 | 单表多行版本化提示词 | 唯一索引 `uk_ext_ai_prompt_code_ver_del (tenant_id, prompt_code, version_no, deleted)`；同编码至多一条 `PROD` |
| `ext_ai_kb` | 软删 (`deleted`) | 双模有界 RAG 知识库定义 | 唯一索引 `uk_ext_ai_kb_code_del (tenant_id, kb_code, deleted)`；锁定检索模式与维度，`active_index_version` 原子切换 |
| `ext_ai_kb_doc` | 软删 (`deleted`) | 知识库文档与摄取状态机 | 唯一索引 `uk_ext_ai_doc_hash_del (tenant_id, kb_id, doc_hash, deleted)`；含 `parse_status`、`index_version`、`lease_expire_at` |
| `ext_ai_assistant` | 软删 (`deleted`) | 企业智能助手编排定义 | 唯一索引 `uk_ext_ai_asst_code_del (tenant_id, assistant_code, deleted)`；含内置 `built_in`、`visibility_scope`、`kb_ids_json` |
| `ext_ai_session` | 软删 (`deleted`) | 强隐私个人对话会话 | 索引 `idx_ext_ai_sess_user_time (tenant_id, user_id, deleted, pinned, last_message_time)` |
| `ext_ai_quota_policy` | 无软删（物理删） | 租户默认与用户覆盖配额规则 | 唯一索引 `uk_ext_ai_quota_scope (tenant_id, scope_type, target_user_id, model_id)` |
| `ext_ai_kb_chunk` | 无软删（物理删） | 文档切片与小端 float32 向量 | 索引 `idx_ext_ai_chunk_kb_ver` / `idx_ext_ai_chunk_doc`；仅随文档重算/删除物理淘汰 |
| `ext_ai_message` | 无软删 | 个人会话消息与引用快照 | 索引 `idx_ext_ai_msg_sess_time (tenant_id, session_id, replaced, create_time)`；重生成置旧消息 `replaced=1` |
| `ext_ai_audit_log` | 无软删（只读） | AI 调用永久脱敏审计流水 | 索引 `idx_ext_ai_audit_{tenant,user,status}_time`；离职不删、仅随按保留天数定时清理 |

### 1.2 菜单与权限码种子（`62000 ~ 62503`，`platform_only = 0`，共 18 条）

| 菜单 ID | 父级 ID | 类型 | 路由 / 权限标识 | 名称 | 说明 |
| :---: | :---: | :---: | :--- | :--- | :--- |
| `62000` | `0` | `M` | `/ext/ai`（`redirect: /ext/ai/chat`） | AI 中心 | 一级目录，受租户套餐门控 |
| `62100` | `62000` | `C` | `/ext/ai/chat`（`ext/ai/chat/index`） | 智能对话 | 企业智能对话工作台 |
| `62101` | `62100` | `F` | `ext:ai:chat:use` | 对话消费 | 访问对话、会话、流式提问、取消与个人配额余量 |
| `62200` | `62000` | `C` | `/ext/ai/kb`（`ext/ai/kb/index`） | 知识库 | 知识库与文档/切片/召回测试工作台 |
| `62201` | `62200` | `F` | `ext:ai:kb:list` | 知识库查询 | 知识库/文档/切片列表、详情与召回测试 |
| `62202` | `62200` | `F` | `ext:ai:kb:manage` | 知识库管理 | 建改删重切知识库、上传/手工文档、单切片修订与重算 |
| `62300` | `62000` | `C` | `/ext/ai/assistant`（`ext/ai/assistant/index`） | 助手与提示词 | 企业助手与版本化提示词双页签 |
| `62301` | `62300` | `F` | `ext:ai:assistant:list` | 助手查询 | 企业助手分页与详情查询 |
| `62302` | `62300` | `F` | `ext:ai:assistant:manage` | 助手管理 | 新建、编辑、启停与删除非内置助手 |
| `62303` | `62300` | `F` | `ext:ai:prompt:list` | 提示词查询 | 提示词主列表与多版本历史查询 |
| `62304` | `62300` | `F` | `ext:ai:prompt:manage` | 提示词管理 | 新建、改草稿、切流/回滚、`DRAFT` 物理删与克隆 |
| `62400` | `62000` | `C` | `/ext/ai/model`（`ext/ai/model/index`） | 模型管理 | 多模型接入与连通性探活页 |
| `62401` | `62400` | `F` | `ext:ai:model:list` | 模型查询 | 模型分页与详情（仅返回掩码哨兵） |
| `62402` | `62400` | `F` | `ext:ai:model:manage` | 模型管理 | 建改删启停模型及触发已存模型 10s 探活 |
| `62500` | `62000` | `C` | `/ext/ai/quota`（`ext/ai/quota/index`） | 配额与审计 | 双层配额规则与只读脱敏审计双页签 |
| `62501` | `62500` | `F` | `ext:ai:quota:list` | 配额查询 | 查看租户默认与用户覆盖配额规则 |
| `62502` | `62500` | `F` | `ext:ai:quota:manage` | 配额管理 | 幂等覆写配额与物理删除还原默认值 |
| `62503` | `62500` | `F` | `ext:ai:audit:list` | 审计查询 | 只读检索脱敏审计流水与汇聚指标卡片 |

---

## 2. 架构拓扑与核心流转

```mermaid
flowchart TB
    GW["Cloud 网关 /admin/ext/ai/**<br/>solid-ext-ai-stream (-10 · 300s · C25 绕过响应加密 + 防缓冲)<br/>solid-ext-ai (0 · 60s · SA-SAME-TOKEN)"] --> CTRL["9 个 Controller (/admin/ext/ai/** · 零匿名)"]
    SPI["common/spi/ai SolidAiService"] --> SPI_IMPL["SolidAiServiceImpl<br/>chat / searchKnowledge / renderPrompt"]

    CTRL --> MODEL["AiModelService + AiEndpointSsrfGuard<br/>只写掩码 · 10s 探活 · OkHttp 连接池回收"]
    CTRL --> PROMPT["AiPromptService + ExtAiCacheCoordinator<br/>行锁唯一 PROD · Redis Pub/Sub 热驱逐"]
    CTRL --> KB["AiKbService / AiKbDocService / AiKbUploadService<br/>三模上传 · 5m 租约 · index_version 重建"]
    CTRL --> CHAT["AiChatStreamService + AiQuotaEnforcementService<br/>8 事件命名 SSE · 跨节点取消 · 双层硬配额"]
    CTRL --> AUDIT["AiAuditService<br/>AiPiiMasker 脱敏 (<=256) · 只读汇总"]

    KB --> INGEST["AiKbIngestionExecutor<br/>5 格式解析 · 批嵌入 · 写入 ext_ai_kb_chunk"]
    KB --> RAG["AiRagRetrievalService<br/>DbBoundedVectorIndexCache / Milvus + RRF + OpenAI/DashScope Rerank"]
    CHAT --> RAG
    SPI_IMPL --> RAG
    SPI_IMPL --> CHAT

    SCH["AiAuditAndTmpCleanupScheduler (04:00)<br/>清理过时审计 & ext-ai/tmp/ 孤儿（免疫 ext-ai/kb/）"] --> AUDIT
    SCH_ORPHAN["AiKbLeaseOrphanScheduler<br/>5m 超时 INDEXING 转 FAILED 不自动重跑"] --> KB
    EVT["UserDeletedEvent"] --> LST["ExtAiUserDeletedListener<br/>软删本人会话/私有助手/私有库 · 保留审计"]
```

---

## 3. 核心能力、协议细节与 `SolidAiService` SPI

### 3.1 多模型上游协议与 SSRF 双检
1. **Chat & Streaming**：对接 OpenAI `/v1/chat/completions` 契约；`ReasoningContentSseInterceptor`（由底座 `ateng-boot-ai` `OpenAiModelFactory` 自动挂载）自动在 SSE 流中将 `delta.reasoning_content` 转换为 `<think>...</think>`，再拆分为 `reasoning` 与 `text` 双通道事件；[`AiModelProbeExecutor`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiModelProbeExecutor.java) 固定发单句 `"ping"` 探活并立刻释放模型连接池。
2. **Embeddings & Rerank**：Embedding 探活强制校验返回维度与声明 `embeddingDimension` 一致（失配抛 `123007`）；Rerank 使用 JDK `HttpClient`（`Redirect.NEVER`），同时兼容 `OPENAI_COMPATIBLE`（自动追加 `/rerank`）与 `DASHSCOPE`（按完整 URL 提交阿里百炼原生 `/services/rerank/text-rerank/text-rerank`）。
3. **SSRF 双检（[`AiEndpointSsrfGuard`](./src/main/java/io/github/atengk/solid/ext/ai/support/AiEndpointSsrfGuard.java)）**：在模型创建、修改与探活/运行前解析全部 DNS A/AAAA 记录并拦截私网、回环、云元数据与非法协议/凭据 URL（`123004`）；仅当明确匹配 `allowed-internal-hosts` 白名单时方可在非生产或白名单调试场景放行。

### 3.2 服务端下发前端的 8 类命名 SSE 契约（[`AiChatStreamService`](./src/main/java/io/github/atengk/solid/ext/ai/service/AiChatStreamService.java)）
`/admin/ext/ai/chat/stream` 返回 `text/event-stream`，附带响应头 `X-Ai-Stream-Id`、`X-Ai-Session-Id`、`X-Accel-Buffering: no` 与 `Cache-Control: no-cache, no-transform`：
- `event: meta`（JSON）：首帧即时下发 `{ streamId, sessionId, assistantId, userMessageId, assistantMessageId, modelId, modelCode, modelName, regenerated, traceId }`；
- `event: rag_retrieved`（JSON 数组）：命中的 [`AiCitationVO`](./src/main/java/io/github/atengk/solid/ext/ai/vo/AiCitationVO.java) 上下文摘要；
- `event: reasoning`（`text/plain`）：思考链增量分片；
- `event: text`（`text/plain`）：回答正文增量分片；
- `event: guardrail_replaced`（JSON）：触发输出护栏替换时下发 `{ content, reason }`；
- `event: citation`（JSON 数组）：最终与正文 `[1]` 编号对齐的溯源片段（摘录 `<=300` 字）；
- `event: done`（`text/plain` `"[DONE]"`）：正常结束或用户调用 `POST /admin/ext/ai/chat/cancel/{streamId}` 主动中止均发 `[DONE]`，后者 DB 消息状态标为 `CANCELLED`；
- `event: error`（JSON）：异常时输出 `{ code, message }`。

### 3.3 `SolidAiService` 内部 SPI 边界（`ateng-solid-common`）
```java
public interface SolidAiService {
    default boolean isEnabled() { return false; }
    AiChatResult chat(AiChatCommand command);
    List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command);
    String renderPrompt(AiPromptRenderCommand command);
}
```
所有输入/输出 Record 均为纯 Java 不可变 `Serializable` 对象并覆写 `toString()` 隐藏明文文本；当调用租户未自建模型且未显式开启 `allow-platform-model-fallback=true` 时拒绝静默越权消耗平台模型资源。

---

## 4. 环境联动、安全防线与 `prod` 四重 Fail-Fast 守卫

1. **前置环境联动（[`ExtAiEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/ai/env/ExtAiEnvironmentPostProcessor.java)）**：
   - 高优 `addFirst` 永久锁死 `ateng.boot.document.word.spring-el-enabled = false`、`spring-el-strict = false` 与 `ateng.boot.milvus.langchain4j.enabled = false`；
   - 低优 `addLast` 执行 `ateng.boot.document.enabled = docOn || aiOn` 对称 OR 推导，并随 `enabled=true` 自动隔离记忆缓存、关闭视觉多模态转述、锁定 `audit.mask-pii=true` / `log-payload=false` 与对齐 `redis.key-prefix`。
2. **`prod` 启用态四重熔断（[`ExtAiProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/ai/guard/ExtAiProdFailFastGuard.java)）**：
   - 强制字段加密主密钥非占位、非弱默认值且解码长度为 `16/24/32` 字节；
   - 强制容器（含祖先上下文）存在分布式 `StringRedisTemplate`；
   - `vector-store.mode == MILVUS` 时禁止占位/空/回环或通配符 Milvus 地址；
   - 严禁 `allowed-internal-hosts` 出现空白、`*`、`0.0.0.0/0`、`::/0` 或云元数据黑名单地址。
3. **网关双路由与日志排密**：`ateng-solid-cloud-gateway` 注册 `solid-ext-ai-stream`（`Order=-10`，`timeout=300000ms`）与 `solid-ext-ai`（`Order=0`，`timeout=60000ms`），依赖 `[C25]` 对 `text/event-stream` 绕过响应体加密并保留 `X-Accel-Buffering: no`；全局 `operate-log` 排除 `apiKey`/`customHeaders`/`customHeadersJson`，防止密文进入 `sys_oper_log`。

---

## 5. 全量配置键与业务错误码附录

### 5.1 `SolidExtAiProperties`（33 个配置键，前缀 `ateng.solid.ext.ai`）

| 属性键 | 类型 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `enabled` | `boolean` | `false` | AI 中心总开关（控制 9 控制器、`ExtAiAutoConfiguration` 与 Flyway） |
| `allow-platform-model-fallback` | `boolean` | `false` | 是否允许内部 SPI 调用在租户未建模型时回退平台共享模型 |
| `allowed-internal-hosts` | `List<String>` | `[]` | SSRF 显式放行的受控内网主机名或 CIDR 白名单 |
| `model-test-timeout` | `Duration` | `10s` | 已存模型连通性探活强限超时 |
| `cache-ttl-seconds` | `int` | `60` | 模型与提示词本地/分布式缓存存活秒数 |
| `vector-store.mode` | `AiVectorStoreMode` | `DB` | 向量检索模式（`DB` 有界数据库缓存 / `MILVUS` 向量库） |
| `vector-store.db-max-chunks-per-kb` | `int` | `20000` | `DB` 模式下单知识库最大切片容量限制 |
| `vector-store.db-max-total-chunks` | `int` | `100000` | `DB` 模式下全局常驻内存索引缓存总切片上限（LRU 淘汰） |
| `vector-store.db-cache-ttl-seconds` | `int` | `600` | `DB` 模式缓存存活秒数 |
| `vector-store.milvus-collection-prefix` | `String` | `ext_ai_kb_` | Milvus 按维度与索引版本划分的 Collection 名称前缀 |
| `vector-store.milvus-enable-tenant-partition-key` | `boolean` | `true` | Milvus 是否启用 `tenant_id` 分区键隔离 |
| `upload.mode` | `AiUploadMode` | `AUTO` | 文档上传模式策略（`AUTO` / `SERVER_PROXY`） |
| `upload.max-file-bytes` | `long` | `20971520` | 单文档上传最大字节上限（`20MB`） |
| `upload.presigned-single-threshold` | `long` | `20971520` | `AUTO` 模式下预签名直传与分片切换阈值 |
| `upload.part-size` | `long` | `4194304` | 多片上传单片大小（`4MB`） |
| `upload.session-ttl` | `Duration` | `2h` | 上传会话 `uploadToken` 有效期 |
| `upload.tmp-orphan-ttl` | `Duration` | `24h` | 临时前缀 `ext-ai/tmp/` 孤儿对象留存回收窗口 |
| `ingest.core-pool-size` | `int` | `2` | 异步文档摄取线程池核心线程数 |
| `ingest.max-pool-size` | `int` | `4` | 异步文档摄取线程池最大线程数 |
| `ingest.queue-capacity` | `int` | `64` | 异步文档摄取队列容量 |
| `ingest.lease-seconds` | `int` | `300` | 文档切片解析租约秒数（`5` 分钟） |
| `ingest.orphan-scan-interval` | `Duration` | `2m` | 超时 `INDEXING` 孤儿文档扫描周期 |
| `ingest.default-chunk-size` | `int` | `500` | 知识库默认文本切片字符数 |
| `ingest.default-chunk-overlap` | `int` | `80` | 知识库默认切片重叠字符数 |
| `chat.stream-timeout-seconds` | `int` | `300` | 流式对话 SSE  emitter 与网关读超时秒数 |
| `chat.default-history-turns` | `int` | `6` | 助手默认附带多轮对话历史轮数 |
| `chat.max-history-turns` | `int` | `20` | 单次对话上下文允许的最大历史轮数 |
| `chat.max-context-tokens` | `int` | `16000` | 组装提示词上下文的最大 Token 预算 |
| `chat.citation-snippet-max-chars` | `int` | `300` | 流式引用回传与持久化片段最大字符截断长度 |
| `audit.summary-max-chars` | `int` | `256` | 脱敏后请求与响应摘要落库最大字符数 |
| `audit.retention-days` | `int` | `90` | AI 调用审计流水默认保留天数 |
| `audit.cleanup-cron` | `String` | `0 0 4 * * ?` | 每日低峰审计与 `ext-ai/tmp/` 孤儿清理 Cron（凌晨 `04:00`） |
| `audit.cleanup-batch-size` | `int` | `1000` | 定期清理单批最大扫描删除条数 |

### 5.2 专属业务错误码清单（`ExtAiResultCode`，`123001 ~ 123026` 共 26 项）

| 错误码 | 枚举常量 | 中文默认消息 |
| :---: | :--- | :--- |
| `123001` | `AI_MODEL_NOT_FOUND` | AI 模型不存在或无权访问 |
| `123002` | `AI_MODEL_UNAVAILABLE` | 当前未配置可用对话模型或模型已停用 |
| `123003` | `AI_MODEL_CODE_EXISTS` | 模型编码在当前租户下已存在 |
| `123004` | `AI_MODEL_SSRF_BLOCKED` | 模型服务地址不合法或未通过内网安全白名单校验 |
| `123005` | `AI_PLATFORM_MODEL_READONLY` | 平台共享模型仅平台管理员可编辑或删除 |
| `123006` | `AI_MODEL_IN_USE` | 该模型已被知识库、助手或配额规则引用，请先解绑后再删除 |
| `123007` | `AI_MODEL_TEST_FAILED` | 模型连通性探测失败，请检查密钥、地址或模型标识 |
| `123008` | `AI_PROMPT_NOT_FOUND` | 提示词版本不存在或无权访问 |
| `123009` | `AI_PLATFORM_PROMPT_READONLY` | 平台共享提示词仅平台管理员可修改，请先克隆至本租户 |
| `123010` | `AI_PROMPT_IN_USE` | 该提示词已被启用助手引用，禁止删空全部版本 |
| `123011` | `AI_KB_NOT_FOUND_OR_REBUILDING` | 知识库不存在或正在重建索引中，请稍后再试 |
| `123012` | `AI_KB_CAPACITY_EXCEEDED` | 知识库切片数超出当前轻量存储模式上限，请精简文档或启用 Milvus |
| `123013` | `AI_KB_DOC_DUPLICATE` | 当前知识库已存在相同内容的文档，请勿重复上传 |
| `123014` | `AI_KB_DOC_FORMAT_INVALID` | 文档格式不受支持、魔数校验失败或超出 20MB 限制 |
| `123015` | `AI_KB_UPLOAD_SESSION_INVALID` | 文档上传会话不存在、已过期或归属无效 |
| `123016` | `AI_KB_DOC_INDEXING_CONFLICT` | 文档正在解析切片中，请勿并发删除或重复提交 |
| `123017` | `AI_ASSISTANT_PRIVATE_KB_FORBIDDEN` | 非私有可见的助手严禁绑定个人私有知识库 |
| `123018` | `AI_ASSISTANT_BUILTIN_PROTECTED` | 系统内置通用助手不可删除或修改编码 |
| `123019` | `AI_SESSION_FORBIDDEN` | 无权访问他人个人对话会话或禁止跨租户观察态发起对话 |
| `123020` | `AI_STREAM_CANCEL_FORBIDDEN` | 流式会话不存在或无权中止该生成任务 |
| `123021` | `AI_QUOTA_TENANT_REQUEST_EXCEEDED` | 当前租户 AI 调用次数已达上限，请明日再试或联系管理员调整 |
| `123022` | `AI_QUOTA_TENANT_TOKEN_EXCEEDED` | 当前租户 AI Token 配额已耗尽，请明日再试或联系管理员调整 |
| `123023` | `AI_QUOTA_USER_REQUEST_EXCEEDED` | 您的个人 AI 调用次数已达今日或本月上限 |
| `123024` | `AI_QUOTA_USER_TOKEN_EXCEEDED` | 您的个人 AI Token 配额已达上限 |
| `123025` | `AI_RATE_LIMIT_EXCEEDED` | AI 请求过于频繁，请稍后重试 |
| `123026` | `AI_GUARDRAIL_BLOCKED` | 请求内容触发安全合规护栏拦截，已中止本次请求 |

---

## 6. 验证锚点与运行指令

- **Common SPI 单测（1 套件）**：[`AiCommonSpiTest`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/ai/AiCommonSpiTest.java)
- **模块核心单测（13 套件）**：[`AiAuditServiceAndCleanupTest`](./src/test/java/io/github/atengk/solid/ext/ai/audit/AiAuditServiceAndCleanupTest.java) · [`AiStreamCancelCoordinatorTest`](./src/test/java/io/github/atengk/solid/ext/ai/engine/AiStreamCancelCoordinatorTest.java) · [`ExtAiEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/ai/env/ExtAiEnvironmentPostProcessorTest.java) · [`ExtAiProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/ai/guard/ExtAiProdFailFastGuardTest.java) · [`ExtAiUserDeletedListenerTest`](./src/test/java/io/github/atengk/solid/ext/ai/listener/ExtAiUserDeletedListenerTest.java) · [`ExtAiQuotaPolicyResolverAndEnforcementTest`](./src/test/java/io/github/atengk/solid/ext/ai/quota/ExtAiQuotaPolicyResolverAndEnforcementTest.java) · [`DbBoundedVectorIndexCacheAndFusionTest`](./src/test/java/io/github/atengk/solid/ext/ai/rag/DbBoundedVectorIndexCacheAndFusionTest.java) · [`MilvusKbVectorStoreAdapterTest`](./src/test/java/io/github/atengk/solid/ext/ai/rag/MilvusKbVectorStoreAdapterTest.java) · [`AiKbLeaseOrphanSchedulerTest`](./src/test/java/io/github/atengk/solid/ext/ai/scheduler/AiKbLeaseOrphanSchedulerTest.java) · [`AiModelTestProbeUnitTest`](./src/test/java/io/github/atengk/solid/ext/ai/service/AiModelTestProbeUnitTest.java) · [`AiEndpointSsrfGuardAndCodecTest`](./src/test/java/io/github/atengk/solid/ext/ai/support/AiEndpointSsrfGuardAndCodecTest.java) · [`AiKbDocSecurityGuardTest`](./src/test/java/io/github/atengk/solid/ext/ai/support/AiKbDocSecurityGuardTest.java) · [`ExtAiCacheCoordinatorTest`](./src/test/java/io/github/atengk/solid/ext/ai/support/ExtAiCacheCoordinatorTest.java)
- **单体双库与 Cloud 微服务双态集成测试（6 套件）**：[`ExtAiModelAndPromptIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAiModelAndPromptIntegrationTest.java) · [`ExtAiKnowledgeBaseIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAiKnowledgeBaseIntegrationTest.java) · [`ExtAiAssistantChatQuotaAuditIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtAiAssistantChatQuotaAuditIntegrationTest.java) · [`CloudSystemExtAiDualModeIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtAiDualModeIntegrationTest.java) · [`CloudGatewayExtAiContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAiContractTest.java) · [`CloudGatewayExtAiRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtAiRouteIntegrationTest.java)
- **领域词汇表 / ADR / 全仓索引**：[`CONTEXT.md`](./CONTEXT.md) · [`ADR-0027`](../docs/adr/0027-ext-ai-multi-model-rag-and-quota-architecture.md) · [`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)

```bash
# 运行本模块离线单元测试（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-ai test -B -nsu

# 在聚合工作区根目录运行离线多协议 OpenAI Mock 全栈双态双端 E2E 闭环
bash scripts/solid.sh test all --suite ext-ai
bash scripts/solid.sh test all --mode cloud --suite ext-ai
```
