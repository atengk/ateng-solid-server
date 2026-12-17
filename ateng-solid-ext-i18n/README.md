# ateng-solid-ext-i18n 动态多语言治理主扩展模块

> 一句话定位：[`ateng-solid-ext-i18n`](./pom.xml)（详细领域约束见 [`CONTEXT.md`](./CONTEXT.md)，架构决策见 [`ADR-0026`](../docs/adr/0026-ext-i18n-dynamic-multilingual-architecture.md)）承担企业动态多语言的平台语种治理、双态词条增量叠加、公开强协商 `ETag`/`304` 下发、DB 权威 `I18nMessageLoader` 与全集群事务后缓存失效编排。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 / 接口组 | 对外路由与认证模式 | 关键约束与架构不变量 | 锚定入口文件 |
| :--- | :--- | :--- | :--- |
| 公开语种与 UI 语言包 | `GET /public/ext/i18n/{languages,bundle}` (`@Anonymous`) | 严格过滤 `UI` 类词条（禁漏 `error.`/`menu.`/`dict.`/`enum.`）、强 `ETag` (`304`) + `[C23]` `Cache-Control: private, no-cache` + 全套 `Vary` + IP 限流 `120/60s` | [`I18nPublicController`](./src/main/java/io/github/atengk/solid/ext/i18n/controller/I18nPublicController.java) |
| 平台语种全生命周期 | `/admin/ext/i18n/languages/**`（7 端点） | 平台默认零租户独占写权限（`64002` `platform_only=1`）；禁停用/删除默认语种与唯一启用语种、禁删除有词条语种 | [`I18nLanguageController`](./src/main/java/io/github/atengk/solid/ext/i18n/controller/I18nLanguageController.java) |
| 多作用域词条 CRUD & 缺译汇总 | `/admin/ext/i18n/messages/**`（7 端点） | 五分类前缀强校验（[`I18nMessageCategory`](./src/main/java/io/github/atengk/solid/ext/i18n/enums/I18nMessageCategory.java)）、普通租户禁止直改平台 `"0"` 行（支持 `upsert` 生成租户专属覆写）、物理删除不留软删残重 | [`I18nMessageController`](./src/main/java/io/github/atengk/solid/ext/i18n/controller/I18nMessageController.java) |
| 原子级 JSON/Excel 导进导出 | `/admin/ext/i18n/messages/{import,export}/**`（5 URL 路径 / 6 映射） | `STRICT` / `OVERWRITE` / `SKIP` 冲突策略；原型污染（`__proto__` 等）与超深 `>10` 整批原子回滚，生成 `feedbackToken` 防枚举导出批注 Excel | [`I18nMessageTransferController`](./src/main/java/io/github/atengk/solid/ext/i18n/controller/I18nMessageTransferController.java) |
| 手工/预热缓存刷新引擎 | `POST /admin/ext/i18n/cache/refresh`（1 端点） | 启动就绪异步全量预热，业务写入走 `afterCommit` 发布全局 L2 清理与集群广播 | [`I18nCacheController`](./src/main/java/io/github/atengk/solid/ext/i18n/controller/I18nCacheController.java) |

---

## 1. 模块定位、表结构与权限种子

- **依赖拓扑与可裁剪性**：依赖 [`ateng-solid-ext-i18n-runtime`](../ateng-solid-ext-i18n-runtime/README.md)、[`ateng-solid-common`](../ateng-solid-common/CONTEXT.md) 与 [`ateng-solid-system-api`](../ateng-solid-system-api/CONTEXT.md)，单体期装配于 `ateng-solid-bootstrap`，微服务期装配于 `ateng-solid-cloud-system`；扩展总开关 `ateng.solid.ext.i18n.enabled=false` 时零自动建表路由暴露与零请求拦截。
- **正交分类不变量**：[`I18nMessageCategory`](./src/main/java/io/github/atengk/solid/ext/i18n/enums/I18nMessageCategory.java) 刻意**不实现 `IBaseEnum`**，避免反向污染系统公共枚举字典接口。

### 1.1 数据库 2 张无软删物理表模型（Flyway `ext_i18n`，顺位 `240`）

双库同构维护于 [`mysql/`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.0__ext_i18n_init_schema.sql) 与 [`postgresql/`](./src/main/resources/db/migration/ext_i18n/postgresql/V1.0.0__ext_i18n_init_schema.sql)，两表均刻意**取消 `deleted` 软删列**（变更与删除轨迹由系统 `@OperateLog` 留存）：

| 物理表名 | 核心主键 / 唯一约束 | 隔离策略与用途边界 | 实体与脚本载体 |
| :--- | :--- | :--- | :--- |
| `ext_i18n_language` | `PK(id)` · `UK uk_ext_i18n_lang_code(locale_code)` | 通过 `TenantIgnoreTableProvider` 注册全局忽略多租户过滤；托管平台所有语种（`zh-CN`、`en-US` 等）、`is_default` 唯一定位与 `status`（`0` 启用 / `1` 停用） | [`ExtI18nLanguage`](./src/main/java/io/github/atengk/solid/ext/i18n/entity/ExtI18nLanguage.java) |
| `ext_i18n_message` | `PK(id)` · `UK uk_ext_i18n_msg_tenant_locale_key(tenant_id, locale_code, message_key)` | `tenant_id = 0` 为平台全网基线，`tenant_id > 0` 为租户同名键覆写或租户私有 `UI` 词条；物理删除确保同键删后无残重可直接复建 | [`ExtI18nMessage`](./src/main/java/io/github/atengk/solid/ext/i18n/entity/ExtI18nMessage.java) |

### 1.2 确定性种子（菜单 `64000 ~ 64009`、语种 `64101 ~ 64102`、基线词条 `64200 ~ 64528`）

| 菜单 / 种子 ID 范围 | 权限标识 (`perms`) | `platform_only` | 归属功能说明 | 种子载体 |
| :--- | :--- | :--- | :--- | :--- |
| `64000` | —（目录菜单 `/ext/i18n`） | `0` | 「多语言管理」菜单项，挂接基础配置目录 `2000` 下；随扩展总开关生效且免租户套餐裁剪 | [`V1.0.1__ext_i18n_init_seed.sql`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.1__ext_i18n_init_seed.sql) |
| `64001` | `ext:i18n:lang-list` | `0` | 语种列表与详情只读查看（对租户及观察视角可见） | [`V1.0.1__ext_i18n_init_seed.sql`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.1__ext_i18n_init_seed.sql) |
| `64002` | `ext:i18n:lang-manage` | **`1`** | **平台独占**语种增删改、启停与设默认语种（绝不可分配给业务租户套餐） | [`V1.0.1__ext_i18n_init_seed.sql`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.1__ext_i18n_init_seed.sql) |
| `64003 ~ 64009` | `ext:i18n:{message-list,message-create,message-update,message-delete,message-import,message-export,cache-refresh}` | `0` | 多作用域词条分页/详情/缺译核查、增删改 `upsert`、JSON/Excel 导入导出与手动刷新缓存 | [`V1.0.1__ext_i18n_init_seed.sql`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.1__ext_i18n_init_seed.sql) |
| `64101 ~ 64102` / `64200 ~ 64528` | — | — | Day-1 内置默认语种 `zh-CN` (`64101`)、`en-US` (`64102`) 及覆盖 `ERROR`/`MENU`/`DICT`/`ENUM`/`UI` 英文与中文基线词条 | [`V1.0.1__ext_i18n_init_seed.sql`](./src/main/resources/db/migration/ext_i18n/mysql/V1.0.1__ext_i18n_init_seed.sql) |

---

## 2. 全量 22 个 HTTP 端点契约明细（5 控制器，含 `/import/json` 双 Content-Type 重载）

### 2.1 `I18nPublicController`（2 端点，前缀 `/public/ext/i18n`，`@Anonymous`）

| 方法与路径 | 请求头 / 参数 | 安全与 HTTP 缓存协商行为 |
| :--- | :--- | :--- |
| `GET /languages` | `X-Locale` / `Accept-Language` | 返回启用态语种列表及 `defaultLocale`，单机/网关放行匿名读取 |
| `GET /bundle` | `locale`（可选，默认 `X-Locale -> Accept-Language -> 默认语种`）、`If-None-Match` | 严格只收集 `category == UI` 生效词条；输出 `Cache-Control: private, no-cache`、`Vary: Accept-Language, X-Locale, satoken-admin, X-Tenant-Id`、`X-I18n-Locale` 与 SHA-256 强 `ETag`（命中返回空体 `304`）；IP 维度 `120` 次/`60s` 限流 |

### 2.2 `I18nLanguageController`（7 端点，前缀 `/admin/ext/i18n/languages`）

| 方法与路径 | 所需权限 | 核心校验与保护边界 |
| :--- | :--- | :--- |
| `GET /` & `GET /{id}` | `ext:i18n:lang-list` | 返回全量语种配置与状态 |
| `POST /` | `ext:i18n:lang-manage` | 严格拦截普通租户与跨租户观察态（`125007`）；校验 BCP-47 合法标签（`125002`）与唯一性（`125003`） |
| `PUT /{id}` | `ext:i18n:lang-manage` | 同上平台唯一态校验；更新展示名称、英文名称与排序并联动刷缓存 |
| `PUT /{id}/status` | `ext:i18n:lang-manage` | 禁止停用系统默认语种（`125004`）及系统仅存的最后一个启用态语种（`125016`） |
| `PUT /{id}/default` | `ext:i18n:lang-manage` | 停用态语种不可设为默认（`125005`）；原子切换默认标记 |
| `DELETE /{id}` | `ext:i18n:lang-manage` | 禁止删除系统默认语种（`125004`）；名下仍挂载任意词条时禁止删除（`125006`） |

### 2.3 `I18nMessageController`（7 端点，前缀 `/admin/ext/i18n/messages`）

| 方法与路径 | 所需权限 | 核心语义与隔离机制 |
| :--- | :--- | :--- |
| `GET /page` | `ext:i18n:message-list` | 输出叠加合并分页视图 [`I18nMessageMergedVO`](./src/main/java/io/github/atengk/solid/ext/i18n/vo/I18nMessageMergedVO.java)（同时标明 `platformValue`、`tenantOverrideValue`、`overridden` 及 `missingCount`） |
| `GET /missing-summary` | `ext:i18n:message-list` | 对比基准语种统计目标语种缺译总数及缺失分布 |
| `GET /{id}` | `ext:i18n:message-list` | 越权访问其他业务租户专属词条记录返回 `125008` |
| `POST /` | `ext:i18n:message-create` | 严格核验分类前缀约束（[`I18nMessageKeyValidator`](./src/main/java/io/github/atengk/solid/ext/i18n/support/I18nMessageKeyValidator.java)）及非空原型段防护；业务租户仅允许建 `UI` 或基于平台基线的同名覆写 |
| `PUT /{id}` | `ext:i18n:message-update` | 普通租户及观察态修改平台基线（`tenant_id = 0`）直接拦阻 `125012` |
| `PUT /upsert` | `ext:i18n:message-update` \|\| `create` | 租户内就地编辑或新增同一 `(tenant_id, locale_code, message_key)` 覆写记录，前端行内补齐主力接口 |
| `DELETE /{ids}` | `ext:i18n:message-delete` | 仅可物理删除本工作视角所属行；普通租户尝试删除平台 `"0"` 行返回 `125012` |

### 2.4 `I18nMessageTransferController`（5 URL 路径 / 6 映射，前缀 `/admin/ext/i18n/messages`）

| 方法与路径 | 所需权限 | 核心导入导出逻辑与安全风控 |
| :--- | :--- | :--- |
| `POST /import/json` (`multipart` / `application/json`) | `ext:i18n:message-import` | 经 [`I18nJsonCodec`](./src/main/java/io/github/atengk/solid/ext/i18n/codec/I18nJsonCodec.java) 解析平铺或嵌套 JSON（深度 `>10` / 非文本 / 原型键整批回滚 `0` 写入），支持 `STRICT`/`OVERWRITE`/`SKIP` 并签发临时纠错 `feedbackToken` |
| `GET /export/json` | `ext:i18n:message-export` | 支持 `FLAT`/`NESTED` 格式与 `EFFECTIVE`/`TENANT_ONLY`/`PLATFORM_ONLY` 导出范围，直出 `.json` 下载流 |
| `POST /import/excel` | `ext:i18n:message-import` | 读取 [`I18nMessageExcelRow`](./src/main/java/io/github/atengk/solid/ext/i18n/excel/I18nMessageExcelRow.java)（7 列模版，含缺失补齐工作表行校验），任意行错误即整批原子事务回滚并生成批注 `.xlsx` |
| `GET /export/excel` | `ext:i18n:message-export` | 支持 `ALL`（全量清单）与 `MISSING`（待补齐清单，导出目标语种缺失与参考译文辅助翻译）模式 |
| `GET /import/feedback/{token}` | `ext:i18n:message-import` | 托管于 [`I18nImportFeedbackStore`](./src/main/java/io/github/atengk/solid/ext/i18n/support/I18nImportFeedbackStore.java)（Redis 15m TTL / 本地有界 LRU）；强校 `tenantId` + 操作人身份归属，越权访他账号凭证返回 `403`、过期返回 `404` |

### 2.5 `I18nCacheController`（1 端点，前缀 `/admin/ext/i18n/cache`）

| 方法与路径 | 所需权限 | 说明 |
| :--- | :--- | :--- |
| `POST /refresh` | `ext:i18n:cache-refresh` | 支持显式指定租户/语种列表局部清扫或平台全局重新加载预热并触发集群失效广播 |

---

## 3. 核心架构、缓存同步与多方言支持

1. **事务后同步（[`I18nCacheSyncSupport`](./src/main/java/io/github/atengk/solid/ext/i18n/support/I18nCacheSyncSupport.java)）**：全部语种切换、词条增改删、`upsert` 及导入成功提交动作均注册 `TransactionSynchronization.afterCommit()` 回调执行本地 L1/Redis L2 驱逐与集群 PUB/SUB 失效推送；若外部事务回滚则绝不发送伪失效脉冲。
2. **启动后台预热（[`ExtI18nWarmupRunner`](./src/main/java/io/github/atengk/solid/ext/i18n/loader/ExtI18nWarmupRunner.java)）**：监听 `ApplicationReadyEvent`（仅当 `warmup-on-startup = true`），异步启动虚拟守护线程加载全量有效语种及热点基线至 Redis 缓存，不阻塞宿主机就绪探针。
3. **跨模块集成边界**：
   - `ateng-solid-cloud-gateway` 路由挂载：公开端点 [`solid-ext-i18n-public`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml)（`/public/ext/i18n/**`，`order: -10`，`15s` 超时）与后台端点 `solid-ext-i18n`（`/admin/ext/i18n/**`，`order: 0`，`30s` 超时）**均路由至 `ateng-solid-cloud-system`**；`/public/ext/i18n/**` 纳入 `exclude-paths` 与 `crypto`/`sign` `exclude-paths`（刻意不进入 `anonymous-only-paths` 以保留登录态 `satoken-admin` / `X-Tenant-Id` 租户覆写能力），并联动 `[C22]` 语言头透传与 `[C23]` `304`/`204` 跳过；
   - 运行时动态错误码、枚举标签、数据字典标签与 `[C22]` 路由/菜单标题统一通过核心层调用无入侵动态翻译，并严禁将 `ExtI18nMessage` 译文反写污染系统 `DictDataCache`。

---

## 4. 专属业务错误码清单（`125001 ~ 125016`）

| 错误码 | 枚举常量 ([`ExtI18nResultCode`](./src/main/java/io/github/atengk/solid/ext/i18n/enums/ExtI18nResultCode.java)) | 语义与触发条件 |
| :--- | :--- | :--- |
| `125001` | `LANGUAGE_NOT_FOUND` | 目标语种记录不存在 |
| `125002` | `INVALID_LOCALE_CODE` | 语种标签不符合规范 BCP-47 格式（如非法的分隔、超长或未知扩展段） |
| `125003` | `LANGUAGE_ALREADY_EXISTS` | 归一化语种标签已存在（如重复建 `zh-CN` / `zh_cn`） |
| `125004` | `DEFAULT_LANGUAGE_PROTECTED` | 默认语种受保护，禁止停用或删除 |
| `125005` | `DISABLED_LANGUAGE_CANNOT_BE_DEFAULT` | 已停用语种不可设为系统默认语种 |
| `125006` | `LANGUAGE_IN_USE` | 语种名下仍挂有任意平台或租户词条记录，禁止物理删除 |
| `125007` | `PLATFORM_LANGUAGE_ONLY` | 非平台默认零租户或超管观察视角越权修改语种配置 |
| `125008` | `MESSAGE_NOT_FOUND` | 目标词条 ID 不存在或所属工作租户无权访问 |
| `125009` | `INVALID_MESSAGE_KEY` | 词条键名含控制字符、空白或危险原型污染键段（如 `__proto__`/`constructor`/`prototype`） |
| `125010` | `CATEGORY_PREFIX_MISMATCH` | 词条 `messageKey` 未对齐所属 `category` 前缀规则（或 `UI` 越权占用 `error.`/`menu.`/`dict.`/`enum.`） |
| `125011` | `MESSAGE_ALREADY_EXISTS` | 当前 `(tenantId, localeCode, messageKey)` 组合已存在（重复新增冲突） |
| `125012` | `PLATFORM_MESSAGE_PROTECTED` | 普通业务租户或跨租户观察态试图改/删平台基线行（`tenant_id = 0`） |
| `125013` | `LANGUAGE_DISABLED` | 目标语种处于停用状态，禁止导入或生效操作 |
| `125014` | `IMPORT_LIMIT_EXCEEDED` | 导入 JSON/Excel 体积、最大深度或有效条数超出配置安全阈值 |
| `125015` | `INVALID_IMPORT_PAYLOAD` | 导入结构损坏、含非标量/布尔值或业务校验未通过且整批原子回滚 |
| `125016` | `LAST_ENABLED_LANGUAGE_PROTECTED` | 试图停用系统全网仅存的最后一个启用态语种 |

---

## 5. 自测验证锚点与运行指令

- **模块内单元测试（5 套件）**：[`I18nLocaleSupportTest`](./src/test/java/io/github/atengk/solid/ext/i18n/support/I18nLocaleSupportTest.java)、[`I18nMessageKeyValidatorAndJsonCodecTest`](./src/test/java/io/github/atengk/solid/ext/i18n/support/I18nMessageKeyValidatorAndJsonCodecTest.java)、[`I18nLanguageServiceTest`](./src/test/java/io/github/atengk/solid/ext/i18n/service/I18nLanguageServiceTest.java)、[`I18nImportFeedbackStoreTest`](./src/test/java/io/github/atengk/solid/ext/i18n/support/I18nImportFeedbackStoreTest.java)、[`ExtI18nWarmupAndCacheSyncTest`](./src/test/java/io/github/atengk/solid/ext/i18n/loader/ExtI18nWarmupAndCacheSyncTest.java)；
- **核心与双态集成锚点**：`ateng-solid-system` [`ReadSideI18nTranslationTest`](../ateng-solid-system/src/test/java/io/github/atengk/solid/system/service/ReadSideI18nTranslationTest.java)、`ateng-solid-bootstrap` [`ExtI18nLifecycleAndPublicProtocolIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtI18nLifecycleAndPublicProtocolIntegrationTest.java) & [`ExtI18nMessageGovernanceAndTransferIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtI18nMessageGovernanceAndTransferIntegrationTest.java)、`ateng-solid-cloud-gateway` [`CloudGatewayExtI18nContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtI18nContractTest.java) & [`CloudGatewayExtI18nRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtI18nRouteIntegrationTest.java)。

```bash
# 运行本模块离线单元测试（ateng-solid-server 目录）
mvn test -pl ateng-solid-ext-i18n -Dtest=I18nLocaleSupportTest,I18nMessageKeyValidatorAndJsonCodecTest,I18nLanguageServiceTest,I18nImportFeedbackStoreTest,ExtI18nWarmupAndCacheSyncTest

# 在聚合工作区根目录运行双端双态离线黑盒 E2E 全闭环验收（单体 & Cloud）
bash scripts/solid.sh test all --suite ext-i18n
bash scripts/solid.sh test all --mode cloud --suite ext-i18n
```
