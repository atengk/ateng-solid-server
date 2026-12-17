# ADR-0027: AI 知识库与企业助手扩展 (`ext-ai`) 资产共享边界、双模有界检索与双层配额架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-17`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-ext-ai`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P2) 总蓝图](../../../docs/specs/phase2-wave3-p2-extensions-blueprint.md) · [`Spec 10D` 详细实施规格](../../../docs/specs/phase2-wave3-spec10d-ai.md) · [P2-1 AI 知识库与企业助手三底座调研](../../../docs/specs/_research/phase2-wave3-p2-ai-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#271`](https://github.com/atengk/ateng-solid/issues/271) · [`#279`](https://github.com/atengk/ateng-solid/issues/279) · [`atengk/ateng-boot#1266`~`#1270` (`B82`~`B86`)](https://github.com/atengk/ateng-boot/issues/1266) · [`atengk/ateng-cloud#226` (`C25`)](https://github.com/atengk/ateng-cloud/issues/226) · [`atengk/ateng-ui#413`~`#414` (`U42`~`U43`)](https://github.com/atengk/ateng-ui/issues/413)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P2) 第四波压轴扩展 **`ext-ai`**（AI 知识库与企业助手）详细实施规格（`Spec 10D`）时，面向 `ateng-boot-ai`、`ateng-boot-milvus`、`ateng-boot-document`、`ateng-cloud-gateway`、`ateng-solid-server`、双轨管理端与 `scripts/customize` 识别出以下难以逆转且跨层耦合度极高的核心约束：

1. **多租户资产共享边界与跨租户向量/知识泄露风险**：大模型密钥、提示词、知识库与企业助手在 SaaS 多租户下具有迥异的隐私与成本属性。若放任知识库 `platform_shared`，将与 `ateng-boot-milvus` 原生 `tenant_id` `PartitionKey` 及 `[B85]` 单租户 `RagIngestionTemplate` 隔离模型冲突；若全租户助手可间接委托检索 `PRIVATE` 或已收紧部门权限的知识库，则会造成借助手“提权越权”读出敏感切片；若实体按弱字符串 `model_code` 关联而非唯一 `model_id`，则会引发平台取消共享或同名模型覆盖时的隐蔽串户计费。
2. **提示词版本化与配额覆写表的唯一键二次碰撞及会话隐私红线**：提示词需要支持草稿/灰度/生产多版本切流与无损回滚，用户级配额需要支持“定制覆写 ➔ 删除还原租户默认 ➔ 再次覆写”；若两类频繁变更/删建的记录沿用 `BaseFullEntity` 软删唯一键模型，将面临 `(tenant_id, ..., deleted)` 二次碰撞死锁。同时，员工个人会话属于高敏私有资产，须严格阻断租户管理员与平台超管观察态的窥视与代聊越权。
3. **无外部向量库时的重启失忆与异构 Embedding 多库融合难题**：`ateng-boot-ai` 默认退避的 `InMemoryEmbeddingStore` 在服务重启后全部向量瞬间清零；且当业务租户先后为不同知识库绑定不同维度模型（如 1024 维 `bge-m3` 与 1536 维模型）并挂入同一助手时，单个固定维度集合既不能混存也无法就地更换模型维度。
4. **Cloud 多实例 SSE 流式取消路由漂移、双写记忆漂移与脱敏不可逆防线**：流式对话发起（`POST /chat/stream`）与用户点击停止生成（`POST /chat/cancel/{streamId}`）在微服务下常落入不同 `cloud-system` 实例，仅靠进程内 `ActiveStreamRegistry` 无法中断他机 Socket；若同时开启底座 Redis `ChatMemoryManager` 与 `ext_ai_message`，将产生双真源历史漂移及重新生成时的脏历史残留；若允许租户关闭审计脱敏或开启语义缓存，则会同时引入 PII 泄露与跨权限 RAG 串答风险。
5. **`ateng-boot-document` 单裁断链与 `ateng-boot-milvus` `@Primary` 抢占风险**：`ateng-boot-document` 作为共享资产同时服务 `ai` 与 `document`，若仅由 `ExtDocumentEnvironmentPostProcessor` 推导开关，单裁 `ext-document` 时 `ext-ai` 文档解析将静默失效；同时 `ateng-boot-milvus` 默认启用时会抢占全局 `@Primary EmbeddingStore` 并在无 Milvus 节点时使健康检查报错，与动态多集合需求矛盾。

---

## 2. 核心架构决策

### 2.1 资产跨租户共享矩阵、`model_id` 显式绑定与助手 × 知识库可见性交集防御

- **决策**：
  1. **严控共享边界**：仅 `ext_ai_model`（平台托管模型仅向租户只读共享消费，严禁克隆或回传明文 `apiKey`）与 `ext_ai_prompt`（平台共享提示词支持只读引用或一键克隆至本租户独立演进）允许在平台非观察态（`ownerTenantId == 0 && effectiveTenantId == 0`）标记 `platform_shared = 1`；**`ext_ai_kb` 与 `ext_ai_assistant` 绝对禁止 `platform_shared`**，100% 锁定于本租户物理隔离。
  2. **实体 `model_id` 绑定与 SPI 受控回落**：`ext_ai_kb`、`ext_ai_assistant` 与 `ext_ai_quota_policy` 持久化引用全局唯一雪花 `model_id`；运行期若目标模型被停用、删除或平台取消共享，**Fail-Closed 直接报错 `123xxx`**，绝不静默切换其他模型。仅 `SolidAiService` SPI 按 `modelCode` 编程调用时执行「本租户私有启用模型优先 ➔ 仅当 `allow-platform-model-fallback=true`（默认 `false`）时回落平台共享模型」。
  3. **写侧阻断 + 读侧交集裁剪双重防御**：创建/更新非 `PRIVATE` 助手时硬拒绝绑定 `PRIVATE` 知识库（错码 `123xxx`），且仅允许绑定编排者当前有权访问的知识库；**运行期每次 RAG 检索前，实时计算「助手绑定知识库集合 ∩ 当前调用人可见且启用且 `READY` 的知识库集合」**，对已收紧权限或未就绪的知识库静默剔除，杜绝借宽权限助手越权读取私有知识切片。

### 2.2 单表多行提示词版本化、无软删物理配额表、内置助手懒初始化与强隐私隔离

- **决策**：
  1. **单表多行版本化提示词（`ext_ai_prompt`）**：在同一张表按 `(tenant_id, prompt_code, version_no, deleted)` 承载多行版本（`DRAFT` / `CANARY` / `PROD`），同一 `prompt_code` 至多允许一行标注 `PROD`（事务锁 + 应用层强校验守护，支持一键发版与秒级回滚），草稿行采用物理删除杜绝唯一键冲突；已被启用助手绑定的编码禁止全量删空。
  2. **无软删物理配额策略表（`ext_ai_quota_policy`）**：与总蓝图早期「7 资产软删 + 3 无软删」划分微调收敛为 **「6 软删资产表 + 4 无软删物理表」**——将 `ext_ai_quota_policy` 确立为无 `deleted` 列的物理表（变更全程留存 `@OperateLog`），分 `TENANT_DEFAULT`（配租户总上限与默认单人上限）与 `USER_OVERRIDE`（按员工覆写）两级，支持 `model_id = 0`（全局汇总）或具体 `model_id`，限额值严格约定 **`NULL` = 不限、`0` = 显式禁额、`> 0` = 硬上限**，彻底消除用户覆写删建二次碰撞。
  3. **内置 `default` 通用助手实表懒初始化**：每租户首次访问助手列表或对话台时幂等懒初始化一条 `built_in = 1`、`assistant_code = "default"`、`visibility_scope = ALL_TENANT` 的实表记录（管理员可调整其绑定模型、提示词与开场白，但禁止删除或修改编码），兼顾“零配置开箱可进对话台”与“可自由演化配置”。
  4. **套餐门禁、观察态禁代聊与离职清理**：`SolidAiExtensionDescriptor#isTenantPackageGated()` 设为 **`true`**；个人会话/消息绝对锁定 `(tenant_id, user_id)` 读写，禁止任何管理员与平台超管观察态窥视他人对话或代建会话/发起对话；监听 `UserDeletedEvent` 自动逻辑删除离职人员个人会话及 `PRIVATE` 知识库/助手并异步清理其独享向量与存储对象，同时永久保留只读脱敏 `ext_ai_audit_log`。

### 2.3 `db`/`milvus` 双模有界检索、异构多库 RRF+Rerank 融合与 `index_version` 双版本原子重建

- **决策**：
  1. **持久化轻量 `db` 模式防重启失忆与防 OOM**：支持 `ateng.solid.ext.ai.vector-store.mode = db | milvus`（默认 `db`）。`db` 模式将切片文本与 Base64 编码 `float32` 嵌入向量持久化于 `ext_ai_kb_chunk`；进程内按 `(tenantId, kbId, activeIndexVersion)` 懒加载至有界 **LRU + TTL 内存余弦/BM25 混合索引缓存**（单库默认上限 `20,000` 切片、节点全局切片总预算默认 `100,000` 切片防 OOM），知识库变更完成后通过 Redis Pub/Sub `kb_evict` 广播驱逐重建（无 Redis 时退化为本地短 TTL 过期重载）。
  2. **异构多知识库分组召回 + RRF/Rerank 精排**：当一个助手绑定多个使用不同 Embedding 模型/维度的知识库时，检索引擎按 `embeddingModelId` 分组向量化并分别执行混合召回（兼容 `HYBRID` 与无嵌入模型的 `BM25_ONLY`），再经底座 `ReciprocalRankFuser` 跨库倒数排名融合，并收口于助手级可选 `Reranker`（`[B82]` 兼容 `OPENAI_COMPATIBLE` 与阿里百炼 `DASHSCOPE`）统一精排与 `minScore` 截断。
  3. **不可变模型绑定与 `index_version` 原子重建**：知识库创建即锁定 `embedding_model_id` 与维度，严禁直接修改维度；更换 Embedding 模型时启动后台异步重建任务写入 `index_version + 1`（`db` 新版本行 / `milvus` 新版本集合），重建期间旧版本保持只读可检并互斥拦截并发文档增删，全部就绪后原子切换 `active_index_version` 并异步清理旧版切片/集合；入库文档统一经三模自适应上传一步消费（`<= 20MB`、`.pdf`/`.docx`/`.xlsx`/`.txt`/`.md` 5 类格式白名单、关闭首期 Vision 图片转述）、支持手工纯文本 FAQ 创建及单切片在线启停与编辑重算，并配置 `5m` 租约到期标 `FAILED` 不自动无限重跑烧额度。

### 2.4 命名 SSE 首帧 `meta`、跨节点流取消、DB 唯一真源上下文与永久脱敏审计

- **决策**：
  1. **首帧 `event: meta` 与归属校验跨节点取消**：支持空会话首问自动落库建会话；SSE 响应除返回头 `X-Ai-Stream-Id`/`X-Ai-Session-Id` 外，**首帧固定发送 `event: meta`**（含 `streamId`/`sessionId`/`userMessageId`/`assistantMessageId`）供双轨前端即刻持有取消句柄；`POST /admin/ext/ai/chat/cancel/{streamId}` 强校验 `(tenantId, userId)` 归属后执行本机 `ActiveStreamRegistry.cancel` + Redis Pub/Sub 跨实例广播取消；用户主动停止或异常中断时已生成的正文与思考链以 `CANCELLED` 状态入库。
  2. **DB 唯一真源上下文、引用落库与护栏边界**：每次请求直接从 `ext_ai_message` 读取最近 `history_turns`（默认 `6`、上限 `20`）并按 `maxContextTokens` 裁剪组装上下文，**不启用底座 `ChatMemoryManager` Redis 双写**；流结束将精简后的 `citations_json`（单片段 `<= 300` 字）持久化至 `ext_ai_message`；直接复用底座内置 `AiGuardrail` 且默认关闭语义缓存（`ateng.boot.ai.cache.enabled = false`），首期不增第 11 张敏感词管理表、不开放对话内临时附件上传，仅支持单线顺序历史与最后一条助手回复重生成。
  3. **硬拒预检、完结结算与永久脱敏审计**：发起对话前预检租户+用户双层配额，超限直接硬拒（`123xxx`）；流式输出中超额允许当次回答吐完后经 `[B83]`/`[B84]` `AiUsageSettlementListener`（含取消态部分 Token 估算）精准结算；`ext_ai_audit_log` **永久硬锁 PII 脱敏截断摘要（`<= 256` 字）**，不提供留存原文开关，每日 `04:00` Redis 锁清理默认超 `90d` 流水。

### 2.5 对称共享底座 OR 推导、锁死全局 Milvus 单集合、SSRF 双检与双轨依赖隔离

- **决策**：
  1. **对称共享底座推导与锁死全局 Milvus Bean**：`ExtAiEnvironmentPostProcessor` 对称写入与 `ext-document` 约定的共享属性源 `atengSolidSharedDocumentDefaults`（幂等计算 `ext.document.enabled || ext.ai.enabled` ➔ `ateng.boot.document.enabled`）并最高优先级锁死 `spring-el-enabled = false`，确保用户通过裁剪引擎单裁 `ext-document` 保留 `ext-ai` 时文档解析链不断裂；同时联动 `ateng.boot.ai.*`、`SOLID_REDIS_KEY_PREFIX` 与防缓冲头，并**永久锁死 `ateng.boot.milvus.langchain4j.enabled = false`**，全程走 `MilvusEmbeddingStoreFactory` 按 `(collectionName, dimension)` 动态管理多集合，彻底消除 `@Primary EmbeddingStore` 抢占与健康探针误报。
  2. **SSRF 双检与仅测已存模型**：`ext_ai_model.base_url` 保存期与运行期均经 `ateng-boot-core` `NetUtil.isInternalOrReservedAddress` 双重校验，默认阻断私网/回环/保留地址及云元数据黑名单，仅允许命中运维级 YAML `allowed-internal-hosts` 白名单放行内网推理网关；`POST /models/{id}/test` 仅支持测试已入库且具备管理权的模型 ID，严禁开放传入任意未保存 URL 的裸探活接口；三壳 `operate-log.default-exclude-params` 追加 `apiKey`、`customHeaders`、`customHeadersJson`；`ExtAiProdFailFastGuard` 在 `prod + enabled=true` 强校 4 项安全基线。
  3. **双轨前端分层隔离**：自研端受控驱动 `@atengk/ai-chat-vue`（`U42`/`U43`，注入带 `satoken-admin` + `X-Tenant-Id` 的 `StreamClient` 与 `onSseEvent` 分发器，首期不引入 `mermaid`）并单独拆包；VBen 端严守零 `@atengk/*`，在 `pnpm-workspace.yaml` 与 `apps/web-solid/package.json` 仅异步引入 `markdown-it` + `dompurify` 并纳入 `extensions-manifest.mjs` 裁剪托管；两端统一配置 Vite/Nginx `EXT:AI_PROXY`（`/admin/ext/ai/chat/stream` `300s`、禁缓冲与 gzip）。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **知识库与助手跨租户共享** | 允许知识库与助手开启 `platform_shared` 跨租户共享 | 共享知识库会穿透 Milvus 原生 `tenant_id` 分区键与 `[B85]` 单租户过滤器；共享助手易导致部门/私有知识库通过助手跨租户隐式泄露 |
| **助手绑定知识库权限策略** | 以“助手作者授权”替代调用人权限（能力委托读取私有库） | 当知识库事后收紧为 `PRIVATE` 或指定部门时，已绑定该库的宽可见性助手会演变为长期越权提权后门 |
| **配额策略表删除语义** | 沿用 `BaseFullEntity` 软删除（`deleted = 0/1`） | 员工配额经常经历“个性覆写 ➔ 恢复默认 ➔ 再次覆写”，软删会导致 `(tenant_id, scope_type, target_user_id, model_id, deleted)` 唯一索引二次碰撞 |
| **轻量无外部向量库与多库适配** | 退回易失 `InMemoryEmbeddingStore` 或强制助手只能绑定同维度知识库 | `InMemoryEmbeddingStore` 服务重启即丢向量；强制同维模型会锁死企业平滑引入新旧多代嵌入模型的能力 |
| **对话记忆与语义缓存** | 双写开启 Redis `ChatMemoryManager` 并默认开启 `AiSemanticCache` | 双写会在重新生成与中断取消时与 `ext_ai_message` 产生历史漂移；语义缓存缺乏检索权限与动态系统提示词隔离维度，极易引发跨权限串答 |
| **模型探活与 Milvus 装配** | 开放传入任意 URL 的在线测试接口，或默认启用 `MilvusLangChain4jAutoConfiguration` | 开放未入库 URL 测试将直接形成 SSRF 端口探测代理；默认启用单集合 `@Primary` 会在无 Milvus 环境下劫持启动探针且无法承载多维知识库 |

---

## 4. 关联后果与约束

1. **共享内核与宿主守卫增量**：`ateng-solid-common` 新增 `spi/ai`（`SolidAiService`、`NoopSolidAiService`、`AiCommonAutoConfiguration` 及纯序列化命令/结果，全部枚举严禁实现 `IBaseEnum`）；三壳审计排除表追加 `apiKey`/`customHeaders`/`customHeadersJson`；`ArchitectureGuardTest` 与 `ResultCodeSegmentTest` 纳入 `ateng-solid-ext-ai` 隔离、非 Controller 禁 `jakarta.servlet`/`StpUtil` 与 `123000~123999` 号段守卫。
2. **单模块、10 表配额与多仓配置协同**：`ateng-solid-ext-ai` 同源装配至 `bootstrap` 与 `cloud-system`（`requiresExtensions: []`，Flyway `ext_ai` 顺位 `220`、6 软删资产表 + 4 无软删物理表、`62000~62999` 5 子菜单 11 权限、`123001~123026` 错码）；`cloud-gateway` 与 Nacos 三处新增 `solid-ext-ai-stream`（`order: -10`, `300s`, 吃透 `[C25]`）与 `solid-ext-ai`（`60s`）；`extensions-manifest.mjs` 新增 `id: 'ai'` 与已登记的 `SHARED_FOUNDATION_ASSETS` `document`（`owners: ['ai', 'document']`）共同保护 `ateng-boot-document` 单裁留存/双裁净除；`e2e/` 新增纯 Node 多协议 `openai-mock-server.ts`。
3. **底座前置门禁**：`B82`~`B86`（`#1266`~`#1270`）、`C25`（`#226`）与 `U42`~`U43`（`#413`~`#414`）均已在隔离副本刷新至本地 `-SNAPSHOT` / Yalc 并完成验真；合入 `main` 与正式发版前须锁回三底座递进正式版本号。
