# ateng-solid-ext-ai

AI 知识库、多模型加密托管、单表多行版本化提示词与企业助手可插拔扩展上下文（`extensionId = "ai"`，单轨双库 Flyway 模块 `ext_ai` 顺位 `220` 建 10 张租户隔离表及 `62000 ~ 62503` 菜单权限种子，专属错误码段 `123001 ~ 123026`）。通过 `ExtAiEnvironmentPostProcessor` 执行与 `ext-document` 对称的共享文档底座布尔 OR 推导、最高优先级永久锁死 `SpringEL = false` 与 `ateng.boot.milvus.langchain4j.enabled = false`；现已落地模型管理、版本化提示词与双模 RAG 知识库引擎全闭环。

## Language

- **AI 服务口 (AI Service SPI)**：定义于 `ateng-solid-common` 的纯 Java 抽象对话、知识检索与提示词渲染边界（含缺省 `NoopSolidAiService` 空实现），向内核及行业扩展开放零 AI SDK 依赖的集成边界。
  _Avoid_：在核心模块或其他扩展中直接依赖 `ateng-boot-ai`、`ateng-boot-milvus` 或跨模块注入 `ext-ai` 内部服务。

- **平台只读共享模型 (Platform Shared AI Model)**：由平台默认零租户非观察态（`ownerTenantId == 0 && workTenantId == 0`）托管并显式标记 `platform_shared = 1` 向全平台租户只读开放的模型配置资产；业务租户仅能按只读消费，严禁编辑、删停、探活或克隆导出加密凭据（违者返回 `123005`）。
  _Avoid_：将平台模型明文或密文密钥克隆到业务租户表、允许观察态设共享或直接回传 `apiKey` / `customHeaders` 明文。

- **版本化提示词 (Versioned Prompt)**：在单表 `ext_ai_prompt` 内按同一 `(tenant_id, prompt_code)` 递增 `version_no` 托管多行 `DRAFT` / `CANARY` / `PROD` 记录的提示词资产；同编码通过 `FOR UPDATE` 行锁保证至多唯一一行 `PROD`，支持一键切流与历史回滚、`DRAFT` 物理删除防碰撞、平台模板一键克隆至本租户及被启用助手引用删空保护（`123010`）。
  _Avoid_：原地覆盖已发布 `PROD` 正文或用逻辑删除清理草稿行导致同版本唯一索引碰撞。

- **双模有界 RAG 知识库 (Dual-Mode Bounded RAG Knowledge Base)**：绝对租户隔离且严禁跨租户 `platform_shared`，支持 `ALL_TENANT` / `SPECIFIED_DEPT_ROLE` / `PRIVATE` 三档可见性；创建时锁定 `retrieval_mode`（`HYBRID` / `BM25_ONLY`）及嵌入模型维度快照（就地禁止改换模型，换模必须通过 `index_version + 1` 异步重建并在完成后原子切换）。默认 `db` 模式持久切片与小端 `float32[]` 向量至 `ext_ai_kb_chunk` 并通过 `DbBoundedVectorIndexCache`（单库上限 20,000、节点总预算 100,000 LRU + 600s TTL）按需懒加载恢复；可选 `milvus` 模式按 `ext_ai_kb_d{dim}_v{ver}` 动态建表并默认开启 `tenant_id` 分区键；支持异构多库按 `(mode, embeddingModelId)` 分组向量化 + RRF 合并 + OpenAI/DashScope 重排。
  _Avoid_：允许知识库设 `platform_shared`、全表无界加载全部租户切片引发 OOM、跳过重建流程就地修改维度模型或在未重算向量时直接返回陈旧命中。

- **三模文档摄取与 5 分钟租约自愈 (Three-Mode Upload & Lease-Bounded Ingestion)**：复刻 `PRESIGNED_SINGLE` / `PRESIGNED_MULTIPART` / `SERVER_PROXY`（4MB/片）上传协议与原子 Lua/内存一步消费，严检 20MB 上限、8KB 魔数、OOXML Zip 炸弹与同库 SHA-256 防重（`123013`），严格区分 24h 孤儿暂存前缀 `ext-ai/tmp/`（保留真实小写扩展名）与永久归档前缀 `ext-ai/kb/`；显式禁用视觉多模态转述并通过有界线程池推进 `PENDING -> INDEXING -> READY/FAILED` 与 5 分钟租约巡检超时翻 `FAILED`（仅允许人工手动重试，严禁自动死循环重跑）。
  _Avoid_：使用 `.tmp` 伪扩展名绕过 MIME 规则、将 `ext-ai/kb/` 纳入定时清理、或针对超时/失败文档做后台无限重试。

- **只写掩码凭据与 SSRF 双检 (Write-Only Masked Credential & Dual SSRF Guard)**：写入/更新模型时对密钥与附加请求头采用 `StrictEncryptTypeHandler` 加密持久化，列表与详情仅返回不可逆掩码 `apiKeyMasked` 与键名 `customHeaderKeys`（更新留空或回传掩码哨兵保留旧密文）；保存期与运行期均经 `AiEndpointSsrfGuard` 拦截私网、回环、云元数据与未授权内网地址（`123004`），探活仅面向已落库模型 ID 且强限 `10` 秒超时。
  _Avoid_：开放传入任意未保存 URL 的裸探活接口、在操作日志 `sys_oper_log` 留下 `apiKey`/`customHeaders` 明文或未回收被驱逐旧模型的 `OkHttpClient` 连接池。

## Boundaries

- **向内允许依赖**：`ateng-solid-common`、`ateng-solid-system-api`（纯契约）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken`、`ateng-boot-flyway`、`ateng-boot-storage`、`ateng-boot-document`、`ateng-boot-excel`、`ateng-boot-ai`、`ateng-boot-milvus` 及可选 `ateng-boot-redis`。
- **绝对禁止依赖**：`ateng-solid-system` 实现、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任何 sibling `ext-*` 模块（`requiresExtensions: []`）、`@Autowired`/`@Resource` 字段注入、`@Value`/`@RefreshScope` 与 `@Anonymous` 端点；非 `controller` 包禁止依赖 `jakarta.servlet..` 与 `LoginHelper`/`StpUtil`。
- **双态与生产红线**：同源挂入 `bootstrap` 与 `cloud-system`，绝不挂入 `cloud-auth`；`ext-ai` 关闭态零装配、零建表、零菜单、零巡检定时；`prod` 启用态强校验主加密密钥、分布式 `StringRedisTemplate`、Milvus 显式地址及白名单非通配无云元数据红线。
