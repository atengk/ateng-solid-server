# ateng-solid-ext-document

文档模板套打、双域视觉印章与 PDF 安全治理可插拔扩展上下文（`extensionId = "document"`，单轨双库 Flyway 模块 `ext_document` 顺位 `230` 建 3 张租户隔离表与 `63000 ~ 63012` 菜单权限种子，专属错误码段 `124001 ~ 124022`）。向内实现并注册 [`ateng-solid-common`](../ateng-solid-common/CONTEXT.md) 声明的 [`SolidDocumentService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/document/SolidDocumentService.java) 文档服务边界契约，通过 `ExtDocumentEnvironmentPostProcessor` 执行与远期 AI 扩展共享的布尔 OR 开关推导并物理锁死 `SpringEL`。

## Language

- **文档服务口（Document Service SPI）**：定义于公共层的纯抽象文档套打、格式转换与 PDF 治理边界（含缺省 `NoopSolidDocumentService` 安全退避空实现），向内核及行业扩展开放无底层库与无 Servlet 依赖的生成与保护契约。
  _Avoid_：让业务模块或其它扩展直接依赖 `ateng-boot-document` 底层模板引擎类，或越界耦合 `ateng-solid-ext-document` 持久层服务。

- **文档模板（DocTemplate）**：租户内以不可变编码标识、严格禁用表达式执行引擎并以显式 `fieldSchemaJson` 绑定表格循环与受权印章引用的标准化 `.docx`（`WORD_DOCX`）或表单 `.pdf`（`PDF_FORM`）套打蓝图；覆写文件单调递增 `templateRevision` 并在事务提交后异步安全清理旧对象。
  _Avoid_：开启 `SpringEL` 脚本求值、在参数中直传外部图片 HTTP URL（SSRF 风险）或原地无痕覆写文件覆盖历史版本号。

- **平台共享模板（Platform Shared Template）**：仅由平台默认零租户（`workTenantId == 0L`）显式标记共享、向业务租户只读开放消费或一键克隆至本租户二次演进的公共模板资产（超管切入非零租户观察态禁止设置共享，普通租户修改或删除原模板返回 `124006`）。
  _Avoid_：允许普通租户修改或删除平台原模板，或在非零观察态下提权标记 `platform_shared = 1`。

- **视觉印章（Visual Seal）**：按租户企业公章（`TENANT_PUBLIC`，`owner_user_id = 0`）与个人绝对隐私签名章（`PERSONAL`，`owner_user_id = currentUserId`）双域隔离托管的 `PNG`/`WEBP` 栅格印章资产，严格用于 PDF 版式可视化盖章；他人（含租户管理员与平台超管）绝不可读取、预览或代用他人个人印章（越权返回 `124010`），严禁跨租户共享。
  _Avoid_：法定电子签章、CA/PKCS#7 数字签名、伪造电签效力、允许 SVG/HTML 伪装上传，或允许管理员窥视他人个人印章。

- **固定安全治理管道（Fixed Security Governance Pipeline）**：按「源口令解开 ➔ 表单展平 ➔ 物理涂黑并剥离元数据 ➔ 视觉盖章 ➔ 防泄密水印 ➔ 256-AES 加密」不可逆拓扑顺序执行的一次性 PDF 保护编排管道，并将移除口令输出明文拆为独立高危权限 `PDF_DECRYPT`。
  _Avoid_：允许自由重排顺序导致涂黑覆盖后置水印印章，或把高危去密混入普通保护按钮。

- **三档正交归档台账（Three-Tier Orthogonal Archive Ledger）**：区分 `TRIAL_TEMP`（24h）、`STANDARD`（7d）与 `PERMANENT`（永不自动清理）的不可篡改文档台账 `ext_doc_record`；产物存放在 6 分层对象键前缀下，过期清扫仅删存储对象并置 `artifact_cleaned = 1`，打印审计仅以原子只追加观测列维护计数与末次打印人/时间，均不篡改历史归档与执行终态。
  _Avoid_：删除或改写历史台账行状态，或在对象键中使用 `.tmp` 伪扩展名及混用同一前缀导致误删永久归档文件。

- **打印预设与打印防重审计（Print Preset & Print Audit）**：模板级声明默认纸张、方向、边距、默认份数与可选打印份数硬上限（`maxPrintCount`）的版式预设，配合单据记录级原子累加打印份数回执（权限严格对齐预览/下载且拒收已清理产物），兼顾软防重提醒与重要凭证可选硬限拦截。
  _Avoid_：绕过 `download-any` 跨人上报他人单据打印回执、放行已清理产物伪造打印记录，或以非原子读改写突破打印次数上限。

## Boundaries

- **向内允许依赖**：`ateng-solid-common`、`ateng-solid-system-api`（仅 `RemotePermissionService`、`RemoteExtensionService` 等纯契约）、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken`、`ateng-boot-flyway`、`ateng-boot-storage`、`ateng-boot-excel`、`ateng-boot-document` 及可选 `ateng-boot-redis`（`prod` 强制就绪 `StringRedisTemplate`）。
- **绝对禁止依赖**：`ateng-solid-system` 实现、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任何 sibling `ext-*` 模块（严格 `requiresExtensions: []`）、`org.springframework.expression..`、`@Value`、`@RefreshScope` 与字段注入；非 `controller` 包禁止依赖 `jakarta.servlet..` 或 `LoginHelper`/`StpUtil`。
- **生产红线与隐私底线**：无论扩展开关状态如何永久锁死 `spring-el-enabled = false`；`prod` 启用态强制校验宿主机可用 CJK 字体、无明文凭据 Gotenberg URI（若启用转换）与 `StringRedisTemplate`；监听 `UserDeletedEvent` 自动逻辑删除离职用户全部个人印章并清理图片对象。
