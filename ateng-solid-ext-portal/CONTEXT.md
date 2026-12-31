# Ext Portal 企业官网与内容门户扩展

面向外部访客与潜在客户的纯公开匿名企业官网、多租户 CMS 内容发布与商机留资治理上下文，单模块同源装配至单体宿主与 Cloud 系统壳。

## Language

**门户站点 (Portal Site)**:
与单个租户 1:1 绑定的独立对外官网配置聚合（`ext_portal_site`），持有全局唯一 `site_code`、在线/维护状态机与缓存乐观版本号 `site_version`。
_Avoid_: 租户系统参数（`sys_config`）、多站多实例混绑

**权威主域名 (Primary Domain)**:
站点域名表（`ext_portal_site_domain`）中标记 `is_primary = 1` 并冗余同步至站点表的规范 FQDN，作为对外 Canonical URL 与 Sitemap 绝对链接的唯一真源。
_Avoid_: 直接反射入站 `Host` / `X-Forwarded-Host` 拼装绝对链接

**站点主机标识 (Site Host Key)**:
在 Web 边界经授信代理校验并规范化提取的外网域名（`X-Portal-Host`）或受控兜底站点码（`X-Portal-Site-Code`），仅作站点反查与缓存隔离键。
_Avoid_: 公网信任匿名 `X-Tenant-Id`

**结构化区块 (Portal Section Block)**:
隶属 10 类受控白名单、持 `DRAFT`/`PUBLISHED` 状态与 `enabled` 显隐开关的首页声明式内容单元，按语言无关配置与多语种文案双表存储。
_Avoid_: 自由坐标低代码画布、裸 HTML 片段

**门户内容条目 (Portal Entry)**:
统一承载 `PAGE`、`PRODUCT`、`CASE`、`NEWS`、`NOTICE`、`DOC` 六类公开内容的领域聚合，主表管发布生命周期与语言无关关联（`extra_json`），译表管规范 Markdown 正文与本地化扩展结构（`extra_i18n_json`）。
_Avoid_: 复用内部 `ext-notice` 充当官网公告、存储裸富文本 HTML

**草稿预览令牌 (Preview Token)**:
管理端签发的 10 分钟高熵只读令牌（`ptk_`），绑定 `tenantId + targetType(HOME|ENTRY) + targetId` 且有效期内允许重复刷新，用于免暴露 `satoken-admin` 预览未发布内容与草稿区块。
_Avoid_: 向公开门户传递后台会话 Token

**场景隔离留资验证码 (Scoped Lead Captcha)**:
基于底座 `CaptchaTemplate` 并传入 `scene = "pl_" + siteTenantId` 的图形验证码，在 Redis 键空间同时物理隔离后台登录验证码与不同租户站点。
_Avoid_: 复用 `/admin/auth/captcha` 或空 `scene`

**商机留资 (Portal Lead)**:
外部匿名访客经五层防刷校验后提交的加密商务咨询记录及其不可篡改的只追加跟进时间线（`ext_portal_lead_log`）。
_Avoid_: 明文落库手机号/邮箱、可编辑删改的历史跟进记录
