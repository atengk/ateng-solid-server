# ateng-solid-ext-pay 统一商业支付中心模块

本模块是 `ext-pay`（基于 `ateng-boot-pay` 底座并面向业务域开放统一网关口的商业支付中心）在双态（单体 `bootstrap` 与分布式 `cloud-system`）共享业务内核下的**全功能主实现、单轨双库 Flyway 迁移（顺位 `250`）、7 控制器 28 端点（27 管理端 + 1 防伪单入口异步回调）、双列加密商户托管与防超退/三源对账安全引擎**；严守“绝无 `platform_shared` 跨租户代收混清”铁律，并通过 [`PayGatewayService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/pay/PayGatewayService.java) 面向内部业务域与远期多端透出标准收单/退款/查单能力，同时经 `afterCommit` 发布 3 项领域事件与标准出站 Webhook 事件。

---

## 0. 对外契约与能力全景速查矩阵

| 控制器 / 能力域 | 路由前缀 / 载体 | 端点数 / 方法数 | 核心权限 / 门控 | 设计约束与安全红线 | 实现与测试锚点 |
| :--- | :--- | :---: | :--- | :--- | :--- |
| 多租户商户通道配置 | [`PayMerchantController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayMerchantController.java) (`/admin/ext/pay/merchants`) | 8 | `ext:pay:merchant:query`<br/>`ext:pay:merchant:manage` | 编码与渠道不可变；双列存储仅返状态与掩码；PKCS#8 私钥拒 PKCS#1、32B `apiV3Key`、X.509 公钥/PEM 强校验；模式切换自动擦除废弃密文；独立轮换 24 位 `notifyToken` 并广播热驱逐；停用保在途、有流水禁删 `126004` | [`PayMerchantService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayMerchantService.java)<br/>[`PayMerchantConfigValidatorAndEvictTest`](./src/test/java/io/github/atengk/solid/ext/pay/support/PayMerchantConfigValidatorAndEvictTest.java) |
| 支付订单台账与运维 | [`PayOrderController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayOrderController.java) (`/admin/ext/pay/orders`) | 4 | `ext:pay:order:query`<br/>`ext:pay:order:operate` | 按租户检索支付单与退款单关联明细、实时向渠道主动查单补推进终态，以及先查后关手动关单（已实付自动转推进 `SUCCESS`，非 `WAITING` 抛 `126010`） | [`PayTradeAdminService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayTradeAdminService.java)<br/>[`ExtPayMerchantLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayMerchantLifecycleAndApiIntegrationTest.java) |
| 退款台账与并发防超退 | [`PayRefundController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayRefundController.java) (`/admin/ext/pay/refunds`) | 4 | `ext:pay:refund:query`<br/>`ext:pay:refund:create` | 订单互斥锁 `extpay:lock:refund:{payOrderNo}` 三段式防并发超退（累加 `SUCCESS + PENDING`，超额抛 `126012`）；停用商户放行在途退款；同步回执或查退 CAS 更新主单 `PARTIAL`/`FULL` | [`PayGatewayServiceImpl`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayGatewayServiceImpl.java)<br/>[`ExtPayTradeAndNotifyIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayTradeAndNotifyIntegrationTest.java) |
| 异步通知日志与重放 | [`PayNotifyLogController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayNotifyLogController.java) (`/admin/ext/pay/notify-logs`) | 3 | `ext:pay:notify:query`<br/>`ext:pay:notify:replay` | 通知日志只读分页与详情（白名单请求头 + `<=16KB` 截断原始报文）；人工重放严格限定 `verify_status == VERIFIED && process_status == FAILED`（否则抛 `126017`） | [`PayNotifyService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayNotifyService.java)<br/>[`PayCoreEngineUnitTest`](./src/test/java/io/github/atengk/solid/ext/pay/PayCoreEngineUnitTest.java) |
| 三源日终对账与处置 | [`PayReconcileController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayReconcileController.java) (`/admin/ext/pay/reconcile`) | 6 | `ext:pay:reconcile:query`<br/>`ext:pay:reconcile:operate` | `CHANNEL_DOWNLOAD` / `MOCK_GENERATE` / `MANUAL_UPLOAD`（CSV/ZIP/GZIP `<=20MB`）汇流 [`PayBillParser`](#2-全量-28-个-http-端点契约明细) `O(1)` 内存流式比对；重跑保持旧批次历史并仅翻 `is_latest=0`；支持 5 类差异 `AUTO_FIXED` 补账与 `HANDLED`/`IGNORED` 核销（禁重处理 `126022`） | [`PayReconcileService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayReconcileService.java)<br/>[`PayReconcileEngineUnitTest`](./src/test/java/io/github/atengk/solid/ext/pay/PayReconcileEngineUnitTest.java) |
| 沙箱收银测试与 `MOCK` 闭环 | [`PaySandboxController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PaySandboxController.java) (`/admin/ext/pay/sandbox`) | 2 | `ext:pay:sandbox:test` | 真实微信/支付宝通道强制试单金额 `<= 1.00` 元（`126019`）；仅 `MOCK` 商户支持后端代签触发 `PAYMENT` / `ORDER_CLOSED` / `REFUND` 回调完整穿透验签与状态机（`prod` 严禁 `126018`） | [`PaySandboxService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PaySandboxService.java)<br/>[`MockPayChannelExecutor`](./src/main/java/io/github/atengk/solid/ext/pay/support/MockPayChannelExecutor.java) |
| 防伪单入口异步回调 | [`PayPublicNotifyController`](./src/main/java/io/github/atengk/solid/ext/pay/controller/PayPublicNotifyController.java) (`/public/ext/pay/notify`) | 1 | `@Anonymous`（无管理态会话） | 路径段仅允许 `wechat`/`alipay`/`mock`；限制入站体 `<=256KB`（超限 `413`）；未知令牌/通道错配/软删/租户停用统一返回通用失败体零泄露；透传 `PayCallbackResponse.toResponseEntity()` 原生应答（严禁包装 `Result<T>`） | [`PayNotifyService`](./src/main/java/io/github/atengk/solid/ext/pay/service/PayNotifyService.java)<br/>[`ExtPayTradeAndNotifyIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayTradeAndNotifyIntegrationTest.java) |
| 内部网关 SPI 与环境/生产防线 | [`PayGatewayService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/pay/PayGatewayService.java) · [`ExtPayEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/pay/env/ExtPayEnvironmentPostProcessor.java) · [`ExtPayProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/pay/guard/ExtPayProdFailFastGuard.java) | 5 SPI + 3 守卫 | `@ConditionalOnProperty(enabled=true)` | 无长事务三段式下单（拦停用 `126003`、拦已付 `126008`、`WAITING` 幂等）；单开关联动并关闭底座内置回调/转账/分账/回退；`prod` 四重 Fail-Fast 强检主加密密钥、Redis、`allowMockInProd=false` 与公网 `https://` 基址 | [`ExtPayEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/pay/env/ExtPayEnvironmentPostProcessorTest.java)<br/>[`ExtPayProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/pay/guard/ExtPayProdFailFastGuardTest.java) |

---

## 1. 模块定位、表结构与权限种子

- **双态装配边界**：通过 [`ExtPayAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/pay/autoconfigure/ExtPayAutoConfiguration.java) 声明 `@AutoConfiguration(beforeName = {"PayCommonAutoConfiguration", "AtengPayAutoConfiguration"})`，同时装配于单体 `ateng-solid-bootstrap` 与分布式 `ateng-solid-cloud-system`；停用或裁剪时自动回退为 `common` 模块 [`NoopPayGatewayService`](../ateng-solid-common/src/main/java/io/github/atengk/solid/common/spi/pay/NoopPayGatewayService.java)。
- **租户套餐门控描述符**：`extensionId = "pay"`，`exposeBeforeLogin = false`，`isMonolithOnlyForFrontend = false`，`isTenantPackageGated = true`。
- **单轨双库 Flyway 迁移**（顺位 `250` = `ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 150`，历史表 `flyway_ext_pay_schema_history`，基线版本 `0`）：
  - MySQL 脚本：[`V1.0.0__ext_pay_init.sql`](./src/main/resources/db/migration/ext_pay/mysql/V1.0.0__ext_pay_init.sql)
  - PostgreSQL 脚本：[`V1.0.0__ext_pay_init.sql`](./src/main/resources/db/migration/ext_pay/postgresql/V1.0.0__ext_pay_init.sql)

### 1.1 数据库 6 张租户隔离表模型

| 表名 | 职责定位 | 关键索引与设计约束 |
| :--- | :--- | :--- |
| `ext_pay_merchant` | 多租户支付商户与渠道配置表 | 逻辑键 `extpay:t{tenantId}:{merchantCode}`（`(tenant_id, merchant_code, deleted)` 唯一）；全局高熵 24 位 `notify_token`（`uk_ext_pay_mch_notify_token` 唯一）；`public_config_json` / `secret_config_json`（`@StrictEncrypt`）双列隔离；`status=1` 停用仅禁新单；有流水禁软删 |
| `ext_pay_order` | 统一支付订单台账表 | 全局唯一 `pay_order_no`（外发 `outTradeNo`）；正交状态机 `status`（`WAITING`/`SUCCESS`/`CLOSED`/`EXPIRED`）× `refund_status`（`NONE`/`PARTIAL`/`FULL`）；`(tenant_id, biz_type, biz_order_no)` 联合索引防已付重复支付；`(status, expire_time)` 支撑扫单索引 |
| `ext_pay_refund` | 统一退款单台账表 | 全局唯一 `refund_no`；可选 `(tenant_id, pay_order_no, out_refund_biz_no)` 幂等防重；支持部分/多次退款与 `PENDING`/`SUCCESS`/`FAILED` 状态推进 |
| `ext_pay_notify_log` | 异步回调通知只读审计日志表 | 永不落库明文 `notifyToken`（仅存脱敏摘要 `notifyTokenMasked`）；留存白名单请求头 JSON、`<=16KB` 截断原始报文、验签/处理双态与 `replay_count` |
| `ext_pay_reconcile_batch` | 日终对账不可变批次表 | 全局唯一 `batch_no`；汇流 `CHANNEL_DOWNLOAD` / `MOCK_GENERATE` / `MANUAL_UPLOAD`；重跑同商户同日同类型仅将旧批次 `is_latest` 置 `0`，完整保留历史快照 |
| `ext_pay_reconcile_diff` | 对账差异明细表 | 覆五类差异（`CHANNEL_ONLY`/`LOCAL_ONLY`/`AMOUNT_MISMATCH`/`STATUS_MISMATCH`/`REFUND_MISMATCH`）；支持 `AUTO_FIXED` 自动补账与 CAS `PENDING -> HANDLED/IGNORED` 人工核销 |

### 1.2 菜单与权限码种子（`65000 ~ 65011`，`platform_only = 0`）

| 菜单 ID | 类型 | 路由 / 权限标识 | 名称 | 说明 |
| :---: | :---: | :--- | :--- | :--- |
| `65000` | `C` | `/ext/pay`（`component: ext/pay/index`） | 支付中心 | 挂于 `2000 基础配置` 目录，受租户套餐门禁管控 |
| `65001` | `F` | `ext:pay:merchant:query` | 商户配置查询 | 分页、下拉选项与详情查询（含配置状态与脱敏摘要） |
| `65002` | `F` | `ext:pay:merchant:manage` | 商户配置管理 | 新增、编辑、启停切换、轮换回调令牌与软删 |
| `65003` | `F` | `ext:pay:order:query` | 支付订单查询 | 订单台账分页与含退款关联明细详情 |
| `65004` | `F` | `ext:pay:order:operate` | 订单查单关单 | 主动同步渠道订单状态、手动关单 |
| `65005` | `F` | `ext:pay:refund:query` | 退款记录查询 | 退款单分页、详情与主动查退同步 |
| `65006` | `F` | `ext:pay:refund:create` | 发起原路退款 | 发起部分或全额原路退款 |
| `65007` | `F` | `ext:pay:notify:query` | 通知日志查询 | 异步回调日志分页与详情审计查阅 |
| `65008` | `F` | `ext:pay:notify:replay` | 通知失败重放 | 仅允许重放 `VERIFIED + FAILED` 通知记录 |
| `65009` | `F` | `ext:pay:reconcile:query` | 对账记录查询 | 对账批次与差异明细分页查阅 |
| `65010` | `F` | `ext:pay:reconcile:operate` | 对账执行与处置 | 触发/上传对账、差异实时补账（`sync-fix`）与人工核销/忽略 |
| `65011` | `F` | `ext:pay:sandbox:test` | 沙箱收银测试 | 沙箱测试下单与 `MOCK` 商户代签模拟回调 |

---

## 2. 全量 28 个 HTTP 端点契约明细

### 2.1 `PayMerchantController`（8 端点，前缀 `/admin/ext/pay/merchants`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:pay:merchant:query` | 分页查询当前工作租户支付商户列表（仅返配置状态布尔、掩码与只读回调 URL） |
| `GET` | `/options` | `ext:pay:merchant:query` | 查询启用态商户精简下拉选项（按 `isDefault DESC` 排序，支持 `channelType` 过滤） |
| `GET` | `/{id:\d+}` | `ext:pay:merchant:query` | 查询商户详情（含公开配置、脱敏状态与完整只读回调地址，永不回显明文密钥） |
| `POST` | `` | `ext:pay:merchant:manage` | 新增支付商户，强校验密钥/证书并生成唯一 24 位防伪 `notifyToken`（`MOCK` 留空自动生成 32B 随机密钥） |
| `PUT` | `/{id:\d+}` | `ext:pay:merchant:manage` | 编辑商户（编码与渠道不可变；留空保留原密文；模式切换自动擦除废弃字段并广播热驱逐） |
| `PUT` | `/{id:\d+}/status` | `ext:pay:merchant:manage` | 切换商户启停状态（停用禁开新单但放行在途回调与退款；入参 `{"enabled": true\|false}`） |
| `POST` | `/{id:\d+}/rotate-notify-token` | `ext:pay:merchant:manage` | 独立轮换 24 位高熵 `notifyToken` 并即时驱逐旧令牌路由缓存 |
| `DELETE` | `/{ids}` | `ext:pay:merchant:manage` | 软删无历史订单或退款单的商户（存在流水硬拦截 `126004`） |

### 2.2 `PayOrderController`（4 端点，前缀 `/admin/ext/pay/orders`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:pay:order:query` | 分页查询当前租户支付订单（支持单号、业务号、商户、渠道、状态、退款态与沙箱标记筛选） |
| `GET` | `/{id:\d+}` | `ext:pay:order:query` | 查询支付订单详情（含 `refundableAmount` 可退余额与关联退款单列表） |
| `POST` | `/{id:\d+}/sync` | `ext:pay:order:operate` | 事务外主动向渠道查单并同步更新本地终态（记录 `@OperateLog`） |
| `POST` | `/{id:\d+}/close` | `ext:pay:order:operate` | 手动关闭 `WAITING` 订单（先查确认未付再关单；已实付转推进 `SUCCESS`，非待付抛 `126010`） |

### 2.3 `PayRefundController`（4 端点，前缀 `/admin/ext/pay/refunds`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:pay:refund:query` | 分页查询当前租户退款单列表 |
| `GET` | `/{id:\d+}` | `ext:pay:refund:query` | 查询指定退款单详情 |
| `POST` | `` | `ext:pay:refund:create` | 发起部分或全额原路退款（获取单订单互斥锁三段式防并发超退） |
| `POST` | `/{id:\d+}/sync` | `ext:pay:refund:query` | 向支付渠道主动查退并同步 `PENDING` 退款单终态 |

### 2.4 `PayNotifyLogController`（3 端点，前缀 `/admin/ext/pay/notify-logs`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/page` | `ext:pay:notify:query` | 分页查询当前租户只读异步通知审计日志 |
| `GET` | `/{id:\d+}` | `ext:pay:notify:query` | 查看通知日志详情（含白名单请求头 JSON 与 `<=16KB` 截断原始请求/应答报文） |
| `POST` | `/{id:\d+}/replay` | `ext:pay:notify:replay` | 人工受控重放（仅允许 `verify_status == VERIFIED && process_status == FAILED`，其余拒 `126017`） |

### 2.5 `PayReconcileController`（6 端点，前缀 `/admin/ext/pay/reconcile`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/batches/page` | `ext:pay:reconcile:query` | 分页查询对账批次历史（支持 `latestOnly` 与多维条件过滤） |
| `POST` | `/batches/trigger` | `ext:pay:reconcile:operate` | 手动触发日终对账（微信/支付宝走 `CHANNEL_DOWNLOAD`，`MOCK` 走 `MOCK_GENERATE` 且支持 5 项差异注入开关） |
| `POST` | `/batches/upload` | `ext:pay:reconcile:operate` | 上传离线 CSV / ZIP / GZIP 账单（`multipart/form-data`，上限 `20MB`）流式解析比对 |
| `GET` | `/diffs/page` | `ext:pay:reconcile:query` | 分页查询对账差异明细（按处置状态升序置顶 `PENDING`） |
| `POST` | `/diffs/{id:\d+}/sync-fix` | `ext:pay:reconcile:operate` | 对 `STATUS_MISMATCH` / `REFUND_MISMATCH` 差异实时复核后自动补账并置 `AUTO_FIXED` |
| `POST` | `/diffs/{id:\d+}/handle` | `ext:pay:reconcile:operate` | 人工核销（`HANDLED`）或忽略（`IGNORED`）对账差异，强制校验备注与防重复处置 `126022` |

### 2.6 `PaySandboxController`（2 端点，前缀 `/admin/ext/pay/sandbox`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `POST` | `/create-order` | `ext:pay:sandbox:test` | 发起沙箱试单（真实微信/支付宝通道强制单笔上限 `1.00` 元）并返回收银二维码/调起凭据 |
| `POST` | `/mock-notify` | `ext:pay:sandbox:test` | 仅针对 `MOCK` 商户由后端代签并穿透公开验签通知流水线（支持 `PAYMENT`/`ORDER_CLOSED`/`REFUND`） |

### 2.7 `PayPublicNotifyController`（1 公开端点，前缀 `/public/ext/pay/notify`）

| 方法 | 路径 | 权限 | 说明 |
| :--- | :--- | :--- | :--- |
| `POST` | `/{channel}/{notifyToken}` | `@Anonymous` | 接收 `wechat` / `alipay` / `mock` 通道异步回调，按上限读流、防泄露拒止、在 `TenantContextHolder.runWithTenant` 作用域委托验签与状态机，直接返 `ResponseEntity<String>` |

---

## 3. 核心架构机制、配置与生产防线

```mermaid
flowchart TB
    PUB["PayPublicNotifyController (@Anonymous)<br/>POST /public/ext/pay/notify/{channel}/{notifyToken}"] --> NS["PayNotifyService<br/>限 256KB · 校验令牌与租户可用性<br/>委托 PayCallbackHandler 或 Mock HMAC-SHA256"]
    ADMIN["6 个后台 Controller (/admin/ext/pay/**)"] --> M["PayMerchantService<br/>PKCS#8/PEM 强校验 · Pub/Sub 集群热驱逐"]
    ADMIN --> TA["PayTradeAdminService & PaySandboxService<br/>订单/退款/沙箱(真实<=1.00元)/MOCK代签"]
    ADMIN --> REC["PayReconcileService<br/>三源汇流 PayBillParser O(1) 流式对账"]
    SPI["common/spi/pay PayGatewayService"] --> GW["PayGatewayServiceImpl<br/>停用禁新单/保在途 · 防重付 · 单订单锁防超退"]
    GW --> SET["PayTradeSettlementService<br/>短事务 CAS · afterCommit 发 3 领域事件与 3 Webhook"]
    NS --> SET
    REC --> SET
    SCH["3 定时调度器 (RedisPaySchedulerLock)<br/>超时关单(5m) · T-1对账(02:30) · 清理通知日志(04:05)"] --> GW
    SCH --> REC
```

### 3.1 `SolidExtPayProperties` 全量配置参考（前缀 `ateng.solid.ext.pay`）

| 属性名 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `enabled` | `false` | 支付扩展总开关，关闭时整套自动装配与控制器不注册且联动关闭 `ateng.boot.pay.enabled` |
| `allow-mock-in-prod` | `false` | 生产环境是否允许使用 `MOCK` 模拟通道（`prod` 下设为 `true` 启动即阻断） |
| `public-notify-base-url` | `http://localhost:28100` | 对外异步回调基址（`prod` 必填合法非回环 `https://` 基址，禁带 `?`/`#` 与占位符） |
| `default-expire-minutes` | `30` | 默认订单有效期（分钟，允许范围 `5 ~ 1440`） |
| `max-notify-body-bytes` | `262144` | 公开回调入站请求体硬上限（默认 `256KB`） |
| `notify-timestamp-window-seconds` | `300` | `MOCK` 回调时间戳防重放校验窗口（秒，默认 `±300s`） |
| `expire-scan-enabled` | `true` | 是否开启超时未支付订单扫单调度 |
| `expire-scan-cron` | `0 */5 * * * ?` | 超时订单先查后关扫单 Cron |
| `expire-scan-batch-size` | `200` | 单轮超时扫单处理条数上限（最大钳制 `500`） |
| `reconcile-enabled` | `true` | 是否开启每日自动 T-1 渠道账单对账调度 |
| `reconcile-cron` | `0 30 2 * * ?` | 每日自动 T-1 对账 Cron（凌晨 `02:30`） |
| `max-reconcile-upload-bytes` | `20971520` | 手工上传离线对账单最大字节数（默认 `20MB`） |
| `notify-log-retention-days` | `90` | 异步回调日志保留天数（`<= 0` 表示永久保留不删） |
| `notify-log-cleanup-cron` | `0 5 4 * * ?` | 异步回调日志分批物理清理 Cron（凌晨 `04:05`） |
| `notify-log-cleanup-batch-size` | `1000` | 单轮通知日志分批删除条数上限（最大钳制 `2000`） |
| `sandbox-real-channel-max-amount` | `1.00` | 沙箱测试针对真实微信/支付宝通道的单笔最高允许金额（元） |

### 3.2 `ExtPayEnvironmentPostProcessor`、`ExtPayProdFailFastGuard` 与事件目录

- **单开关环境联动（[`ExtPayEnvironmentPostProcessor`](./src/main/java/io/github/atengk/solid/ext/pay/env/ExtPayEnvironmentPostProcessor.java)）**：在最低优先级 defaults 源将 `ateng.boot.pay.enabled` 绑定至 `ateng.solid.ext.pay.enabled`，并强制默认关闭 `ateng.boot.pay.callback.enabled`、`callback.allow-default-route`、`transfer.enabled`、`profit-sharing.enabled` 与 `registry.fallback-to-default`，彻底关闭底座旁路回调与默认商户串户入口；启用时同步默认开启 `wechat.enabled=true` 与 `alipay.enabled=true`。
- **生产 4 项硬守卫（[`ExtPayProdFailFastGuard`](./src/main/java/io/github/atengk/solid/ext/pay/guard/ExtPayProdFailFastGuard.java)）**：当 `enabled=true` 且处于 `prod` Profile 时启动期强制检查：1）`ateng.boot.mybatis-plus.crypto.secret-key` 非空/非占位符且解码为 `16`/`24`/`32` 字节；2）容器存在 `StringRedisTemplate`（防止分布式退防超退锁/热点驱逐/调度锁退化）；3）`allowMockInProd == false`；4）`publicNotifyBaseUrl` 必须为非占位符、无 `?`/`#`、非回环的 `https://` 基址。
- **事务提交后事件目录**：
  - 跨模块领域事件（`common/spi/pay`）：`PaySucceededEvent`、`PayRefundedEvent`、`PayClosedEvent`；
  - 开放平台标准 Webhook 目录（[`ExtPayWebhookEventDescriptor`](./src/main/java/io/github/atengk/solid/ext/pay/support/ExtPayWebhookEventDescriptor.java)）：`pay.order.succeeded`、`pay.order.closed`、`pay.refund.succeeded`。

---

## 4. 专属业务错误码清单（`126001 ~ 126022`）

| 错误码 | 枚举名 ([`ExtPayResultCode`](./src/main/java/io/github/atengk/solid/ext/pay/enums/ExtPayResultCode.java)) | 中文语义 |
| :---: | :--- | :--- |
| `126001` | `PAY_MERCHANT_NOT_FOUND` | 支付商户配置不存在或未配置默认商户 |
| `126002` | `PAY_MERCHANT_CODE_EXISTS` | 商户编码在当前租户下已存在 |
| `126003` | `PAY_MERCHANT_DISABLED` | 当前支付商户已停用，禁止发起新交易 |
| `126004` | `PAY_MERCHANT_HAS_ORDERS` | 该商户已产生交易或退款记录，禁止删除（仅支持停用） |
| `126005` | `PAY_CREDENTIAL_FORMAT_INVALID` | 支付密钥或证书格式不合法 |
| `126006` | `PAY_CREDENTIAL_MISSING` | 当前验签或证书模式缺少必填敏感凭据 |
| `126007` | `PAY_AMOUNT_INVALID` | 交易或退款金额必须大于 0 且不超过 2 位小数 |
| `126008` | `PAY_BIZ_ORDER_ALREADY_PAID` | 业务订单已支付成功，请勿重复支付 |
| `126009` | `PAY_ORDER_NOT_FOUND` | 支付订单不存在 |
| `126010` | `PAY_ORDER_STATE_NOT_ALLOWED` | 当前订单状态不允许执行该操作 |
| `126011` | `PAY_CONCURRENT_LOCK_BUSY` | 订单正在处理中，请稍后重试 |
| `126012` | `PAY_REFUND_AMOUNT_EXCEEDED` | 累计申请退款金额超出订单可退实付金额 |
| `126013` | `PAY_REFUND_NOT_FOUND` | 退款单不存在 |
| `126014` | `PAY_CHANNEL_CALL_FAILED` | 调用支付渠道网关失败 |
| `126015` | `PAY_NOTIFY_TOKEN_INVALID` | 回调令牌无效或所属商户租户不可用 |
| `126016` | `PAY_NOTIFY_VERIFY_FAILED` | 异步回调签名或时间戳校验失败 |
| `126017` | `PAY_NOTIFY_REPLAY_NOT_ALLOWED` | 仅允许重放已通过验签但处理失败的通知记录 |
| `126018` | `PAY_MOCK_FORBIDDEN_IN_PROD` | 生产环境禁止启用或触发 MOCK 模拟支付通道 |
| `126019` | `PAY_SANDBOX_REAL_AMOUNT_EXCEEDED` | 真实支付渠道沙箱试单单笔金额上限为 1.00 元 |
| `126020` | `PAY_RECONCILE_BATCH_NOT_FOUND` | 对账批次或差异记录不存在 |
| `126021` | `PAY_RECONCILE_FILE_INVALID` | 对账单文件超限、格式不支持或解析失败 |
| `126022` | `PAY_RECONCILE_DIFF_ALREADY_HANDLED` | 该对账差异已核销处理，请勿重复操作 |

---

## 5. 自测验证锚点与运行指令

- **模块单测（5 套件）**：[`ExtPayEnvironmentPostProcessorTest`](./src/test/java/io/github/atengk/solid/ext/pay/env/ExtPayEnvironmentPostProcessorTest.java) · [`ExtPayProdFailFastGuardTest`](./src/test/java/io/github/atengk/solid/ext/pay/guard/ExtPayProdFailFastGuardTest.java) · [`PayMerchantConfigValidatorAndEvictTest`](./src/test/java/io/github/atengk/solid/ext/pay/support/PayMerchantConfigValidatorAndEvictTest.java) · [`PayCoreEngineUnitTest`](./src/test/java/io/github/atengk/solid/ext/pay/PayCoreEngineUnitTest.java) · [`PayReconcileEngineUnitTest`](./src/test/java/io/github/atengk/solid/ext/pay/PayReconcileEngineUnitTest.java)
- **SPI 与双态集成测试（7 套件）**：[`PayCommonSpiTest`](../ateng-solid-common/src/test/java/io/github/atengk/solid/common/spi/pay/PayCommonSpiTest.java) · [`ExtPayMerchantLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayMerchantLifecycleAndApiIntegrationTest.java) · [`ExtPayTradeAndNotifyIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayTradeAndNotifyIntegrationTest.java) · [`ExtPayReconcileIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtPayReconcileIntegrationTest.java) · [`CloudGatewayExtPayContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtPayContractTest.java) · [`CloudGatewayExtPayRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtPayRouteIntegrationTest.java) · [`CloudSystemExtPayDualModeIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtPayDualModeIntegrationTest.java)
- **领域词汇表 / ADR / 全仓索引**：[`CONTEXT.md`](./CONTEXT.md) · [`ADR-0024`](../docs/adr/0024-ext-pay-multi-tenant-gateway-and-reconcile-architecture.md) · [`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)

```bash
# 运行本模块离线单元测试（ateng-solid-server 目录执行）
mvn -pl ateng-solid-ext-pay test -B -nsu

# 在聚合工作区根目录运行全栈双态双端离线 E2E 闭环
bash scripts/solid.sh test all --suite ext-pay
bash scripts/solid.sh test all --mode cloud --suite ext-pay
```
