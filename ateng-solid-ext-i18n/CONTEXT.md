# ateng-solid-ext-i18n

企业动态多语言国际化治理主扩展上下文（`extensionId = "i18n"`，依托 [`ateng-solid-ext-i18n-runtime`](../ateng-solid-ext-i18n-runtime/CONTEXT.md)，单轨双库 Flyway `ext_i18n` 顺位 `240` 建 2 张无软删物理表及 `64000~64528` 确定性种子，专属错误码段 `125001~125016`）。承担平台全局语种生命周期、平台 `"0"` 基线与租户同名覆写增量治理、公开强 `ETag`/`304` 下发、原子级别 JSON/Excel 导入导出纠错，以及 DB 权威加载与 `afterCommit` 集群缓存同步。

## Language

- **平台语种（Platform Language）**：全局托管于 `ext_i18n_language` 且不启用行级 `tenant_id` 隔离的语种元数据实体（`zh-CN`、`en-US`、小语种等）；全局唯一且仅由平台默认零租户（非观察态）排他增删改，绝不允许停用默认语种、停用最后启用语种或删除尚有词条引用的语种。
  _Avoid_：将语种增删改按钮（`64002` `platform_only = 1`）放开给业务租户，或在观察租户态越权变更全局语种。

- **多作用域叠加词条（Layered I18n Message）**：分设五类互斥命名空间前缀（`UI` 无保留前缀、`ERROR` `error.`、`MENU` `menu.`、`DICT` `dict.`、`ENUM` `enum.`）的扁平键值词条资产；平台基线归 `tenant_id = 0`，普通租户仅允许对自有 `"UI"` 或平台词条执行增量同名覆写，读侧按「当前租户 > 平台 `"0"`」叠加合并。
  _Avoid_：在 `UI` 分类越界注册 `error.` 等后端前缀触发公开接口泄漏、或允许业务租户直接改写/删除 `tenant_id = 0` 原记录。

- **公开前端包与强缓存协商（Public UI-Only Bundle & ETag Negotiation）**：`/public/ext/i18n/bundle` 严格仅下发 `UI` 分类启用词条，统一携带 `Cache-Control: private, no-cache`、`Vary: Accept-Language, X-Locale, satoken-admin, X-Tenant-Id` 与强 SHA-256 `ETag` 配合浏览器 `304` 零重复传输，全面兼容前端无感热切语种且无 `location.reload()` 重载。
  _Avoid_：向公开包暴露错误/菜单/字典译文、泄露跨租户词条或允许网关丢失 `ETag` / `Vary` 协商头。

- **无软删物理表与防残重（Hard-Delete Anti-Conflict）**：`ext_i18n_language` 与 `ext_i18n_message` 刻意不设立 `deleted` 逻辑删除列；词条与闲置语种删除执行直接物理删行（变更日志进入系统审计表），彻底根除 `uk(tenant_id, locale_code, message_key)` 唯一约束因软删残留导致的同名重建冲突。
  _Avoid_：事后逆向加回 `deleted` 列导致导入覆盖/重建复现假冲突报错。

- **原子级传输与防枚举纠错凭证（Atomic Import & Scoped Feedback Token）**：JSON/Excel 批量导入在内存中完整预校验（含深度 `<=10`、`__proto__`/原型污染键拦截、文本值校验与分类前缀校准），存在任意一条失败即整批 0 入库原子回滚，并发放绑定租户与操作者的短期纠错令牌 `feedbackToken` 下载批注 `.xlsx`。
  _Avoid_：部分提交留下半残导入状态、向未授权用户开放 `feedbackToken` 下载或绕过原型污染过滤键直接持久化。

## Boundaries

- **向内允许依赖**：[`ateng-solid-ext-i18n-runtime`](../ateng-solid-ext-i18n-runtime/CONTEXT.md)、[`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)、[`ateng-solid-system-api`](../ateng-solid-system-api/CONTEXT.md)（仅限授权、菜单、权限及扩展接口）、`ateng-boot-{web,mybatis-plus,satoken,flyway,excel}` 及可选 `ateng-boot-redis`。
- **绝对禁止依赖**：`ateng-solid-system` 具体实现类、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、其余 `ext-*` 模块、`DictDataCache` 写操作（严禁混淆系统字典缓存）、`jakarta.servlet..` 下沉入 `service` 包以及任何绕过 `I18nWebOperatorResolver` 的静态会话偷窥。
- **跨态门控与缓存防线**：菜单与能力默认豁免业务租户套餐屏蔽（`isTenantPackageGated = false`）以保障系统界面完整性，仅平台专属语种写操作受 `64002` (`platform_only = 1`) 与 `ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY` 门控守护。
