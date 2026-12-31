# ADR-0032: 企业门户与内容中心扩展 (`ext-portal`) 多租户实时双门控、12 表双层多语模型、流式上传分流与五层留资防刷架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-31`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-system-api`、`ateng-solid-ext-portal`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,system}`、`ateng-solid-admin-web`、`ateng-solid-admin-web-vben`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0007（列表脱敏与详情明文契约）](../../../docs/adr/0007-api-list-masking-and-detail-plaintext-contract.md) · [根仓 ADR-0008（脚手架脱壳与裁剪体系）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [根仓 ADR-0016（企业门户 React SSR 与单扩展决策）](../../../docs/adr/0016-enterprise-portal-react-ssr-and-cms-architecture.md) · [后端 ADR-0004（确定性联系加密）](./0004-deterministic-field-encryption-and-search-boundary.md) · [后端 ADR-0029（公开双层媒体隔离）](./0029-ext-mall-architecture.md) · [第六阶段门户总蓝图](../../../docs/specs/phase6-portal-blueprint.md) · [`Spec 14A`（后端扩展与双轨管理端详规）](../../../docs/specs/phase6-spec14a-ext-portal-and-admin.md) · [`contracts.md`](../../../docs/agents/contracts.md)

---

## 1. 背景与难以逆转的约束

第六阶段官方对外官网与 CMS 内容门户（`ateng-solid-portal-web`，React 19 + React Router v8 SSR）在确立 100% 纯公开匿名 `/portal/**` 边界并彻底废止第三套 `satoken-portal` 账号体系后，后端单一官方可插拔扩展 **`ateng-solid-ext-portal`** 面临六项一旦落库建表或锁定跨端契约即难以低成本逆转的核心工程张力：

1. **单体 `@Anonymous` 登录态串染与多租户可用性/套餐双门控缺口**：`AtengSaTokenInterceptor` 在命中 `@Anonymous` 白名单后仍会执行 `syncContextIfLoggedIn`，导致单体同源场景下若管理员已登录后台，入站线程的 `TenantContextHolder` 会被静默填入管理员租户；同时 `TenantAvailabilityInterceptor` 仅拦截 `/admin/**` 与 `/app/**`。加之 `ext-portal` 受租户套餐门控（`isTenantPackageGated = true`），若仅凭域名缓存反查而不实时复核租户状态与套餐授权，停用或退订租户的独立官网仍会被外部访问甚至串回平台默认站。
2. **内核全局 `5MB` Multipart 红线与 `50MB` 公开白皮书上传冲突**：`bootstrap` 与 `cloud-system` 全局 `spring.servlet.multipart.max-file-size` 锁死为 `5MB`（防 OOM 基线），但门户公开下载资料（PDF/Office/ZIP）业务上限为 `50MB`。若盲目放宽全局 Multipart 上限会破坏全站内存防线；若为低频后台上传复刻 `ext-file`/`ext-task-center` 全套三模分片上传状态机又过度复杂。
3. **12 表精炼边界与多语种结构化扩展字段的归属冲突**：既要将 6 类公开内容聚合收敛至 12 张对称物理表，又必须承载原型已锁定的多语种结构化字段（产品的本地化规格表键名、客户案例的本地化客户名称与量化指标标签、新闻本地化标签），以及解决次语种缺译时的真 SEO 纯净度问题与多语从表重建唯一键冲突问题。
4. **零版本副表前提下的草稿预览体验与首页未发布编排矛盾**：门户运营既需要在不膨胀出独立 `*_draft` / `*_revision` 副表的前提下直接编辑并发布内容，又需要能够安全预览未发布的文章、定时发布稿以及尚未上线的首页新区块，且绝不允许把后台 `satoken-admin` 凭据泄露至公开门户端。
5. **纯匿名留资防刷、验证码隔离与海外双语必填边界**：公网匿名表单极易遭受脚本灌水、跨接口验证码重放（若复用后台登录验证码则与 `cloud-auth` 耦合并被 `ateng.solid.auth.captcha-enabled=false` 击穿）以及恶意手机号轰炸；同时海外英文站访客常仅填写企业邮箱而不填国内手机号，且列表需脱敏而详情与管理检索需明文精确匹配。
6. **高并发只读缓存一致性与浏览/下载计数写放大冲突**：官网详情页与下载中心面向高并发公网与搜索引擎，需输出强 `ETag`/`304` 与短 TTL SSR 缓存；若每次阅读或下载直接 `UPDATE` 数据库，既锁表又击穿缓存。

---

## 2. 核心架构决策

### 2.1 可信代理域名提取、双实时门控与零反射安全闭环

- **决策**：
  1. **物理对端授信的 `X-Portal-Host` 提取链与兜底协议**：`PortalSiteResolver` 仅当请求物理直连对端命中 `ateng.boot.web.trusted-proxies` 时，按 **`X-Portal-Host` ➔ `X-Forwarded-Host` 首项 ➔ `Host`** 提取并规范化主机名（去空白、小写 `Locale.ROOT`、剥端口与尾点、严校 RFC 1035/1123 FQDN）；非授信直连一律忽略转发头仅信 `Host`。本地开发或未绑域名兜底通过专用只读头 **`X-Portal-Site-Code`**（兼容查询参数 `?siteCode=`）触发，生产环境默认关闭 `allow-site-code-fallback`（按需显式开启）。
  2. **彻底忽略入站 `TenantContextHolder` 并执行“可用性 + 套餐授权”双实时门控**：域名映射缓存（L1 30s + L2 10m + 负缓存 60s）仅存 `domain ➔ (siteId, tenantId)`，**严禁在门户 L1 缓存租户可用态或套餐裁决**。单租户关闭时锁定平台租户 `0`；多租户开启时，经 `TenantContextHolder.runWithoutTenant` 反查得到 `siteTenantId` 后，对非平台租户每次实时核验 `RemoteTenantService.isTenantAvailable(siteTenantId)`（纯 Redis L2 `TenantStatusCache`）及 `RemoteExtensionService.resolveTenantGrantedExtensions(siteTenantId, List.of("portal"))`，任一未通过或未知域名一律 Fail-Closed 返回 `404`（`131001` / `131003`），**绝不回落平台默认租户 `0`**。校验通过后全程在 `TenantContextHolder.runWithTenant(siteTenantId, ...)` 内执行。
  3. **站点状态机、主域名原子不变量与零反射**：`ext_portal_site` 持有 `status`（`1` 在线 / `0` 维护下线，维护态截断公开请求返回 `131002`，放行管理端与 `ptk_` 预览）。Flyway `300` 仅为平台默认租户 `0` 写入最小可运行默认站点骨架（确保单租户零配置启动立即可访问 `/`），非平台租户在首次进入管理端站点配置页时自动懒初始化（`site_code` 默认对齐 `tenant_code`）。主域名切换在单事务内原子翻转并同步 `ext_portal_site.primary_domain` + 递增 `site_version`；存在其他已绑域名时禁止直接删除当前主域名（`131006`），防静默改变 SEO Canonical。所有对外 Canonical 与 Sitemap 绝对 URL 严格取自 `primary_domain`，零反射入站请求头。

### 2.2 守住全局 `5MB` Multipart 的双轨上传分流与禁裸 SVG 媒体隔离

- **决策**：
  1. **零放大全局 Multipart 的双轨上传分流**：维持内核全局 `spring.servlet.multipart.max-file-size = 5MB` 不动。公开图片上传（`POST /admin/ext/portal/media/upload`）上限对齐 `ext-mall` 收敛至 **`5MB`** 并采用标准 `MultipartFile`，零改造直连 `@atengk/editor-vue` 与 VBen 编辑器；公开下载资料上传（`PUT /admin/ext/portal/downloads/upload`，上限 **`50MB`**）采用 **`consumes = application/octet-stream`** 原始二进制流单端点直传，经有界流限长落受控临时文件 ➔ 独立 `StorageGuard` 严格魔数校验 ➔ `StorageOperations.upload` ➔ `finally` 物理清理临时文件，配套 Cloud 网关管理端路由 `60s` 超时，彻底避开 `5MB` Multipart 限制且免建分片会话状态机。
  2. **公开双路径隔离、严禁裸 `.svg` 与 `objectKey` 持久化**：图片归口 `public/{tenantId}/portal/media/{folder}/{uuid}.{ext}`（白名单 `jpg/jpeg/png/webp/gif/ico`，**永久封禁 `.svg`** 根治 Stored XSS）；下载资源归口 `public/{tenantId}/portal/downloads/{uuid}.{ext}`（白名单 `pdf/docx/xlsx/pptx/zip`）。数据库仅存相对 `objectKey` 或无临时签名参数的 `https://` 外链（禁持久化预签名 URL），公开渲染时按 `public-base-url` 动态拼装稳定 CDN 直链或降级签发预签名地址（图片 `inline` 2h，资料下载 `attachment` 30m 经 `/storage/local/download` 透传）。

### 2.3 12 表删改边界、双层扩展 JSON、缺译严格过滤与未启用语种拦截

- **决策**：
  1. **8 张配置/映射/从表/日志无软删 + 4 张核心业务主表逻辑删除**：
     - 无软删（8 表）：`ext_portal_site`（单行永久配置）、`ext_portal_site_i18n`、`ext_portal_site_domain`（物理删支持域名即时换绑）、`ext_portal_nav`（物理删防树残影）、`ext_portal_page_block` & `ext_portal_page_block_i18n`（物理删支持自由重建编排）、`ext_portal_entry_i18n`（物理删消除单语种译文删后重建唯一键冲突）、`ext_portal_lead_log`（只追加不可篡改跟进审计）；
     - 逻辑删除（4 表，`BaseLogicEntity` + `deleted BIGINT DEFAULT 0`）：`ext_portal_category`、`ext_portal_entry`、`ext_portal_download`、`ext_portal_lead`（表间严格受删除前引用校验守卫）。
  2. **12 表内多语分层与双层扩展 JSON**：无独立译表的 `nav`/`category`/`download` 采用同表 `*_i18n_json` 存短文本多语；`ext_portal_entry` 将扩展元数据拆为 **主表 `extra_json`（跨语种结构化关联，如关联案例/产品/下载 ID 列表与外链 URL）** 与 **翻译子表 `ext_portal_entry_i18n.extra_i18n_json`（强本地化结构，如产品规格表键名、案例客户名与量化指标标签、新闻标签）**，彻底消除多语嵌套混杂。
  3. **次语种缺译严格过滤与未启用语种硬拦截**：公开请求显式传入不在 `enabled_locales_json` 内的语种码直接返回 `404`（`131004`）；内容条目缺目标语种译文时，次语种列表与搜索严格过滤不返回、直访详情返回 `404`（`131010`），保证搜索引擎跨语种收录绝对纯净；站点基础信息、导航与首页区块缺译则优雅回退站点 `default_locale` 保障页壳完整。

### 2.4 单行发布流转、区块草稿态、`ptk_` 重复刷新预览与 URL 强校验

- **决策**：
  1. **单行状态机与区块草稿态**：`ext_portal_entry` 实行单行 `DRAFT ➔ SCHEDULED ➔ PUBLISHED ➔ OFFLINE` 状态流转（不设独立历史版本副表），已发布条目更新保存即刻生效并递增 `site_version`；`ext_portal_page_block` 同时持有 `status`（`DRAFT` / `PUBLISHED`）与 `enabled`（`1`/`0`），使未发布的新区块或改版区块可先停留在草稿态经 `ptk_` 预览首页效果再发布上线。
  2. **10 分钟可重复刷新 `ptk_` 草稿预览令牌**：`POST /admin/ext/portal/preview-token` 签发高熵只读令牌 `ptk_...`（绑定 `tenantId + targetType(HOME|ENTRY) + targetId`），10 分钟有效期内**允许重复刷新读取**以支撑边改边预览（单机无 Redis 降级进程内 TTL 缓存，`prod` 强制 Redis），访问带 `?previewToken=` 时强制输出 `Cache-Control: private, no-store`、忽略站点维护态且不触发阅读数递增，绝不向公开端传递 `satoken-admin`。
  3. **10 类区块强校验与全站安全协议白名单**：服务端仅放行 10 类白名单 `blockType`，强制校验单区块 JSON 体积上限（`64KB`）、核心必填键与数组上限（如 `stats <= 6`、`features <= 12`、`faq <= 30`、`logo_wall <= 36`）；所有导航/CTA/社媒/媒体 URL 仅允许站内相对路径 `/...`（禁 `//`）或 `https://`/`http://`（媒体外链仅 `https://`），严禁 `javascript:`、`data:`、`vbscript:` 入库。

### 2.5 场景隔离留资五层防刷、确定性加密与异步计数缓存闭环

- **决策**：
  1. **独立场景验证码与五层防刷**：`GET /portal/captcha` 消费 `CaptchaTemplate` 并传入 **`scene = "pl_" + siteTenantId`**（最长 22 字符），在 Redis 键空间物理隔离后台登录验证码与不同租户站点，受独立开关 `ateng.solid.ext.portal.lead.captcha-enabled`（默认 `true`）控制；叠加 Cloud 网关写路由 IP 限流（`order: -10`）、应用层 `@RateLimiters`（短/长窗 IP + `contact_hash` 同目标 `3次/小时` 防轰炸）、隐藏蜜罐 `websiteTrap` 命中返回**静默假成功**（HTTP `200` + 伪造流水号，不落库不发通知）与 `@Idempotent` 请求指纹防抖。
  2. **双语兼容必填、确定性加密与弱联动触达**：留资表单要求 **`phone` 与 `email` 至少填写一项**（双填均校验格式）；`phone` / `email` 标注 `@FieldEncrypt(deterministic = true)` 对齐后端 `ADR-0004` 支持管理端精确检索，列表出参 `@FieldSensitive` 脱敏、Fesod 导出 `@ExcelSensitive` 脱敏（同步流式上限 `10,000` 行），敏感入参纳入三壳 `operate-log.default-exclude-params`。站点表持久化留资站内信接收人与外部消息模板配置，留资提交 `afterCommit` 后零编译耦合弱联动 `NoticeSendService` 与 `MessageSendService.sendAfterCommit`（均自动退避 `Noop`）。
  3. **强 `ETag`/Pub/Sub 缓存、定时发布与 60s 异步计数**：公开只读接口基于 `site_version` 输出强 `ETag`/`304` + `afterCommit` 刷 L2 + Pub/Sub 清 L1（无 Redis 退化有界 LRU）；每 60s 定时发布扫表前置校验租户可用性与套餐授权，批尾统一递增 `site_version`；阅读量与下载量（`GET /portal/downloads/{id}/url` 返回统一 JSON 并叠加 60s 同 IP 去重计数）经 Redis `HINCRBY`（无 Redis 退化内存桶）每 60s 异步批写 DB，零击穿缓存。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **公开访问租户授权校验** | 仅校验 `isTenantAvailable` 或将套餐授权缓存在门户本地 L1 | 租户退订或降配移除 `portal` 套餐后仍可继续公开展示官网，破坏 `isTenantPackageGated=true` 商业闭环；多实例下本地 L1 会导致停权延迟不一致 |
| **50MB 公开资料上传方案** | 放宽全局 `spring.servlet.multipart.max-file-size` 至 `50MB`，或引入全套三模分片上传表与会话状态机 | 放大全局 Multipart 会削弱全站接口防 OOM 基线；全套分片上传为低频后台文档上传引入过多表、定时孤儿清理与双端上传代码复杂度；单端点有界原始流恰到好处 |
| **次语种缺译内容处理** | 自动回退展示默认语种全文并附加提示 | 会导致英文路径 `/en-US/...` 输出整篇中文内容，引发搜索引擎判定跨语种重复页面与降权；保留页壳/区块回退而对内容正文严格过滤更符合真 SEO |
| **蜜罐字段命中处理** | 直接返回 HTTP `400` 明确提示参数非法 | 容易暴露蜜罐字段名给自动化攻击脚本，使其迅速剥离该字段继续灌水；返回静默假成功可有效消耗与迷惑爬虫且零污染数据库与销售通知 |
| **留资联系方式必填规则** | 强制手机号与邮箱双必填 | 对启用英文站的海外访客不友好（无国内 11 位手机号），至少一项必填兼顾国内电话跟进与海外邮件跟进 |
| **双版本草稿表设计** | 为内容和首页区块各建独立 `*_draft` / `*_revision` 副表 | 会使表规模膨胀至 16+ 张且大幅提高双管理端表单与联调复杂度；单行状态流转 + 区块 `DRAFT`/`PUBLISHED` + 10 分钟可刷新 `ptk_` 已充分覆盖发布前所见即所得需求 |

---

## 4. 关联后果与约束

1. **模块与配额冻结**：新建单模块 `ateng-solid-ext-portal`（双态同源挂 `bootstrap` 与 `cloud-system`，零新增 Dubbo 契约、不入 `cloud-auth`），独占双库 Flyway `ext_portal`（顺位 `300`，12 表）、确定性菜单权限种子 `70000 ~ 70605`（号段 `70000 ~ 70999`，全部 `platform_only = 0`）与业务错误码段 `131000 ~ 131999`（精确 24 项 `131001 ~ 131024`，其中 `131012` 锁定留资验证码无效对齐门户原型）。
2. **网关防线、脱敏、审计与生产熔断**：Cloud 网关在 `# === EXT:PORTAL_CFG:START/END ===` 围栏内同步三源 3 条路由（`solid-ext-portal-public-write` `order:-10`、`solid-ext-portal-public-read` `order:0`、`solid-ext-portal-admin` `60s` 超时）及三处安全白名单（`/portal/**` 全量进 `anonymous-only-paths`、`crypto.exclude-paths`、`sign.exclude-paths`，严禁进 `allow-header-paths`）；三壳 `operate-log.default-exclude-params` 追加 `captchaCode`、`websiteTrap`、`previewToken`；`AuditDiffService` 弱联动覆盖 `PORTAL_SITE` / `PORTAL_DOMAIN` / `PORTAL_BLOCK` / `PORTAL_ENTRY` 4 类核心治理变更；`ExtPortalProdFailFastGuard` 守护多租户 Redis、`public-base-url` HTTPS、`CaptchaTemplate` 及 `allow-site-code-fallback` 默认关闭基线。
3. **架构守卫与双轨前端约束**：`ArchitectureGuardTest` 增补规则 44 ~ 47（跨扩展零耦合、非 Web 核心包零 `jakarta.servlet`、`/portal/**` 强制 `@Anonymous` 且 `/admin/ext/portal/**` 严禁 `@Anonymous`、防裸用入站租户上下文）及 `ResultCodeSegmentTest` 锁定 `131000~131999`；自研管理端增装已发版锁定的 `@atengk/editor-vue@^1.3.0`（`v-model:markdown`），VBen 端零新增外部 npm 依赖复用内置 `markdown-it` + `dompurify` 封装双栏 Markdown 编辑器，后端 Markdown/JSON 写端点统一标 `@XssIgnore`。
