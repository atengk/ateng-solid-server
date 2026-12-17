# ADR-0026: 企业动态多语言国际化治理扩展 (`ext-i18n`) 双切片只读 L2、读侧零污染与物理删除还原架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-17`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system`、`ateng-solid-ext-i18n-runtime`（拟建）、`ateng-solid-ext-i18n`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-auth`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P2) 总蓝图](../../../docs/specs/phase2-wave3-p2-extensions-blueprint.md) · [`Spec 10C` 详细实施规格](../../../docs/specs/phase2-wave3-spec10c-i18n.md) · [P2-3 企业动态多语言国际化三底座调研](../../../docs/specs/_research/phase2-wave3-p2-i18n-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#273`](https://github.com/atengk/ateng-solid/issues/273) · [`#279`](https://github.com/atengk/ateng-solid/issues/279) · [`atengk/ateng-boot#1257`~`#1259` (`B73`~`B75`)](https://github.com/atengk/ateng-boot/issues/1257) · [`atengk/ateng-cloud#223`~`#224` (`C22`~`C23`)](https://github.com/atengk/ateng-cloud/issues/223) · [`atengk/ateng-ui#409`~`#410` (`U38`~`U39`)](https://github.com/atengk/ateng-ui/issues/409)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P2) 第三波扩展 **`ext-i18n`**（企业动态多语言国际化治理）详细实施规格（`Spec 10C`）时，面向 `ateng-boot-i18n`（新建底座）、`ateng-cloud`、`ateng-solid-server` 及双轨管理端识别出以下难以逆转且易踩暗坑的架构约束：

1. **`cloud-auth` 零 DB / 零登录前 RPC 红线与共享 Redis L2 空哨兵投毒风险**：`CloudAuthArchitectureGuardTest` 严禁认证壳依赖数据库与 Flyway，`CloudExtensionCatalogProvider#listBeforeLoginDescriptors` 严禁登录前发起 Dubbo RPC。经核查 `ateng-boot-i18n` `DynamicMessageSource#getOrLoadBucket` 字节码，当 Redis L2 未命中时，无 DB 节点的默认 `NoOpI18nMessageLoader` 也会返回 `cacheable = true` 的空 `Map` 并触发 `RedisI18nL2CacheStore#put` 写入 `__ATENG_I18N_EMPTY__` 空哨兵（`5m` TTL），若 `cloud-auth` 先于 `cloud-system` 收到请求或遇缓存失效，将直接污染集群共享词条缓存。
2. **全员运行态切语与后台菜单授权的解耦矛盾**：若沿用常规业务扩展将 `isTenantPackageGated` 设为 `true`，未在租户套餐勾选 `64000 多语言管理` 的普通租户员工在登录页切完英文后，进入主框架时顶栏语言切换器（`header-right`）将因 `enabledExtensions` 缺失 `"i18n"` 而突然消失，造成体验断裂。
3. **零改内核表 DDL 下的缓存串味与管理态污染风险**：`sys_menu.title` 与 `sys_dict_data.dict_label` 禁止新增多语言列；同时 `DictDataCache` 以无语种键 `dict:{dictType}` 在 `TwoLevelCache` 中全局共享平台字典对象。若在缓存加载阶段原地覆盖翻译标签，首个请求的语种会永久污染全站；若在管理态 CRUD 返回翻译后文案，则会污染编辑回写。
4. **租户“覆写 ➔ 还原基线 ➔ 再覆写”二次唯一键碰撞与公开包泄漏**：若词条表套用带 `deleted` 列的软删除基类，租户反复覆写并删除还原基线将在 `(tenant_id, locale_code, message_key, deleted)` 唯一索引上触发二次碰撞死锁；同时后端错误码/菜单/字典/枚举均在服务端翻译完成，若通过匿名 `/public/ext/i18n/bundle` 全量下发会泄漏内部菜单与错误表结构并放大 ETag 抖动。
5. **双轨管理端历史包袱与切语覆写暗坑**：自研端严守零 `vue-i18n` 与不重构存量页面静态中文边界；VBen 端严守零 `@atengk/*` 与不修改 `packages/*` 源码边界，且 `packages/locales/src/i18n.ts` 切语时调用 `setLocaleMessage` 全量覆写会抹除启动期单次 `mergeLocaleMessage` 写入的动态词条，`clearDictCache()` 无参全量清空也未触发订阅回调。

---

## 2. 核心架构决策

### 2.1 双切片零 RPC + 只读 L2 适配器与 `cloud-system` 启动预热广播

- **决策**：
  1. 拆分为 **`ateng-solid-ext-i18n-runtime`**（零 DB / 零 MyBatis / 零 Flyway / 零 Dubbo，装配至 `bootstrap`、`cloud-auth`、`cloud-system`）与 **`ateng-solid-ext-i18n`**（装配至 `bootstrap`、`cloud-system`），**不拆分第 3 个 `-api` 模块**；
  2. 在 `ext-i18n-runtime` 中，当容器不存在权威 DB `I18nMessageLoader` Bean（即 `cloud-auth` 零 DB 壳）且启用 Redis L2 时，通过 `ateng-boot-i18n` 公开的 `@ConditionalOnMissingBean(I18nL2CacheStore.class)` SPI 注册 **`ReadOnlyRedisI18nL2CacheStore`**（仅委托 `get`，`put`/`evict*` 全部 no-op），彻底杜绝空哨兵写入共享 L2；
  3. 在 `ext-i18n` 中注册 `ExtI18nWarmupRunner` 监听 `ApplicationReadyEvent`，异步预热全部启用语种的平台基线（`scope = "0"`）与活跃租户桶写入 L2，并在完成后广播一次全量 Pub/Sub 失效以清除 `cloud-auth` 启动竞态期可能缓存的空 L1；后续每次后台写操作统一在事务 `afterCommit` 刷新受影响桶并广播。

### 2.2 `isTenantPackageGated = false` 全员切语与 `platform_only = 1` 语种写权收口

- **决策**：
  1. `SolidI18nExtensionDescriptor` 显式声明 `exposeBeforeLogin() = true`、`isTenantPackageGated() = false`，使扩展开启后全系统登录页与主顶栏语言切换器始终对所有员工可用；
  2. `64000 多语言管理` 菜单本身（`platform_only = 0`）仍严格受租户套餐与 RBAC 权限码管控，并将 **`64002`（`ext:i18n:lang-manage`）标记为 `platform_only = 1`**，叠加服务端 `ownerTenantId == 0 && effectiveTenantId == 0` 强校验，确保仅平台非观察态可维护全局语种。

### 2.3 零改内核 DDL 的读侧只读拷贝翻译（`SolidI18nTranslator`）

- **决策**：
  1. 在 `ateng-solid-common` 新增纯 Java `spi/i18n` `SolidI18nTranslator` 与 `Noop` 自动装配（`ateng-solid-system-api` 零增量）；
  2. 仅在运行态接口 **`/admin/auth/routes`**（`RemotePermissionServiceImpl#toRouteMenuDTO`，单次 `translateBatch` 映射 `menu.{id}.title`）与 **`/admin/system/dict/data/type/{dictType}`**（`SysDictQueryService#listActiveDataByType`，命中 `DictDataCache` 后构造全新 `DictDataVO` 拷贝列表映射 `dict.{dictType}.{dictValue}`）按请求语种翻译，**严禁回写 `DictDataCache` 原对象**；管理态 CRUD 接口保持原文；
  3. 静态枚举复用 `B75` `EnumDictionaryRegistry` 自动监听 `*MessageRefreshEvent`（匹配 `I18nMessageRefreshEvent`）热刷新；异常翻译复用 `B74`/`B75` 保留业务层显式传入的自定义动态拼接文案，防误覆写与跨服双重改写。

### 2.4 双表无软删物理删除模型与 `UI` 命名空间强 `ETag` 隔离

- **决策**：
  1. `ext_i18n_language`（纳入 `mybatis-plus.tenant.ignore-tables`）与 `ext_i18n_message`（`TenantAware<Long>`，`uk_ext_i18n_msg_tenant_locale_key (tenant_id, locale_code, message_key)`）均采用**无软删物理表**（`BaseEntity`，变更由 `@OperateLog` 留存审计），物理删除租户覆写行即无损还原平台基线，根绝二次碰撞；
  2. 固定 5 类分类（`UI` / `ERROR` / `MENU` / `DICT` / `ENUM`）及键前缀强校验 + 原型污染段拦截；`/public/ext/i18n/bundle` 纳入网关 `exclude-paths`（非 `anonymous-only-paths`）与 `crypto`/`sign` 排除（吃透 `C23` 跳过 `304`/`204`），**仅下发 `UI` 分类启用词条**，强 `ETag` 纳入 `effectiveTenantId + resolvedLocale + contentDigest` 并输出 `Cache-Control: private, no-cache` 与 `Vary: Accept-Language, X-Locale, satoken-admin, X-Tenant-Id`。

### 2.5 前缀隔离、Cloud `prod` Fail-Fast 与双轨原地热切换

- **决策**：
  1. `ExtI18nEnvironmentPostProcessor` 单开关联动 `ateng.boot.i18n.enabled`，并将 L2 键前缀与 Pub/Sub 频道纳入全局 `${SOLID_REDIS_KEY_PREFIX:solid:}` 隔离；`ExtI18nProdFailFastGuard` 在 `prod + enabled=true` 时于 Cloud 态强制校验 `StringRedisTemplate` 与 L2/PubSub 开启（单体允许降级 L1+DB 并打 `WARN`）；
  2. 双轨统一增补第 7 核心壳位 `'login-header-right'` 并原地 5 步热切（不整页 `location.reload()`）：自研端保持零 `vue-i18n`，新增无静态扩展依赖的 `src/utils/locale.ts` 薄桥串联 `U38`/`U39` 与按需组件库降级；VBen 端保持零改 `packages/*` 与 `widget.languageToggle = false`，经 `#toolbar` 挂载并在 `createAppMessageLoader` 增加远端动态覆写钩子规避 `setLocaleMessage` 覆写暗坑，同时补齐 `clearDictCache()` 全量通知与 `useEnum` 失效订阅。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **`cloud-auth` 词条读取与防投毒** | 拆为 3 模块新增 `ext-i18n-api` 走 Dubbo 冷回源；或先改上游 `ateng-boot-i18n` 加只读模式 | 额外引入 `-api` 切片与跨服 RPC 违背极简设计且增加 `cloud-auth` 故障面；通过已开放的 `I18nL2CacheStore` SPI 装配只读适配器与预热广播即可零补丁闭环 |
| **运行态切换门禁** | 将 `isTenantPackageGated` 设为 `true` | 未购置多语言管理菜单的租户员工登录后切换器会从顶栏消失，导致“登录前能切、登录后消失”的割裂体验 |
| **词条表删除语义** | 沿用 `BaseFullEntity` 软删除（`deleted = 0/1`） | 租户“覆写 ➔ 还原基线 ➔ 再覆写 ➔ 再删除”会直接撞破 `(tenant_id, locale_code, message_key, deleted)` 唯一索引 |
| **公开语言包范围** | `/public/ext/i18n/bundle` 全量下发含 `ERROR`/`MENU`/`DICT`/`ENUM` 全部词条 | 后端词条均已在服务端翻译完成，全量下发会增大登录前载荷、暴露内部菜单与错误结构，且改一条错码会引发全站前端缓存雪崩 |
| **双轨前端接缝** | 在自研端强制引入 `vue-i18n`；或修改 VBen `packages/locales/src/i18n.ts` | 自研端引入 `vue-i18n` 属于无收益重型依赖扩张（不重构存量页面）；VBen 严守 `packages/*` 零入侵以便平滑跟进上游 |

---

## 4. 关联后果与约束

1. **共享内核与守卫增量**：`ateng-solid-common` 新增 `spi/i18n` 与 `I18nCommonAutoConfiguration`；`RemotePermissionServiceImpl` 与 `SysDictQueryService` 接入读侧拷贝翻译；`ArchitectureGuardTest` 纳入双切片与 `/public/ext/i18n/**` `@Anonymous` 守卫，`ResultCodeSegmentTest` 纳入 `125000 ~ 125999` 与底座 `68001 ~ 68999` 零碰撞校验。
2. **双切片拓扑与多端配额**：`ateng-solid-ext-i18n-runtime` 装配至 `bootstrap` / `cloud-auth` / `cloud-system`，`ateng-solid-ext-i18n` 装配至 `bootstrap` / `cloud-system`（Flyway `ext_i18n` 顺位 `240`、2 张无软删物理表、`64000 ~ 64009` 种子、`125001 ~ 125016` 错误码）；网关三处配置新增 `solid-ext-i18n-public`（`order: -10`，`exclude-paths` + 排 `crypto`/`sign`）与 `solid-ext-i18n`；`scripts/customize/extensions-manifest.mjs` 注册 `id: 'i18n'` 并在裁剪后保留内核 `'login-header-right'` 与 `src/utils/locale.ts` 零报错。
3. **底座前置门禁**：`B73`~`B75`（`#1257`~`#1259`）、`C22`~`C23`（`#223`~`#224`）与 `U38`~`U39`（`#409`~`#410`）均已在本地刷新 `-SNAPSHOT` / Yalc 并验真；合入 `main` 与正式发版前须锁回递进正式版本号。
