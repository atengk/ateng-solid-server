# ADR-0024: 统一商业支付中心扩展 (`ext-pay`) 多租户资金隔离、防伪网关与对账架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-17`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-ext-pay`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [Wave 3 (P2) 总蓝图](../../../docs/specs/phase2-wave3-p2-extensions-blueprint.md) · [`Spec 10A` 详细实施规格](../../../docs/specs/phase2-wave3-spec10a-pay.md) · [P2-4 统一商业支付中心三底座调研](../../../docs/specs/_research/phase2-wave3-p2-pay-foundations.md) · [`contracts.md`](../../../docs/agents/contracts.md) · [`foundation-enhancements-checklist.md`](../../../docs/specs/foundation-enhancements-checklist.md) · [`atengk/ateng-solid#190`](https://github.com/atengk/ateng-solid/issues/190) · [`#274`](https://github.com/atengk/ateng-solid/issues/274) · [`#279`](https://github.com/atengk/ateng-solid/issues/279) · [`atengk/ateng-boot#1260` (`B76`)](https://github.com/atengk/ateng-boot/issues/1260) · [`#1261` (`B77`)](https://github.com/atengk/ateng-boot/issues/1261)

---

## 1. 背景与难以逆转的约束

在收敛 Wave 3 (P2) 首波扩展 **`ext-pay`**（统一商业支付中心）详细实施规格（`Spec 10A`）时，面向 `ateng-boot-pay`、`ateng-cloud-gateway`、`ateng-solid-server`、双轨管理端与 `scripts/customize` 识别出以下高风险财务与安全边界约束：

1. **多租户商户资金串账与底座缓存穿透风险**：`ateng-boot-pay` 原生面向启动期静态 YAML 商户设计，未命中时默认回退 `defaultWechatMerchant` / `defaultAlipayApp`；若允许类似消息中心的跨租户 `platform_shared` 兜底、或按裸 `mchId`/`appId` 注册，极易在多租户场景发生资金误入平台或他人账户。经底座 `[B76]`/`[B77]` 已落地 `PayMerchantConfigProvider`、`evict(key)` 与 `fallbackToDefault = false` 开关及商户维回调锁隔离。
2. **异步回调原生字节完整性与防枚举/防重放风险**：微信支付 v3（RSA-SHA256 验签 + AES-256-GCM 解密）与支付宝（`application/x-www-form-urlencoded` 表单验签）严苛依赖原始请求体与验签头字节零改动；而网关 `crypto`/`sign` 父键此前被嵌套在 `EXT:SSO_SERVER_CFG` 围栏下，且下游 `XssFilter` 会转义表单参数；同时底座内置 `PayWebhookController` 未标注 `@Anonymous` 且开放无参默认路径。
3. **跨外部渠道并发状态机与停用商户在途资金闭环**：若外调渠道接口期间持有数据库事务会导致连接池耗尽；并发退款若无单订单锁与待退金额计数将触发超退；管理员停用商户后若粗暴拒收在途订单异步回调或阻断退款，将造成买家已扣款但系统掉单或无法退款的账务事故。
4. **共享二维码资产交叉裁剪风险**：自研端复用 `@atengk/barcode-vue/qrcode` 渲染付款码，但该依赖此前被 `auth-mfa` 独占声明，直接共享会导致单裁 `auth-mfa` 保留 `pay` 时误删依赖。

---

## 2. 核心架构决策

### 2.1 多租户严格零共享隔离、`extpay:t{tenantId}:{merchantCode}` 逻辑键与在途资金闭环

- **决策**：
  1. **严禁 `platform_shared` 跨租户商户兜底**：`ext_pay_merchant` 不设跨租户共享标志，每个租户（含平台 `0`）仅消费自有启用商户；允许租户内按渠道设唯一 `is_default`，并经 `ExtPayEnvironmentPostProcessor` 强制锁死 `ateng.boot.pay.registry.fallback-to-default = false`、`callback.enabled = false`、`transfer.enabled = false`、`profit-sharing.enabled = false`；
  2. **逻辑命名空间与集群热驱逐**：全链路统一使用 `extpay:t{tenantId}:{merchantCode}` 注册并驱逐商户，配置变更/停用/轮换令牌时通过 Redis Pub/Sub（`solid:ext:pay:merchant:evict` 含 `instanceId` 回环过滤）级联驱逐 `NamedMerchantRegistry`、`WechatPayTemplate`、`AlipayTemplate`、`WechatAutoCertificateManager` 与 `PayKeyLoader`；
  3. **商户停用保在途 & 有流水禁删**：商户停用（`status = 1`）仅拦截发起新收单（`126003`），仍放行既有在途单的异步回调验签入账、主动查单、关单、原路退款与 T-1 对账；存在任意支付单或退款单的商户硬拒止删除（`126004`），仅允许停用；支持独立 `rotate-notify-token` 轮换回调凭证。

### 2.2 双列加密校验、模式切换清理废弃密文与生产四重 `Fail-Fast`

- **决策**：
  1. 严格拆分明文 `public_config_json` 与 `StrictEncryptTypeHandler` 加密 `secret_config_json`（出网 VO 零明文，复用 `ext-message` 留空编辑 `mergeSecrets` 范式）；
  2. 入库强校私钥必须为 **PKCS#8**（拒绝 `BEGIN RSA PRIVATE KEY` PKCS#1）、微信 `apiV3Key` 为 32 字节、支付宝/微信公钥及证书为完整 X.509 PEM；每次 `mergeSecrets` 后自动擦除当前模式不使用的废弃密文字段，避免底座 `hasPublicKey()` 等逻辑误读残留旧密文；
  3. `ExtPayProdFailFastGuard` 在 `prod + enabled=true` 启动期强制校验：合法 16/24/32 字节 `crypto.secret-key`、`StringRedisTemplate` 可用、`allow-mock-in-prod == false` 以及 `public-notify-base-url` 为合法非回环 `https://` 地址。

### 2.3 正交支付与退款状态机、幂等防重付及无长事务三段式执行

- **决策**：
  1. **术语与状态正交**：`common/spi/pay` 严格分离 `PayChannelType`（`WECHAT_PAY` / `ALIPAY` / `MOCK`）与 `PayTradeScene`（`NATIVE` / `JSAPI` / `H5` / `APP` / `PC_PAGE`）；支付单主状态 `status`（`WAITING` / `SUCCESS` / `CLOSED` / `EXPIRED`）抵达 `SUCCESS` 后永不被退款改写，另设正交 `refund_status`（`NONE` / `PARTIAL` / `FULL`）与 `refunded_amount`；
  2. **幂等防重付**：`ext_pay_order` 对 `(tenant_id, biz_type, biz_order_no)` 建普通索引允许换渠道重试，但锁内检测已存在 `SUCCESS` 订单即硬拦截（`126008`），同 `idempotencyKey` 或同参数有效 `WAITING` 单直接复用既有凭据；
  3. **零长事务 + 单订单锁**：下单与退款一律遵循「短事务预落/校验 ➔ 事务外外调渠道（禁持 DB 连接）➔ 短事务 CAS 回写」；退款经 `PayLockManager` 获取单订单互斥锁强检 `refunded + pending + current <= paidAmount` 防并发超退；每 5 分钟超时扫单必须**先调 `queryOrder` 确认未付再调 `closeOrder` 置 `EXPIRED`**。

### 2.4 防伪单入口回调、四处零篡改围栏、`MOCK` HMAC 验签与三源统一对账

- **决策**：
  1. **防伪单入口与原生响应**：关闭底座控制器，自建 `@Anonymous` 单入口 `POST /public/ext/pay/notify/{channel}/{notifyToken}`（24 位 URL-safe 高熵随机令牌），前置核验令牌与所属租户有效性及 `<= 256KB` 载荷上限后直出原生渠道 `ResponseEntity<String>`（绕过 `Result<T>` 包装）；只开放 `verify_status == VERIFIED && process_status == FAILED` 日志的人工幂等重放；
  2. **四处零篡改与网关围栏解耦**：将网关 `crypto.exclude-paths` 与 `sign.exclude-paths` 父键抽离出 `EXT:SSO_SERVER_CFG` 围栏使 `sso-server` 与 `pay` 独立裁剪互不误伤；同步落实 ① `anonymous-only-paths`、② `crypto.exclude-paths`、③ `sign.exclude-paths` + `RequestRateLimiter(ApiKeyResolver 50/150)`、④ 下游 `ateng.boot.web.xss.exclude-urls`；
  3. **离线 `MOCK` HMAC 闭环**：`MOCK` 商户加密存储 32 字节 `mockSecret`，公开回调强制校验 `X-Mock-Pay-Timestamp`（`±5m`）与 `HMAC-SHA256` 签名；管理台沙箱弹窗仅向 `MOCK` 商户开放服务端代签模拟按钮，真实渠道试单硬限 `<= 1.00` 元；
  4. **三源统一 `PayBillParser` 对账**：定时（`02:30`）/手动拉取、`MOCK` 生成及人工上传本地 `.csv`/`.zip`/`.gz`（`<= 20MB`）全部统一走底座 `PayBillParser` `O(1)` 流式解析；归类 5 类标准差异（`STATUS_MISMATCH` 支持一键调渠道权威补账 `AUTO_FIXED`），批次不可变以 `is_latest` 标识最新结果。

### 2.5 `common/spi/pay`、Webhook 目录联动与 `barcode-qrcode` 前端共享计数

- **决策**：`ateng-solid-common/spi/pay` 提供零底座依赖 `PayGatewayService`、`Noop` 退避及 `afterCommit` 领域事件；`ext-pay` 实现既有 `OpenWebhookEventDescriptor` 自动注册 `pay.order.succeeded`/`pay.order.closed`/`pay.refund.succeeded` 并幂等调用 `OpenWebhookEventPublisher`；扩展根仓 `SharedFoundationAssetSpec` 支持 `adminWebPackageDependencies` 托管 `barcode-qrcode`（`owners: ['auth-mfa', 'pay']`），VBen 端维持零 `@atengk/*` 使用 `antdv-next` `<QRCode>`。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **跨租户商户兜底** | 复刻 `ext-message` 的 `platform_shared` 允许租户借用平台默认商户 | 支付直接涉及资金结算与税务归集，跨租户混收与回退默认商户会引发严重财务串账事故 |
| **商户停用策略** | 停用商户即拒绝一切回调与退款操作 | 会导致在途买家支付成功却掉单、渠道 24h 重试风暴以及已付款订单无法原路退款 |
| **公开回调通道** | 按 `merchantCode` 暴露 URL 或依赖底座 `PayWebhookController` | 可枚举租户商户且底座控制器缺 `@Anonymous` 并带无参默认路由，易被撞库与触发 ArchUnit 拦截 |
| **网关排除配置结构** | 将 `pay` 回调排除路径继续放入或混入 `EXT:SSO_SERVER_CFG` | 单独裁剪 `sso-server` 时会连带抹除 `crypto`/`sign` 父键或误删支付回调豁免，造成线上验签崩溃 |
| **退款聚合表达** | 用支付单主状态 `REFUND` 覆盖 `SUCCESS` 或单独强依赖 `ext-job-local` 扫单对账 | 覆盖主状态丢失部分退款中间态语义；强耦合调度扩展会打破 `requiresExtensions: []` 零依赖隔离约束 |

---

## 4. 关联后果与约束

1. **共享内核与宿主机配置增量**：`ateng-solid-common` 新增 `spi/pay` 与 `PayCommonAutoConfiguration`；三壳审计排除表追加 8 个支付敏感参数并配置 `xss.exclude-urls`；`cloud-gateway` 与 Nacos 模板新增双路由并将 `crypto/sign` 父键从 `EXT:SSO_SERVER_CFG` 解耦；`ArchitectureGuardTest` 新增 `/public/ext/pay/notify/**` `@Anonymous` 硬守卫。
2. **单模块与多端扩展边界**：`ateng-solid-ext-pay` 独占 Flyway `250`（双库 6 表）、`65000 ~ 65011` 种子与 `126001 ~ 126022` 错误码；`scripts/customize/extensions-manifest.mjs` 升级共享前端引用计数新增 `barcode-qrcode` 并注册 `pay`；双轨前端 1:1 交付 5 Tab + 沙箱收银弹窗并维持零源码共享。
3. **底座前置门禁**：`B76`（[`atengk/ateng-boot#1260`](https://github.com/atengk/ateng-boot/issues/1260)）与 `B77`（[`atengk/ateng-boot#1261`](https://github.com/atengk/ateng-boot/issues/1261)）已在隔离副本无痕刷新至本地 `1.2.2-SNAPSHOT` 并通过 `javap` 签名验真；合入 `main` 与正式发版前须锁回递进正式版本号。
