# ateng-solid-ext-document 文档模板套打与 PDF 治理模块

本模块是 `ext-document`（基于 `ateng-boot-document` 与 `ateng-boot-storage` 直连封装、零耦合 `ext-file`）在双态（单体 `bootstrap` 与分布式 `cloud-system`）共享业务内核下的**全功能主实现、单轨双库 Flyway 迁移（顺位 `230`）、5 控制器 30 端点（全部 `/admin/ext/document/**` 零匿名白名单）、双域视觉印章隐私隔离与固定 6 步 PDF 安全治理引擎**；明确裁出法定 CA / PKCS#7 密码学数字签名与 JVM 捆绑无头 LibreOffice（Word 转 PDF 仅对接可选外置加固 Gotenberg），并通过 [`SolidDocumentService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/document/SolidDocumentService.java) 面向内部业务域与行业扩展开放零 Servlet / 零引擎耦合的生成与治理契约。

---

## 0. 对外契约与能力全景速查矩阵

| 控制器 / 能力域 | 路由前缀 / 载体 | 端点数 / 方法数 | 核心权限 / 门控 | 设计约束与安全红线 | 实现与测试锚点 |
| :--- | :--- | :---: | :--- | :--- | :--- |
| 运行时能力与安全限额探测 | [`DocCapabilityController`](./src/main/java/io/github/atengk/solid/ext/document/controller/DocCapabilityController.java) (`/admin/ext/document/capabilities`) | 1 | `ext:document:template:query` OR `ext:document:govern:execute` | 探测外置 Gotenberg 可用性、异步批量开关、uploadMode 与 5MB/2MB/20MB/50 页/150DPI 限额及合规声明 | [`DocCapabilityService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocCapabilityService.java)<br/>[`ExtDocumentTemplateAndSealIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtDocumentTemplateAndSealIntegrationTest.java) |
| 文档模板管理与套打 | [`DocTemplateController`](./src/main/java/io/github/atengk/solid/ext/document/controller/DocTemplateController.java) (`/admin/ext/document/templates`) | 12 | `ext:document:template:{query,manage,render}` | 永久锁死 `SpringEL=false`、OOXML Zip 炸弹防爆、仅 `sealId` 防 SSRF（`124005`）；平台共享模板（`platform_shared=1`）只读与一键克隆（禁改删 `124006`）；同步 `<=20`/可选异步 `<=200`（禁口令 `124019`） | [`DocTemplateService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocTemplateService.java)<br/>[`DocTemplateRenderService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocTemplateRenderService.java) |
| 双域视觉印章素材 | [`DocSealController`](./src/main/java/io/github/atengk/solid/ext/document/controller/DocSealController.java) (`/admin/ext/document/seals`) | 7 | `ext:document:seal:{query,personal,manage}` | 限 2MB 内 `PNG`/`WEBP` 魔数校验（拒伪装 SVG `124011`）；严禁跨租户 `platform_shared`；他人 `PERSONAL` 印章绝对隐私（管理员亦不可窥视 `124010`）；监听 `UserDeletedEvent` 自动清理 | [`DocSealService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocSealService.java)<br/>[`ExtDocumentUserDeletedListener`](./src/main/java/io/github/atengk/solid/ext/document/listener/ExtDocumentUserDeletedListener.java) |
| 大 PDF 三模上传与 6 步治理 | [`DocGovernController`](./src/main/java/io/github/atengk/solid/ext/document/controller/DocGovernController.java) (`/admin/ext/document/govern`) | 5 | `ext:document:govern:{execute,decrypt}` | `AUTO` / `SERVER_PROXY` 三模上传与一步原子消费（重放拦截 `124012`）；`<=50` 页上限（`124014`）；源口令仅走 `X-Pdf-Password` 请求头；固定 6 步管道 + 独立高危 `DECRYPT` | [`DocGovernService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocGovernService.java)<br/>[`PdfGovernancePipelineEngine`](./src/main/java/io/github/atengk/solid/ext/document/engine/PdfGovernancePipelineEngine.java) |
| 归档台账与零凭据预览流 | [`DocRecordController`](./src/main/java/io/github/atengk/solid/ext/document/controller/DocRecordController.java) (`/admin/ext/document/records`) | 5 | `ext:document:record:{query,list-all,download-any,permanent}` | 只读不可篡改台账，剥离敏感口令快照；默认仅查本人（跨人隔离 `124020`）；`inline`/`attachment` 预览流带 `no-store`/`nosniff`/`SAMEORIGIN`；已清理返回 `124021`；5m 预签名短链 | [`DocRecordService`](./src/main/java/io/github/atengk/solid/ext/document/service/DocRecordService.java)<br/>[`ExtDocumentRenderGovernAndCleanupIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtDocumentRenderGovernAndCleanupIntegrationTest.java) |
| 内部 SPI、环境联动与生产防线 | [`SolidDocumentService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/document/SolidDocumentService.java) · [`ExtDocumentEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/document/env/ExtDocumentEnvironmentPostProcessor.java) · [`ExtDocumentProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/document/guard/ExtDocumentProdFailFastGuard.java) | 5 SPI + 3 守卫 | `@ConditionalOnProperty(enabled=true)` | `ext.document \|\| ext.ai` 布尔 OR 推导 `ateng.boot.document.enabled` 并在最高优先级锁死 `spring-el-enabled=false`；`prod` 强制检可用 CJK 字体、无明文凭据 Gotenberg URI 与 `StringRedisTemplate` | [`ExtDocumentEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/document/env/ExtDocumentEnvironmentPostProcessorTest.java)<br/>[`ExtDocumentProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/document/guard/ExtDocumentProdFailFastGuardTest.java) |

---

## 1. 模块定位、表结构与权限种子

- **双态装配边界**：通过 [`ExtDocumentAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/document/autoconfigure/ExtDocumentAutoConfiguration.java) 声明 `@AutoConfiguration(beforeName = "io.github.atengk.solid.common.autoconfigure.DocumentCommonAutoConfiguration", afterName = {"com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration", "io.github.atengk.boot.document.autoconfigure.AtengDocumentAutoConfiguration"})`，同时装配于单体 `ateng-solid-bootstrap` 与分布式 `ateng-solid-cloud-system`；停用或裁剪时自动回退为 `common` 模块 [`NoopSolidDocumentService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/document/NoopSolidDocumentService.java)。
- **共享底座与裁剪围栏**：`ateng-boot-document` 由根工作区白标裁剪清单 `SHARED_FOUNDATION_ASSETS` 的 `document` 资产项托管（`owners: ['ai', 'document']`，标记 `DOCUMENT_SHARED_DEP`），仅当全部拥有者均被裁剪时方才剥离底座依赖。
- **租户套餐门控描述符**：`extensionId = "document"`，`exposeBeforeLogin = false`，`isMonolithOnlyForFrontend = false`，`isTenantPackageGated = true`。
- **单轨双库 Flyway 迁移**（顺位 `230` = `ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 130`，默认模块名 `ext_document`）：
  - MySQL 脚本：[`V1.0.0__ext_document_init.sql`](./src/main/resources/db/migration/ext_document/mysql/V1.0.0__ext_document_init.sql)
  - PostgreSQL 脚本：[`V1.0.0__ext_document_init.sql`](./src/main/resources/db/migration/ext_document/postgresql/V1.0.0__ext_document_init.sql)

### 1.1 数据库 3 张租户隔离表模型

| 表名 | 职责定位 | 关键索引与设计约束 |
| :--- | :--- | :--- |
| `ext_doc_template` | 文档中心多租户模板定义表 | `(tenant_id, template_code, deleted)` 唯一；`template_code` 与 `template_type` 创建后不可变；`platform_shared=1` 仅允许 `tenant_id=0` 平台租户设定；`template_revision` 随覆写上传单调递增；`field_schema_json` 固化循环表/浮动印章绑定元数据 |
| `ext_doc_seal` | 文档中心双域视觉印章素材表 | `(tenant_id, seal_scope, owner_user_id, seal_code, deleted)` 唯一；严禁跨租户共享；`TENANT_PUBLIC` 恒定 `owner_user_id=0`，`PERSONAL` 锁定归属人本人；实测写入 `image_width`/`image_height` 与 `default_width_pt`/`default_height_pt` |
| `ext_doc_record` | 文档生成与治理只读不可篡改归档台账表 | 全局唯一 `record_no`；记录操作类型（`TEMPLATE_RENDER` / `TEMPLATE_TRIAL` / `BATCH_RENDER` / `DOCX_TO_PDF` / `PDF_GOVERN` / `PDF_DECRYPT`）；三档正交保留策略（`TRIAL_TEMP`/`STANDARD`/`PERMANENT`）；`params_snapshot_json` 经 `DocumentParamsSanitizer` 剥离明文口令；清理仅置 `artifact_cleaned=1` 绝不篡改 `status` |

### 1.2 菜单与权限码种子（`63000 ~ 63012`，`platform_only = 0`）

| 菜单 ID | 类型 | 路由 / 权限标识 | 名称 | 说明 |
| :---: | :---: | :--- | :--- | :--- |
| `63000` | `C` | `/ext/document`（`component: ext/document/index`） | 文档中心 | 挂于 `2000 基础配置` 目录，受租户套餐门禁管控 |
| `63001` | `F` | `ext:document:template:query` | 模板查询 | 模板分页、详情查询与能力探测 |
| `63002` | `F` | `ext:document:template:manage` | 模板管理 | 新增、编辑、覆写文件、克隆、启停切换与软删 |
| `63003` | `F` | `ext:document:template:render` | 套打与批量生成 | 模板下拉选项、单份套打及 JSON/文件批量套打 |
| `63004` | `F` | `ext:document:seal:query` | 印章查询 | 视觉印章分页与同源图像流预览 |
| `63005` | `F` | `ext:document:seal:personal` | 个人印章自管 | 个人隐私签名章增改启停删 |
| `63006` | `F` | `ext:document:seal:manage` | 租户公章管理 | 租户企业公章增改启停删 |
| `63007` | `F` | `ext:document:govern:execute` | PDF 保护治理 | 大 PDF 上传、定位底图预览与固定 6 步治理 |
| `63008` | `F` | `ext:document:govern:decrypt` | PDF 去密操作 | 独立高危移除源口令导出明文 PDF |
| `63009` | `F` | `ext:document:record:query` | 本人记录与下载 | 本人归档台账分页、详情、同源预览、页图与 5m 短链 |
| `63010` | `F` | `ext:document:record:list-all` | 全租户台账审计 | 放宽查阅当前工作租户全员台账（不含跨人下载） |
| `63011` | `F` | `ext:document:record:download-any` | 跨人产物下载 | 允许预览或下载当前租户他人归档产物 |
| `63012` | `F` | `ext:document:record:permanent` | 永久归档授权 | 允许指定 `PERMANENT` 永不自动清理策略 |

---

## 2. 全量 30 个 HTTP 端点契约明细

> 全部端点统一挂载于 `/admin/ext/document/**`，强制登录态 `@SaCheckLogin`，零匿名白名单。

### 2.1 `DocCapabilityController`（1 端点，前缀 `/admin/ext/document/capabilities`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `` | `template:query` OR `govern:execute` | 查询 Gotenberg 转 PDF 可用性、异步批量开关、上传模式与全部大小/页数/留存阈值 |

### 2.2 `DocTemplateController`（12 端点，前缀 `/admin/ext/document/templates`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:document:template:query` | 分页查询本租户及平台只读共享模板（标注 `isShared` 与 `canManage`） |
| `GET` | `/options` | `ext:document:template:render` | 查询启用态可见模板下拉选项（含解析后的 `fieldSchema`） |
| `GET` | `/{id:\d+}` | `ext:document:template:query` | 查询模板详情（含 `fieldSchema` 与 `templateRevision`） |
| `POST` | `` | `ext:document:template:manage` | Multipart 上传新建 `.docx` / `.pdf` 模板（`<=5MB`，防 Zip 炸弹并逆向抽取变量） |
| `PUT` | `/{id:\d+}` | `ext:document:template:manage` | 编辑模板名称、分类、默认留存策略、变量元数据及平台共享开关 |
| `POST` | `/{id:\d+}/file` | `ext:document:template:manage` | Multipart 覆写模板文件，递增 `templateRevision` 并在提交后清理旧对象 |
| `POST` | `/{id:\d+}/clone` | `ext:document:template:manage` | 一键克隆平台共享或既有模板至本租户形成独立可编辑副本 |
| `PUT` | `/{id:\d+}/status` | `ext:document:template:manage` | 切换模板启用/停用状态 |
| `DELETE` | `/{ids}` | `ext:document:template:manage` | 批量软删除模板并在提交后清理存储文件（禁删平台共享模板 `124006`） |
| `POST` | `/{id:\d+}/render` | `ext:document:template:render` | 执行单份试渲染（`TRIAL_TEMP`）或正式套打（可选 Gotenberg 一步转 PDF + 6 步治理） |
| `POST` | `/{id:\d+}/batch-render` | `ext:document:template:render` | JSON 行数组批量套打打包 ZIP（自动在同步 `<=20` 与可选异步 `<=200` 间路由） |
| `POST` | `/{id:\d+}/batch-render-file` | `ext:document:template:render` | Multipart 上传 `.xlsx` 或 UTF-8 `.csv` 数据文件（`<=5MB`）批量套打打包 ZIP |

### 2.3 `DocSealController`（7 端点，前缀 `/admin/ext/document/seals`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:document:seal:query` | 分页查询当前租户公章及本人 `PERSONAL` 个人章（绝对过滤他人个人章） |
| `GET` | `/available` | `template:render` OR `govern:execute` | 查询套打与盖章下拉可用的启用态印章（公章 + 本人个人章） |
| `GET` | `/{id:\d+}/image` | `ext:document:seal:query` | 同源鉴权输出 `PNG`/`WEBP` 原图流（`no-store`/`nosniff`/`SAMEORIGIN`，他人个人章 `124010`） |
| `POST` | `` | `seal:personal` OR `seal:manage` | Multipart 上传新增视觉印章（`<=2MB` `PNG`/`WEBP` 魔数校验） |
| `PUT` | `/{id:\d+}` | `seal:personal` OR `seal:manage` | 编辑印章名称、默认盖章尺寸与备注 |
| `PUT` | `/{id:\d+}/status` | `seal:personal` OR `seal:manage` | 切换印章启用/停用状态 |
| `DELETE` | `/{ids}` | `seal:personal` OR `seal:manage` | 批量软删除印章并清理对象存储图片资产 |

### 2.4 `DocGovernController`（5 端点，前缀 `/admin/ext/document/govern`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `POST` | `/upload-init` | `govern:execute` OR `govern:decrypt` | 初始化待治理大 PDF（`<=20MB`）上传会话并裁决 `PRESIGNED_SINGLE` / `PRESIGNED_MULTIPART` / `SERVER_PROXY` |
| `PUT` | `/upload-parts/{uploadToken}/{partNumber:\d+}` | `govern:execute` OR `govern:decrypt` | `SERVER_PROXY` 原始二进制流分片上传（`application/octet-stream`，单片 `<=4MB`） |
| `GET` | `/upload-sessions/{uploadToken}/pages/{pageNo:\d+}/image` | `ext:document:govern:execute` | 幂等收敛上传会话并渲染指定页 PNG 底图（`DPI<=150`，源口令走 `X-Pdf-Password` 请求头） |
| `POST` | `/execute` | `ext:document:govern:execute` | 按固定 6 步安全管道执行 PDF 治理（支持 `uploadToken` 一步原子消费或 `sourceRecordId` 二次治理） |
| `POST` | `/decrypt` | `ext:document:govern:decrypt` | 独立高危移除源 PDF 口令并强制写入剥离口令的审计台账记录 |

### 2.5 `DocRecordController`（5 端点，前缀 `/admin/ext/document/records`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:document:record:query` | 分页查询归档台账（无 `record:list-all` 强制锁定仅查本人记录） |
| `GET` | `/{id:\d+}` | `ext:document:record:query` | 查询单条归档台账详情（含脱敏 `paramsSnapshotJson`，跨人需 `list-all`） |
| `GET` | `/{id:\d+}/preview` | `ext:document:record:query` | 零凭据同源预览（默认 `inline`）或附件下载（`download=true`）；已清理返 `124021` |
| `GET` | `/{id:\d+}/pages/{pageNo:\d+}/image` | `ext:document:record:query` | 渲染既有 PDF 记录指定页 PNG 定位底图（源口令走 `X-Pdf-Password` 请求头） |
| `GET` | `/{id:\d+}/download-url` | `ext:document:record:query` | 现签 5 分钟短 TTL `attachment` 预签名下载链接（本地驱动平滑回退同源端点） |

---

## 3. 核心架构机制、6 分层对象键与配置参考

```mermaid
flowchart TB
    ADMIN["5 个后台 Controller (/admin/ext/document/**)"] --> TPL["DocTemplateService & DocTemplateRenderService<br/>禁 SpringEL · 平台共享只读/克隆 · 同步<=20/异步<=200"]
    ADMIN --> SEAL["DocSealService<br/>PNG/WEBP 2MB · TENANT_PUBLIC/PERSONAL 隐私隔离"]
    ADMIN --> GOV["DocGovernUploadService & DocGovernService<br/>三模上传一步消费 · 固定 6 步管道 · 独立 DECRYPT"]
    ADMIN --> REC["DocRecordService<br/>只读台账 · 脱敏快照 · 同源预览与 5m 短链"]
    SPI["common/spi/document SolidDocumentService"] --> IMPL["SolidDocumentServiceImpl"]
    IMPL --> TPL
    IMPL --> GOV
    TPL --> ENG["DocTemplateRenderEngine<br/>poi-tl / PDFBox 3 + 可选 Gotenberg ([B81] 防3xx/超限)"]
    GOV --> PIPE["PdfGovernancePipelineEngine<br/>1解开→2展平→3涂黑清元数据→4盖章→5水印→6加密"]
    SCH["DocumentCleanupScheduler (03:55 · RedisDocCleanupLock)<br/>三档正交清理 + doc/tmp-input/ 孤儿兜底 + PERMANENT 免疫"] --> REC
    EVT["UserDeletedEvent"] --> LST["ExtDocumentUserDeletedListener<br/>逻辑删除离职用户个人印章并清对象"]
```

### 3.1 6 分层对象存储键前缀（[`DocumentObjectKeySupport`](./src/main/java/io/github/atengk/solid/ext/document/support/DocumentObjectKeySupport.java)）

| 前缀 | 用途与生命周期 | 清理策略 |
| :--- | :--- | :--- |
| `doc/template/` | 文档模板源 `.docx` / `.pdf` | 仅覆写/删除模板后清理，永久排除定时清扫 |
| `doc/seal/` | 视觉印章图片 `.png` / `.webp` | 仅删印章或离职 `UserDeletedEvent` 后清理，永久排除定时清扫 |
| `doc/tmp-input/` | 待治理大 PDF 临时源对象 | 治理消费后即刻清理，每日 `03:55` 按 `tmp-input-orphan-ttl` 兜底 |
| `doc/artifact/trial/` | `TRIAL_TEMP` 试渲染临时产物 | 默认 `24h` 到期清理并置 `artifact_cleaned=1`（`[B67]` 前缀兜底 `48h`） |
| `doc/artifact/standard/` | `STANDARD` 常规生成产物 | 默认 `7d` 到期清理并置 `artifact_cleaned=1`（台账按 `180d` 滚动物理清理） |
| `doc/artifact/permanent/` | `PERMANENT` 永久归档产物 | **严禁传入任何自动清扫接口，永久免疫** |

### 3.2 `SolidExtDocumentProperties` 全量配置参考（前缀 `ateng.solid.ext.document`）

| 属性名 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `enabled` | `false` | 文档中心总开关（与 `ateng.solid.ext.ai.enabled` 执行布尔 OR 联动推导 `ateng.boot.document.enabled`） |
| `upload-mode` | `AUTO` | 大 PDF 上传裁决策略（`AUTO` / `SERVER_PROXY`） |
| `max-template-bytes` | `5242880` | 模板 `.docx` / `.pdf` 上传上限（默认 `5MB`） |
| `max-seal-bytes` | `2097152` | 视觉印章 `PNG` / `WEBP` 上传上限（默认 `2MB`） |
| `max-pdf-input-bytes` | `20971520` | 待治理 PDF 最大输入/转换输出字节数（默认 `20MB`） |
| `max-pdf-pages` | `50` | 单次同步 PDF 治理与栅格页图渲染上限页数 |
| `max-watermark-text-length` | `200` | 文本水印最大字符数上限 |
| `watermark-font-path` | `""` | 可选运维级中文字体路径（严禁从请求参数透传） |
| `preview-image-max-dpi` | `150` | 单页栅格定位图允许的最大 DPI 上限 |
| `sync-batch-max-count` | `20` | 同步批量套打最大份数上限 |
| `async-batch-max-count` | `200` | 接入异步任务中心后的异步批量套打最大份数上限 |
| `trial-retention-hours` | `24` | `TRIAL_TEMP` 试渲染产物保留小时数 |
| `standard-retention-days` | `7` | `STANDARD` 常规产物保留天数 |
| `record-retention-days` | `180` | 非 `PERMANENT` 归档台账物理清理天数（`<=0` 永久保留） |
| `tmp-input-orphan-ttl` | `24h` | `doc/tmp-input/` 临时大 PDF 前缀孤儿清理窗口 |
| `cleanup-cron` | `0 55 3 * * ?` | 每日低峰正交清理 Cron（凌晨 `03:55`） |
| `cleanup-batch-size` | `1000` | 清理单批最大扫描行数（`<=2000`） |
| `download-url-expire-seconds` | `300` | 正式下载现签预签名链接有效期（默认 `5` 分钟） |
| `gotenberg.enabled` | `false` | 外置可选 Gotenberg 文档转换服务总开关 |
| `gotenberg.base-url` | `""` | Gotenberg 服务基址（`prod` 严禁占位符、明文凭据、`?` 与 `#`） |
| `gotenberg.connect-timeout` | `5s` | Gotenberg 连接超时时长 |
| `gotenberg.read-timeout` | `60s` | Gotenberg 转换读取超时时长（对齐网关 `solid-ext-document` `60s`） |

### 3.3 双态网关穿透与可选 Compose 编排

- **Cloud 网关路由与 `[C24]` 栅格穿透**：`ateng-solid-cloud-gateway` 与 Nacos `gateway-routes.json` 注册 `solid-ext-document`（`Path=/admin/ext/document/**`，`metadata.response-timeout: 60000`）；依赖 `[C24]` 在 `GatewayMediaTypeUtils` 精准放行 `image/png`/`image/webp` 等非脚本栅格 MIME，确保底图与印章流穿透加密网关零缓冲截断。
- **Compose 可选加固围栏**：`deploy/compose/compose.yaml` 与 `compose.cloud.yaml` 通过 `profiles: ["document-convert"]` 提供可选 `gotenberg/gotenberg:8` 内网隔离伴生服务（默认不启，禁 `--chromium-allow-file-access-from-files`、禁出网/Webhook 路由并限制资源）。

---

## 4. 专属业务错误码清单（`124001 ~ 124022`）

| 错误码 | 枚举名 ([`ExtDocumentResultCode`](./src/main/java/io/github/atengk/solid/ext/document/enums/ExtDocumentResultCode.java)) | 中文语义 |
| :---: | :--- | :--- |
| `124001` | `DOC_TEMPLATE_NOT_FOUND` | 文档模板不存在或无权访问 |
| `124002` | `DOC_TEMPLATE_DISABLED` | 当前文档模板已停用 |
| `124003` | `DOC_TEMPLATE_CODE_EXISTS` | 模板编码在当前租户下已存在 |
| `124004` | `DOC_TEMPLATE_FILE_INVALID` | 模板文件格式不合法、超过体积限制或存在压缩炸弹风险 |
| `124005` | `DOC_TEMPLATE_SCHEMA_INVALID` | 模板变量配置或印章引用不合法 |
| `124006` | `DOC_PLATFORM_TEMPLATE_READONLY` | 平台共享模板仅平台管理员可编辑或删除，请先克隆至本租户 |
| `124007` | `DOC_SEAL_NOT_FOUND` | 视觉印章不存在 |
| `124008` | `DOC_SEAL_DISABLED` | 当前视觉印章已停用 |
| `124009` | `DOC_SEAL_CODE_EXISTS` | 印章编码在当前作用域下已存在 |
| `124010` | `DOC_SEAL_FORBIDDEN` | 无权访问或使用他人个人视觉印章 |
| `124011` | `DOC_SEAL_FILE_INVALID` | 视觉印章图片仅支持 2MB 以内的 PNG 或 WEBP 格式 |
| `124012` | `DOC_UPLOAD_SESSION_INVALID` | PDF 上传会话不存在、已过期或归属无效 |
| `124013` | `DOC_PDF_FILE_INVALID` | 输入文件非合法 PDF 文档或超出 20MB 大小限制 |
| `124014` | `DOC_PDF_PAGE_LIMIT_EXCEEDED` | PDF 页数超出单次处理上限（50 页） |
| `124015` | `DOC_PDF_PASSWORD_INCORRECT` | PDF 源文档口令缺失或校验失败 |
| `124016` | `DOC_PDF_KEYWORD_NOT_FOUND` | 未在 PDF 中检索到目标盖章或涂黑关键字 |
| `124017` | `DOC_PDF_CONVERT_UNAVAILABLE` | 当前未启用外置文档转换服务（Gotenberg）或转换失败 |
| `124018` | `DOC_BATCH_COUNT_EXCEEDED` | 批量套打份数超出当前模式允许上限 |
| `124019` | `DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN` | 异步批量套打模式禁止传递 PDF 加密口令 |
| `124020` | `DOC_RECORD_NOT_FOUND` | 文档处理记录不存在或无权访问 |
| `124021` | `DOC_RECORD_ARTIFACT_CLEANED` | 该文档产物已过期并被系统清理 |
| `124022` | `DOC_PERMANENT_ARCHIVE_FORBIDDEN` | 缺少永久归档授权，无法指定 PERMANENT 保留策略 |

---

## 5. 自测验证锚点与运行指令

- **模块单测（5 套件）**：[`DocumentParamsSanitizerAndBatchParserTest`](./src/test/java/io/github/atengk/solid/ext/document/engine/DocumentParamsSanitizerAndBatchParserTest.java) · [`ExtDocumentEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/document/env/ExtDocumentEnvironmentPostProcessorTest.java) · [`ExtDocumentProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/document/guard/ExtDocumentProdFailFastGuardTest.java) · [`DocumentCleanupSchedulerTest`](./src/test/java/io/github/atengk/solid/ext/document/scheduler/DocumentCleanupSchedulerTest.java) · [`DocumentSecurityGuardTest`](./src/test/java/io/github/atengk/solid/ext/document/support/DocumentSecurityGuardTest.java)
- **SPI 与双态集成测试（6 套件）**：[`DocumentCommonSpiTest`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/document/DocumentCommonSpiTest.java) · [`ExtDocumentTemplateAndSealIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtDocumentTemplateAndSealIntegrationTest.java) · [`ExtDocumentRenderGovernAndCleanupIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtDocumentRenderGovernAndCleanupIntegrationTest.java) · [`CloudSystemExtDocumentDualModeIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtDocumentDualModeIntegrationTest.java) · [`CloudGatewayExtDocumentContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtDocumentContractTest.java) · [`CloudGatewayExtDocumentRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtDocumentRouteIntegrationTest.java)
- **领域词汇表 / ADR / 全仓索引**：[`CONTEXT.md`](./CONTEXT.md) · [`ADR-0025`](../docs/adr/0025-ext-document-template-and-pdf-governance-architecture.md) · [`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)

```bash
# 运行本模块离线单元测试（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-document test -B -nsu

# 在聚合工作区根目录运行离线可控 Mock Gotenberg 全栈双态双端 E2E 闭环
bash scripts/solid.sh test all --suite ext-document
bash scripts/solid.sh test all --mode cloud --suite ext-document
```
