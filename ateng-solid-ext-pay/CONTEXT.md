# ateng-solid-ext-pay

统一商业支付中心可插拔业务扩展上下文（`extensionId = "pay"`，单轨双库 Flyway 模块 `ext_pay` 顺位 `250` 建 6 张租户隔离表与 `65000 ~ 65011` 菜单权限种子，专属错误码段 `126001 ~ 126022`）。向内实现并注册 `ateng-solid-common` 声明的 [`PayGatewayService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/pay/PayGatewayService.java) 统一支付网关与 [`OpenWebhookEventDescriptor`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/open/OpenWebhookEventDescriptor.java) 三项标准事件目录，并同时承载管理后台配置/交易/对账与公开防伪异步回调入口。

## Language

- **逻辑商户键（Logical Merchant Key, `extpay:t{tenantId}:{merchantCode}`）**：在底座 `NamedMerchantRegistry` 全局键空间中按租户 ID 与租户内唯一不可变编码拼接而成的严格命名空间路由键，由 `ExtPayMerchantConfigProvider` 与 `ExtPayMerchantCacheCoordinator` 协同按租户严格解析并广播集群 Pub/Sub 失效，物理隔离不同租户对相同外部通道的商户凭据与负缓存。
  _Avoid_：使用裸 `merchantCode` 或所谓“平台共享商户（`platform_shared`）”跨租户混用微信/支付宝私钥与收款账户，引发多租户资金串户或账务清分越权。

- **双列敏感隔离与写后只读掩码（Dual-Column Config & Write-Only Secret Masking）**：将公开参数（`public_config_json`）与私钥/证书/`apiV3Key`/`mockSecret`（`secret_config_json`，使用 `@StrictEncrypt` 落库加密）物理分列；管理端接口永不回显敏感明文，仅返回配置存在性布尔标记与不可逆掩码摘要，编辑留空默认保留原值，切换微信验签模式（`PUBLIC_KEY` ⇄ `AUTO_CERT`）或支付宝证书模式（普通公钥 ⇄ 证书）时主动擦除废弃旧密文。
  _Avoid_：向前端透传解密私钥或 `apiV3Key`、将 `secret_config_json` 设为可明文读取，或在切换模式后遗留旧密文导致底座初始化分流误判。

- **停用保在途闭环（Disable-New-Allow-In-Flight）**：将支付商户停用（`status = 1`）时仅物理阻断新的统一下单与沙箱开单（抛 `126003`），同时有意识地放行历史未完结支付单的异步回调入账结算、单订单锁原路退款与 T-1 对账核对；存在任何历史订单或退款单的商户禁止删除（抛 `126004`）。
  _Avoid_：一刀切关闭已停用商户的配置加载，导致用户已完成支付却卡死无法入账，或顾客在途订单无法原路退款。

- **防伪单入口回调与原生渠道应答（Anti-Spoof Notify Gateway & Raw Channel Ack）**：所有外部异步通知统一汇聚至 `POST /public/ext/pay/notify/{channel}/{notifyToken}`（控制器标注 `@Anonymous` 并在限流与 Cloud `crypto/sign` 父键围栏外单独放行），通过 24 位高熵不可预测令牌单向索引租户与商户并在限流 256KB 流读后转入 `TenantContextHolder.runWithTenant(...)` 执行；对于网关透传的 `wechat`/`alipay` 原始头与表单报文保持零篡改，最终直接返回渠道原生 HTTP 状态与正文（绝不包装 `Result<T>`）。
  _Avoid_：沿用底座自带 `ateng.boot.pay.callback.enabled=true` 无令牌默认回调路由，或在回调控制器外包一层 `Result<T>` 导致微信/支付宝渠道持续重投 24 小时。

- **无长事务防重付/单订单锁防超退与三源不可变对账（Lock-Supported Short-TX Gateway & Streaming Reconcile）**：统一下单与原路退款一律将外部渠道 HTTP 调用置于本地事务之外（严禁持数据库连接等待网络 I/O）；同租户同 `(bizType, bizOrderNo)` 已达 `SUCCESS` 拦截双付（`126008`）；退款通过单订单互斥锁 `extpay:lock:refund:{payOrderNo}` 累算 `SUCCESS + PENDING` 防并发超退（`126012`）；日终对账汇流 `CHANNEL_DOWNLOAD`、`MOCK_GENERATE` 与 `MANUAL_UPLOAD`（CSV/ZIP/GZIP），交由 `PayBillParser` 以 `O(1)` 内存流式比对并仅以 `is_latest = 0` 保留历史批次。
  _Avoid_：在 `@Transactional` 内直连微信/支付宝网关拖垮连接池，仅凭扣减前瞬间静态余额判断退款触发并发超退，或重跑对账直接覆写/删除历史对账批次与人工核销记录。

- **单商户双 AppID 复用（Single-Merchant Dual AppID）**：同一租户的单一微信直连商户配置保留一套商户号、私钥与证书，同时支持可选附加 `appPayAppId` 专用于原生 `APP` 场景收单覆写（留空回退主 `appId`），实现微信小程序 `JSAPI` 与原生 App `APP` 零密钥冗余共存。
  _Avoid_：为同一微信商户号强制录入两份相同私钥与证书的冗余商户记录。

## Boundaries

- **向内允许依赖**：`ateng-solid-common`、`ateng-solid-system-api`（仅 `RemoteTenantService` 校验回调目标租户可用性）、`ateng-boot-pay`、`ateng-boot-web`、`ateng-boot-mybatis-plus`、`ateng-boot-satoken`、`ateng-boot-flyway` 及可选 `ateng-boot-redis`（`prod` 强制存在 `StringRedisTemplate`）。
- **绝对禁止依赖**：`ateng-solid-system` 实现、`ateng-solid-auth`、`ateng-solid-security`、`ateng-solid-bootstrap`、`ateng-solid-cloud-*`、任意 sibling `ext-*` 模块（如 `ext-open-platform` 与 `ext-file`）、`@Value`、`@RefreshScope` 与字段注入。
- **扩展独立与生产红线**：对跨模块事件解耦仅发布 `common` `DomainEvent` 与实现 `OpenWebhookEventDescriptor`；`prod` Profile 严禁开启 `allowMockInProd` 或使用回环/占位符回调基址。
