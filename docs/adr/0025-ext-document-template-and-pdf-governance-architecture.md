# ADR-0025: 文档模板套打与 PDF 治理扩展 (`ext-document`) 安全管道、隔离模型与共享裁剪架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-17`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-ext-document`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P2) 总蓝图](../../../docs/specs/phase2-wave3-p2-extensions-blueprint.md) · [`Spec 10B` 详细实施规格](../../../docs/specs/phase2-wave3-spec10b-document.md) · [P2-2 文档模板套打与 PDF 治理三底座调研](../../../docs/specs/_research/phase2-wave3-p2-document-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#272`](https://github.com/atengk/ateng-solid/issues/272) · [`#279`](https://github.com/atengk/ateng-solid/issues/279) · [`atengk/ateng-boot#1238` (`B67`)](https://github.com/atengk/ateng-boot/issues/1238) · [`#1262`~`#1265` (`B78`~`B81`)](https://github.com/atengk/ateng-boot/issues/1262) · [`atengk/ateng-cloud#225` (`C24`)](https://github.com/atengk/ateng-cloud/issues/225) · [`atengk/ateng-ui#411`~`#412` (`U40`~`U41`)](https://github.com/atengk/ateng-ui/issues/411)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P2) 第二波扩展 **`ext-document`**（文档模板套打与 PDF 治理）详细实施规格（`Spec 10B`）时，面向 `ateng-boot-document`、`ateng-cloud-gateway`、`ateng-solid-server`、双轨管理端与 `scripts/customize` 识别出以下高风险安全、法规边界与基础设施耦合约束：

1. **模板表达式 RCE、外部 URL SSRF 与 OOXML/PDF 防爆风险**：后台允许租户管理员上传 `.docx`/`.pdf` 模板并动态绑定图片/印章与循环块；若开放 `SpringEL`、允许套打入参传入外部 HTTP 图片 URL 或放行无边界压缩包与百页光栅化涂黑，将在渲染线程引发远程代码执行、内网 SSRF 或 512MB 容器 OOM 崩溃（底座 `[B80]` 已补齐 `ZipSecureFile`、最大页数保护与元数据剥离）。
2. **法定电子签界限与个人印章隐私隔离**：管理后台仅提供版式辅助性质的视觉盖章，绝不具备法定 CA/PKCS#7 数字签名效力；同时企业公章可全租户调用，而个人签名章属高度敏感个人身份资产，不可跨租户共享或允许管理员/超管查看代用。
3. **组合 PDF 治理顺序冲突与「去密」权限失控风险**：若在物理涂黑之后再加盖视觉印章或先加印水印再执行涂黑光栅化，将造成印章/水印被涂黑毁损或涂黑失效；同时移除 PDF 密码保护输出明文（`DECRYPT`）属不可逆泄密高危操作，不可与常规水印/盖章混合授权。
4. **大 PDF 输入与全局 `5MB` Multipart / Nginx `15m` 限额及永久归档清理冲突**：工作台须接收 `<= 20MB` PDF 且支持可视化定位页图，若混入通用 `artifact` 存储前缀或放宽全局 Multipart 上限，不仅破坏容器安全边界，还可能在 `[B67]` TTL 清扫时误删 `PERMANENT` 永久归档合同。
5. **双轨零凭据预览与 `ateng-boot-document` 跨扩展共享裁剪**：若通过 URL Query 拼接 `satoken-admin` 供 `<iframe>` 预览，将在日志/历史/Referer 暴露凭证；同时 `ateng-boot-document` 将由 `ext-document`（`Spec 10B`）与 `ext-ai`（`Spec 10D`）共同消费，需提前固化共享引用计数与双向开关推导。

---

## 2. 核心架构决策

### 2.1 永久禁 `SpringEL`、`sealId` 绑定防 SSRF 与模板共享/印章绝对隔离

- **决策**：
  1. **永久关闭表达式执行**：通过 `ExtDocumentEnvironmentPostProcessor` 无论扩展是否启用均锁死 `ateng.boot.document.word.spring-el-enabled = false` 与 `spring-el-strict = false`；`.docx` 模板依据 `fieldSchemaJson` 声明的 `renderKind`（`TEXT`/`IMAGE`/`FLOATING_SEAL`/`LOOP_ROW`/`LOOP_COLUMN`/`CONDITION`）动态组装 `poi-tl` 安全策略，覆盖非预设列表与浮动印章标签名；
  2. **防 SSRF 与双域隔离**：`IMAGE`/`FLOATING_SEAL` 与治理盖章仅接受授权校验通过的 `sealId`（由服务端直读 `StorageOperations` 字节），严禁入参传入外部 URL；`ext_doc_template` 允许仅在 `workTenantId == 0` 时标记 `platform_shared = 1`（租户可只读套打或一键克隆为本租户副本），而 `ext_doc_seal` **绝对禁止 `platform_shared`**；
  3. **个人印章防撞车与绝对隐私**：`ext_doc_seal` 引入 `owner_user_id`（`TENANT_PUBLIC` 恒 `0`、`PERSONAL` 为归属用户 ID）并建立唯一索引 `uk_ext_doc_seal_owner_code_del (tenant_id, seal_scope, owner_user_id, seal_code, deleted)`；物理禁止管理员与平台超管查看他人 `PERSONAL` 原图或代用盖章，并监听 `UserDeletedEvent` 自动逻辑删并清除图片文件；所有印章 UI 与接口强制声明非法定 CA 电签。

### 2.2 固定安全治理管道、独立 `DECRYPT` 权限与口令全局排除

- **决策**：
  1. **确定性 6 步安全管道**：单次治理请求（`POST /govern/execute`）强制按 **`源口令解开 ➔ AcroForm 展平 ➔ 物理涂黑（含剥离 Info/XMP）➔ 视觉盖章（坐标/关键字/骑缝，`[B79]` 旋转页坐标）➔ 防泄密物理水印（`[B78]` CJK 子集嵌入）➔ 256-AES 加密`** 顺序一次流式执行；水印宏仅注入会话非敏感快照且限长 `<= 200` 字，自定义字体路径仅允许服务端 YAML 配置；
  2. **独立高危去密与口令脱敏**：将去密拆为独立接口 `POST /govern/decrypt` 与高危权限 `ext:document:govern:decrypt`（`63008`）；三壳 `operate-log.default-exclude-params` 追加 7 个 PDF 口令字段，`ext_doc_record.params_snapshot_json` 剥离全部口令后落库。

### 2.3 大 PDF 三模上传一步消费与可控批量套打边界

- **决策**：
  1. **大 PDF（`<= 20MB`）不放宽全局 Multipart**：复用 `ext-task-center` / `ext-workflow` 三模自适应上传一步消费范式（`upload-init` + `upload-parts` `SERVER_PROXY` 单片 `<= 4MB` 原始二进制流），在可视化页图或提交治理瞬间执行四步原子消费（抢占令牌 ➔ 合并 ➔ 核字节 ➔ `8KB` `%PDF-` 魔数与 `<= 50` 页拦截）；同时支持对既有未清理 PDF `DocRecord` 发起二次治理生成全新记录（记录 `source_record_id`）；
  2. **同步/可选异步批量与禁口令红线**：批量套打支持 JSON 行数组与 `.xlsx`/`.csv` 表头匹配；`SolidAsyncTaskSubmitter#isAvailable()` 为 `false` 时走同步打包 ZIP（上限 `<= 20` 份），为 `true` 时开放异步任务 `ext_doc_batch_render`（上限 `<= 200` 份），**且异步批量严格禁止传递 PDF 加密口令**以防明文口令落入异步任务参数表。

### 2.4 三档正交归档台账、6 分层对象键与零凭据同源预览流

- **决策**：
  1. **三档正交归档与 `download-any`**：`ext_doc_record` 仅作只读不可篡改台账，区分 `TRIAL_TEMP`（`24h`）、`STANDARD`（`7d`）与须专门授权 `ext:document:record:permanent`（`63012`）才可指定的 `PERMANENT`；每日 `03:55` 分布式锁任务仅清到期非永久产物并置 `artifact_cleaned = 1`（不改台账状态），按 `recordRetentionDays` 分批归档非永久旧记录，**`PERMANENT` 产物与台账双永存**；跨人预览/下载强制独立校验 `ext:document:record:download-any`（`63011`）并记 `@OperateLog`；
  2. **6 分层对象键隔离防 `B67` 误删**：严格划分为 `doc/template/`、`doc/seal/`、`doc/tmp-input/`、`doc/artifact/trial/`、`doc/artifact/standard/` 与 `doc/artifact/permanent/`（保留真实小写扩展名，无 `.tmp` 伪后缀），仅允许 `doc/tmp-input/`、`doc/artifact/trial/` 与 `doc/artifact/standard/` 接入 `[B67]` 前缀孤儿清理，`doc/artifact/permanent/` 永久免疫；
  3. **零凭据同源预览与 `[C24]` 栅格穿透**：在线预览与单页栅格定位图（`DPI <= 150`）统一走后端鉴权流（`inline` + `no-store` + `SAMEORIGIN`），严禁 URL Query 携带令牌（VBen 端以 `Blob -> createObjectURL -> <iframe>` 原生预览打印并即时销毁 URL；自研端异步拆包 `@atengk/file-viewer-vue` + 轻量 `@atengk/print-vue`，构建期自动同步 `public/file-viewer/` 写入 `.gitignore` 并配 Nginx `try_files $uri =404`）；下载签发 `5m` 短链。

### 2.5 `common/spi/document`、`ateng-boot-document` 共享提前升格与加固可选 Gotenberg

- **决策**：
  1. `ateng-solid-common` 新增零底座/Servlet 依赖的 `SolidDocumentService` 与 `Noop` 自动装配；
  2. 本期即在 `scripts/customize/extensions-manifest.mjs` 新增 `SHARED_FOUNDATION_ASSETS` `document`（`owners: ['ai', 'document']`，`DOCUMENT_SHARED_DEP` / `DOCUMENT_SHARED_CFG`），`ExtDocumentEnvironmentPostProcessor` 通过纯字符串键对 `ext.document.enabled || ext.ai.enabled` 做幂等布尔 OR 推导 `ateng.boot.document.enabled`，避免 `Spec 10D` 落地时二次返工；
  3. 默认 `gotenberg.enabled = false`（严禁捆绑无头 LibreOffice），Compose 以 `EXT:DOCUMENT_COMPOSE` + `profiles: ["document-convert"]` 挂载关闭 Chromium 路由（`--chromium-disable-routes=true`）的 `gotenberg/gotenberg:8`；`ExtDocumentProdFailFastGuard` 在 `prod + enabled=true` 强校可用 CJK 字体、合法无明文凭据 Gotenberg URL 与 `StringRedisTemplate`。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **模板表达式与图源** | 开启 `SpringEL` 或允许套打参数传入 HTTP 图片 URL | 存在严重的模板注入 RCE 与服务端内网探测 SSRF 风险 |
| **印章可见与共享模型** | 允许平台共享印章，或允许租户管理员在列表查看/代用员工个人签名章 | 印章涉及公信归属与个人隐私合规，混用或跨人代用存在极高伪造越权风险 |
| **PDF 治理编排方式** | 由前端任意编排动作执行顺序，或将去密与常规保护合并为同一权限 | 顺序错位会导致涂黑覆盖印章/水印或元数据残留；去密是降级防泄密的不可逆操作，必须独立授权与强审计 |
| **产物存储键布局** | 所有产物统一放入 `doc/artifact/{tenantId}/` 同一前缀并依赖数据库状态清理 | 编程式前缀清理 `[B67]` 无法区分 `PERMANENT` 与 `TRIAL_TEMP`，极易引发永久合同文件被定时任务误删 |
| **前端安全预览通道** | 在 `<iframe>` `src` URL Query 中附带 `satoken-admin` 令牌直连后端 | 令牌将在网关/浏览器历史/Referer 中明文泄漏，且违反本仓请求头鉴权与 CORS 基线 |
| **大 PDF 与批量异步** | 直接耦合 `ext-file`/`ext-task-center` 实现模块，或将全域 Multipart 放宽至 50MB | 违反 `requiresExtensions: []` 零跨扩展强耦合原则，放宽全域 Multipart 易引发慢请求与堆溢出风险 |

---

## 4. 关联后果与约束

1. **共享内核与宿主机配置增量**：`ateng-solid-common` 新增 `spi/document` 与 `DocumentCommonAutoConfiguration`；三壳审计排除表追加 7 个 PDF 口令字段；两启动壳及 Nacos 引入 `DOCUMENT_SHARED_DEP` / `DOCUMENT_SHARED_CFG` 与 `DOCUMENT_DEP` / `DOCUMENT_CFG`；`cloud-gateway` 与 Nacos 模板新增单路由 `solid-ext-document`（`60s`）；`ArchitectureGuardTest` 与 `ResultCodeSegmentTest` 纳入 `ext-document` 与 `124000~124999` 守卫。
2. **单模块与多端扩展边界**：`ateng-solid-ext-document` 独占 Flyway `230`（双库 3 表）、`63000 ~ 63012` 种子与 `124001 ~ 124022` 错误码；`scripts/customize/extensions-manifest.mjs` 提前登记 `SHARED_FOUNDATION_ASSETS` `document`（`owners: ['ai', 'document']`）与 `OFFICIAL_EXTENSIONS` `document`；自研端异步拆包接入 `@atengk/file-viewer-vue` 与轻量 `@atengk/print-vue` 并补齐 `.gitignore`/`prebuild`/Nginx 404 防回退，VBen 端保持零 `@atengk/*` 以原生 `Blob -> <iframe>` 对称实现。
3. **底座前置门禁**：`B67`（`#1238`）、`B78~B81`（`#1262~#1265`）、`C24`（`#225`）与 `U40~U41`（`#411~#412`）均已在隔离副本无痕刷新至本地 `-SNAPSHOT` / Yalc 并完成验真；合入 `main` 与正式发版前须锁回递进正式版本号。

---

## 5. 演进注记

### 2026-12-30 · 第五阶段 `Spec 13A` 修订（模板打印预设与单据打印防重审计）

为支撑跨平台桌面工作台本机原生 PDF 直打与凭证防重管控，对 §2.4「只读不可篡改台账」边界做出受控增补：

1. **模板级打印预设**：`ext_doc_template` 新增 `print_preset_json`（纸张尺寸、方向、毫米边距、默认份数与可选 `maxPrintCount` 打印份数硬上限，默认 `null` 不限），双轨管理端模板表单以折叠区 1:1 维护。
2. **只追加运行态打印观测列**：`ext_doc_record` 新增 `print_count`、`last_printed_at`、`last_printed_by`，与既有的 `artifact_cleaned` 同属**只追加运行态观测列**，绝不改写历史执行终态、产物哈希或归档策略；`POST /admin/ext/document/records/{id}/print-audit` 权限严格对齐 `requireAccessibleArtifactRecord`（仅创建人本人或持 `ext:document:record:download-any`），对 `artifact_cleaned = 1` 的已清理产物直接拒收，支持上报 `copies`（`1..99`，默认 `1`）与脱敏 `printerName`（`<= 128` 记入 `@OperateLog`），并通过单条原子条件 SQL 累加份数且在配置 `maxPrintCount` 时执行硬上限拦截。
