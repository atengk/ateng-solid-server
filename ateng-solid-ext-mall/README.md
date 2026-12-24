# ateng-solid-ext-mall 精简示范精品商城扩展

> 精简示范精品商城可插拔单模块扩展：覆盖公开浏览（5 端点）、C 端会员交易（23 端点）与后台运营管理（28 端点）共 56 个端点，采用双库 Flyway `ext_mall`（顺位 `270` · 9 表）、确定性菜单种子 `67000 ~ 67504` 与独占错误码段 `128001 ~ 128034`；向内仅依赖 `common`、`system-api` 与 `ext-member-api`，经 `PayGatewayService` SPI 与支付领域事件弱耦合 `ext-pay`，支持独立一键裁剪。

---

## 0. 对外契约与能力全景速查矩阵

| 能力域 | 特性与核心类 | 端点 / 权限码 / 关键契约 | 核心配置项（`ateng.solid.ext.mall.*`） | 核心输入/输出与错误码 | 锚定测试类 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 公开浏览（5 端点，方法级 `@Anonymous`，零 `@OperateLog`） | [`MallPublicController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallPublicController.java)<br/>[`MallPublicBrowseService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallPublicBrowseService.java) | `GET /app/mall/public/home`<br/>`GET /app/mall/public/categories/tree`<br/>`GET /app/mall/public/products/page`<br/>`GET /app/mall/public/products/{id}`<br/>`GET /app/mall/public/products/{id}/skus` | `enabled`、`public-base-url` | 游客按 `X-Tenant-Id` 受控解析，已登录会员锁定归属租户；校验双套餐 `member + mall`（`128001`） | [`MallCatalogAndPublicBrowseUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCatalogAndPublicBrowseUnitTest.java) |
| C 端购物车（4 端点，`@SaCheckLogin(type = "app")`） | [`MallCartController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallCartController.java)<br/>[`MallCartService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallCartService.java) | `GET /app/mall/cart`<br/>`POST /app/mall/cart/items`<br/>`PUT /app/mall/cart/items`<br/>`DELETE /app/mall/cart/items` | `limits.max-cart-items`（50）<br/>`limits.max-item-qty`（99） | 无软删物理表；拦截超限（`128016`）、数量非法（`128020`）、下架商品（`128010`） | [`MallCartAddressAndOrderFlowUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCartAddressAndOrderFlowUnitTest.java) |
| C 端收货地址（5 端点，`@SaCheckLogin(type = "app")`） | [`MallAddressController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallAddressController.java)<br/>[`MallAddressService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallAddressService.java) | `GET /app/mall/addresses`<br/>`POST /app/mall/addresses`<br/>`PUT /app/mall/addresses/{id}`<br/>`PUT /app/mall/addresses/{id}/default`<br/>`DELETE /app/mall/addresses/{id}` | `limits.max-addresses`（20） | 手机号确定性加密存储，本人列表/详情返回明文；超限抛 `128019`，越权/不存在抛 `128018` | [`MallCartAddressAndOrderFlowUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCartAddressAndOrderFlowUnitTest.java) |
| C 端订单与支付（8 端点，`@SaCheckLogin(type = "app")`） | [`MallOrderController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallOrderController.java)<br/>[`MallOrderService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallOrderService.java)<br/>[`MallOrderPayService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallOrderPayService.java) | `POST /app/mall/orders/preview`<br/>`POST /app/mall/orders`（`@Idempotent`）<br/>`GET /app/mall/orders/page`<br/>`GET /app/mall/orders/{orderNo}`<br/>`POST /app/mall/orders/{orderNo}/cancel`<br/>`POST /app/mall/orders/{orderNo}/confirm-receive`<br/>`POST /app/mall/orders/{orderNo}/pay`<br/>`POST /app/mall/orders/{orderNo}/mock-pay` | `order-expire-minutes`（30）<br/>`pay-merchant-code`<br/>`mock-pay-enabled`<br/>`allow-mock-in-prod`<br/>`limits.client-order-token-ttl-seconds`（300） | `CART`/`DIRECT_BUY` 零前端传价；有序原子扣库（`128015`）、防跳价（`128023`）、防重（`128024`）、过期（`128025`）、支付不可用/缺 `openId`/禁 mock（`128027`~`128029`） | [`MallCartAddressAndOrderFlowUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCartAddressAndOrderFlowUnitTest.java)<br/>[`MallPaymentAndEventLifecycleTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallPaymentAndEventLifecycleTest.java) |
| C 端售后与私有凭证（6 端点，`@SaCheckLogin(type = "app")`） | [`MallAfterSaleController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallAfterSaleController.java)<br/>[`MallAfterSaleService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallAfterSaleService.java) | `POST /app/mall/after-sales/evidence/upload`<br/>`POST /app/mall/after-sales`<br/>`GET /app/mall/after-sales/page`<br/>`GET /app/mall/after-sales/{afterSaleNo}`<br/>`POST /app/mall/after-sales/{afterSaleNo}/return-logistics`<br/>`POST /app/mall/after-sales/{afterSaleNo}/cancel` | `after-sale-window-days`（7）<br/>`limits.max-after-sale-evidence`（6）<br/>`media.max-size-bytes`（5MB） | 私有路径前缀强隔离 + 2h `inline` 预签名地址；防重复（`128031`）、超窗（`128032`）、状态受限（`128033`）、凭证越权（`128034`） | [`MallMediaStorageAndUrlTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallMediaStorageAndUrlTest.java)<br/>[`MallAfterSaleAndSchedulerUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallAfterSaleAndSchedulerUnitTest.java) |
| 后台公开运营素材（1 端点） | [`MallMediaAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallMediaAdminController.java)<br/>[`MallMediaStorageHelper`](./src/main/java/io/github/atengk/solid/ext/mall/support/MallMediaStorageHelper.java) | `POST /admin/ext/mall/media/upload`<br/>权限：`product:{create,update}` / `banner:{create,update}` / `category:{create,update}` 任一 | `public-base-url`<br/>`media.max-size-bytes`（5MB） | 目录白名单（`banner`/`category`/`product`/`sku`），仅放行 `jpg`/`jpeg`/`png`/`webp` 且开启魔数校验 | [`MallMediaStorageAndUrlTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallMediaStorageAndUrlTest.java) |
| 后台轮播配置（5 端点） | [`MallBannerAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallBannerAdminController.java)<br/>[`MallBannerAdminService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallBannerAdminService.java) | `GET /admin/ext/mall/banners/page`（`banner:list`）<br/>`POST /admin/ext/mall/banners`（`banner:create`）<br/>`PUT /admin/ext/mall/banners/{id}`（`banner:update`）<br/>`PUT /admin/ext/mall/banners/{id}/status`（`banner:update`）<br/>`DELETE /admin/ext/mall/banners/{id}`（`banner:delete`） | `enabled` | 站内白名单跳转（`NONE`/`PRODUCT`/`CATEGORY`）；无效目标抛 `128003`，不存在抛 `128002` | [`MallCatalogAndPublicBrowseUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCatalogAndPublicBrowseUnitTest.java) |
| 后台两级商品分类（5 端点） | [`MallCategoryAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallCategoryAdminController.java)<br/>[`MallCategoryAdminService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallCategoryAdminService.java) | `GET /admin/ext/mall/categories/tree`（`category:list`）<br/>`POST /admin/ext/mall/categories`（`category:create`）<br/>`PUT /admin/ext/mall/categories/{id}`（`category:update`）<br/>`PUT /admin/ext/mall/categories/{id}/status`（`category:update`）<br/>`DELETE /admin/ext/mall/categories/{id}`（`category:delete`） | `enabled` | 最多两级（`128005`）、同级重名（`128006`）、含子分类或商品禁删（`128007`） | [`MallCatalogAndPublicBrowseUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCatalogAndPublicBrowseUnitTest.java) |
| 后台商品与 SKU（7 端点） | [`MallProductAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallProductAdminController.java)<br/>[`MallProductAdminService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallProductAdminService.java) | `GET /admin/ext/mall/products/page`（`product:list`）<br/>`GET /admin/ext/mall/products/{id}`（`product:list`）<br/>`POST /admin/ext/mall/products`（`product:create`）<br/>`PUT /admin/ext/mall/products/{id}`（`product:update`）<br/>`PUT /admin/ext/mall/products/{id}/status`（`product:status`）<br/>`PUT /admin/ext/mall/products/{id}/skus/{skuId}/stock`（`product:stock`）<br/>`DELETE /admin/ext/mall/products/{id}`（`product:delete`） | `enabled` | 单事务 SPU/SKU 聚合；编辑保留历史 SKU 库存与销量；无有效 SKU 禁上架（`128012`）；上架中或在途单禁删（`128011`） | [`MallCatalogAndPublicBrowseUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCatalogAndPublicBrowseUnitTest.java) |
| 后台订单履约（5 端点） | [`MallOrderAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallOrderAdminController.java)<br/>[`MallOrderAdminService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallOrderAdminService.java) | `GET /admin/ext/mall/orders/page`（`order:list`）<br/>`GET /admin/ext/mall/orders/{id}`（`order:query`）<br/>`POST /admin/ext/mall/orders/{id}/ship`（`order:ship`）<br/>`PUT /admin/ext/mall/orders/{id}/logistics`（`order:ship`）<br/>`PUT /admin/ext/mall/orders/{id}/remark`（`order:remark`） | `enabled` | 列表脱敏手机号且仅支持 11 位精确检索；详情按 ADR-0007 返回明文；在途售后阻断发货（`128026`）；`SHIPPED` 态支持修正物流 | [`MallCartAddressAndOrderFlowUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallCartAddressAndOrderFlowUnitTest.java) |
| 后台售后退款（5 端点） | [`MallAfterSaleAdminController`](./src/main/java/io/github/atengk/solid/ext/mall/controller/MallAfterSaleAdminController.java)<br/>[`MallAfterSaleAdminService`](./src/main/java/io/github/atengk/solid/ext/mall/service/MallAfterSaleAdminService.java) | `GET /admin/ext/mall/after-sales/page`（`after-sale:list`）<br/>`GET /admin/ext/mall/after-sales/{id}`（`after-sale:query`）<br/>`POST /admin/ext/mall/after-sales/{id}/audit`（`after-sale:audit`）<br/>`POST /admin/ext/mall/after-sales/{id}/confirm-receive`（`after-sale:confirm-receive`）<br/>`POST /admin/ext/mall/after-sales/{id}/sync-refund`（`after-sale:sync-refund`） | `enabled` | 详情返回 2h 预签名私有凭证图；`REFUND_ONLY` 同意直退回补库存；`RETURN_REFUND` 确认收货退款不自动回库 | [`MallAfterSaleAndSchedulerUnitTest`](./src/test/java/io/github/atengk/solid/ext/mall/MallAfterSaleAndSchedulerUnitTest.java) |
| 自动装配、守卫、事件监听与扫表 | [`ExtMallAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/mall/autoconfigure/ExtMallAutoConfiguration.java)<br/>[`ExtMallStartupAndProdGuard`](./src/main/java/io/github/atengk/solid/ext/mall/guard/ExtMallStartupAndProdGuard.java)<br/>[`MallPayEventListener`](./src/main/java/io/github/atengk/solid/ext/mall/listener/MallPayEventListener.java)<br/>[`MallOrderMaintenanceScheduler`](./src/main/java/io/github/atengk/solid/ext/mall/scheduler/MallOrderMaintenanceScheduler.java) | `SolidExtensionDescriptor(id = "mall", isTenantPackageGated = true)`<br/>`PaySucceededEvent` / `PayClosedEvent` / `PayRefundedEvent`（`REQUIRES_NEW`） | `scheduler.*`、`auto-receive-days` | 启用态强制校验前置 `ext-member`；`prod` 三项硬熔断；三合一 `60s` 双层锁无 `COUNT` 扫表 | [`ExtMallAutoConfigurationAndContractTest`](./src/test/java/io/github/atengk/solid/ext/mall/ExtMallAutoConfigurationAndContractTest.java)<br/>[`ExtMallStartupAndProdGuardTest`](./src/test/java/io/github/atengk/solid/ext/mall/ExtMallStartupAndProdGuardTest.java)<br/>[`ExtMallFlywayDualDbMigrationTest`](./src/test/java/io/github/atengk/solid/ext/mall/ExtMallFlywayDualDbMigrationTest.java)<br/>[`CloudGatewayExtMallContractAndRouteTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtMallContractAndRouteTest.java) |

---

## 1. 模块定位与依赖边界

- **同源双装配**：单模块同步挂入 `ateng-solid-bootstrap`（单体）与 `ateng-solid-cloud-system`（Cloud 系统壳，经 `EXT:MALL_DEP` 围栏隔离）；Cloud 网关配置 3 条对称路由：`solid-ext-mall-public`（`/app/mall/public/**`，`order = -10`，`15s`）、`solid-ext-mall-app`（`/app/mall/**`，`order = 0`，`30s`）与 `solid-ext-mall-admin`（`/admin/ext/mall/**`，`order = 0`，`30s`）。
- **网关匿名白名单**：仅 `/app/mall/public/**` 纳入 `ateng.cloud.gateway.security.exclude-paths`，**严禁**纳入 `anonymous-only-paths`（保证已登录会员继续携带 `satoken-app` 并锁定归属租户）。
- **单向依赖红线**：向内仅允许依赖 `ateng-solid-common`、`ateng-solid-system-api` 与 `ateng-solid-ext-member-api`；严禁编译依赖 `ext-member-storage`、`ext-member-auth`、`ext-pay`、`ext-file`、`ext-job-local`、`system`、`auth` 或 `security` 实现。
- **一键裁剪归属**：脚手架清单登记 `id = "mall"` 且 `requiresExtensions = ["member"]`；单裁 `mall` 可完整保留 `ext-member`、`ateng-boot-wechat-mp` 与 `ateng-boot-sms` / `ateng-boot-mail` 底座。

---

## 2. 数据建模、Flyway 顺位与交易状态机

### 2.1 双库 Flyway `ext_mall`（顺位 `270` · 9 张表）

迁移脚本位于 MySQL [`V1.0.0__ext_mall_init.sql`](./src/main/resources/db/migration/ext_mall/mysql/V1.0.0__ext_mall_init.sql) 与 PostgreSQL [`V1.0.0__ext_mall_init.sql`](./src/main/resources/db/migration/ext_mall/postgresql/V1.0.0__ext_mall_init.sql)，菜单权限种子顺位 `67000 ~ 67504`（全量 `platform_only = 0`）：

| 物理表 | 基类 / 并发策略 | 关键约束与安全设计 |
| :--- | :--- | :--- |
| `ext_mall_banner` | `BaseLogicEntity` | 仅存对象键或合法 `https://` 外链；站内白名单跳转 `NONE`/`PRODUCT`/`CATEGORY` |
| `ext_mall_category` | `BaseLogicEntity` | `uk_ext_mall_cat_parent_name_del`；最多两级，含子分类或商品禁删 |
| `ext_mall_spu` | `BaseFullEntity`（`@Version`） | `uk_ext_mall_spu_tenant_code_del`；纯结构化 `detail_blocks_json` 禁存 HTML |
| `ext_mall_sku` | `BaseFullEntity`（`@Version`） | `uk_ext_mall_sku_tenant_code_del`；单可售 `stock` 原子直扣，无冗余锁定列 |
| `ext_mall_cart_item` | `BaseEntity`（无软删物理表） | `uk_ext_mall_cart_member_sku` |
| `ext_mall_address` | `BaseLogicEntity` | `receiver_phone` 标注确定性加密（`@FieldEncrypt(deterministic = true)`） |
| `ext_mall_order` | `BaseFullEntity`（`@Version`） | `uk_ext_mall_ord_no`；五主态 + 正交 `after_sale_status`；`receiver_phone` 确定性加密；含 `pay_anomaly` 异常标记 |
| `ext_mall_order_item` | `BaseIdEntity`（无软删快照） | 不可变价格、标题、规格与图片对象键快照 |
| `ext_mall_after_sale` | `BaseFullEntity`（`@Version`） | `uk_ext_mall_as_no`；私有凭证键数组 `evidence_json`；`out_refund_biz_no = {afterSaleNo}-R{retrySeq}` |

### 2.2 订单主状态与正交售后状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAY: 下单原子扣库存 (after_sale=NONE)
    PENDING_PAY --> PENDING_SHIP: 支付成功/补单 (+销量)
    PENDING_PAY --> CLOSED: 买家取消/超时关单 (回补库存)
    PENDING_SHIP --> SHIPPED: 商家发货 (无在途售后)
    PENDING_SHIP --> CLOSED: REFUND_ONLY 退款成功 (回补库存, -销量, after_sale=REFUNDED)
    SHIPPED --> COMPLETED: 买家确认/7天自动收货 (无在途售后)
    SHIPPED --> CLOSED: RETURN_REFUND 退款成功 (不回库, -销量, after_sale=REFUNDED)
    COMPLETED --> CLOSED: RETURN_REFUND 窗口内退款成功 (不回库, -销量, after_sale=REFUNDED)
```

---

## 3. 核心业务能力（配置 + 契约 + 边界防御三要素闭环）

### 3.1 双层媒体隔离与商品编目

- **配置片段**：

```yaml
ateng:
  solid:
    ext:
      mall:
        enabled: ${SOLID_EXT_MALL_ENABLED:false}
        public-base-url: ""
        media:
          max-size-bytes: 5242880
```

- **契约与入库示例**（`POST /admin/ext/mall/media/upload`，`multipart/form-data` 参数 `file` + `folder=product`）：

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "objectKey": "public/0/mall/product/a1b2c3d4e5f64708a9b0c1d2e3f45678.webp",
    "url": "https://media.example.com/public/0/mall/product/a1b2c3d4e5f64708a9b0c1d2e3f45678.webp"
  }
}
```

- **边界防御**：公开运营素材落 `public/{tenantId}/mall/{folder}/...`，私有售后凭证落 `mall-after-sale/{tenantId}/{memberId}/...` 且恒签发 2 小时 `inline` 预签名地址；数据库只持久化相对对象键或合法 `https://` 外链，写库失败补偿删除新上传对象；详情块仅允许 `TEXT`/`IMAGE` 且拦截 HTML 标签与脚本协议；编辑既有 SKU 时服务端严格保留历史库存与净销量。

### 3.2 购物车、确定性加密地址与并发防死锁下单

- **配置片段**：

```yaml
ateng:
  solid:
    ext:
      mall:
        limits:
          max-cart-items: 50
          max-item-qty: 99
          max-addresses: 20
          client-order-token-ttl-seconds: 300
```

- **调用示例**（`POST /app/mall/orders`，携带 `satoken-app`）：

```json
{
  "source": "DIRECT_BUY",
  "skuId": "1900000000000001001",
  "qty": 2,
  "addressId": "1900000000000002001",
  "expectedPayAmount": 398.00,
  "clientOrderToken": "ord-tok-20261225-0001",
  "buyerRemark": "请加固外箱包装"
}
```

- **边界防御**：金额一律以库内实时 SKU 单价重算（首期运费固定 `0.00`），传入 `expectedPayAmount` 不一致抛 `128023`；`clientOrderToken` + `@Idempotent` 防止重复提交（`128024`），仅下单异常回滚时释放去重键；按 `skuId` 升序逐条执行 `WHERE stock >= #{qty}` ANSI 条件扣库防死锁与超卖，任一行更新数为 `0` 立即抛 `128015` 整单回滚。

### 3.3 支付发起、受控 `mock-pay` 与先查后关防竞态

- **配置片段**：

```yaml
ateng:
  solid:
    ext:
      mall:
        mock-pay-enabled: ${SOLID_EXT_MALL_MOCK_PAY_ENABLED:false}
        allow-mock-in-prod: ${SOLID_EXT_MALL_ALLOW_MOCK_IN_PROD:false}
        pay-merchant-code: ""
        order-expire-minutes: 30
```

- **调用示例**（`POST /app/mall/orders/{orderNo}/pay`）：

```json
{
  "channel": "MOCK",
  "tradeScene": "H5"
}
```

- **边界防御**：取消或超时关单严格走“事务外 `queryOrder` -> 已付补推进 `PENDING_SHIP` / 未付调 `closeOrder` -> 捕获 `126010` 复查 -> 短事务 CAS 关单回补库存”；`MallPayEventListener` 使用 `REQUIRES_NEW` 独立事务并切换 `TenantContextHolder`，若订单已 `CLOSED` 却收到 `PaySucceededEvent`，仅置 `pay_anomaly = 1` 并输出高优告警交运营人工核退，严禁自动静默出账。`prod` 下严禁开启 `mock-pay-enabled` 或 `allow-mock-in-prod`。

### 3.4 两类整单售后、三合一 `60s` 扫表与启动硬熔断

- **配置片段**：

```yaml
ateng:
  solid:
    ext:
      mall:
        auto-receive-days: 7
        after-sale-window-days: 7
        scheduler:
          enabled: true
          fixed-delay-ms: 60000
          batch-size: 200
          refund-sync-grace-seconds: 120
```

- **调用示例**（`POST /admin/ext/mall/after-sales/{id}/audit`，权限 `ext:mall:after-sale:audit`）：

```json
{
  "approved": true,
  "returnInstructions": "杭州市西湖区文三路 100 号售后仓（收件人：售后组，0571-88888888）",
  "auditRemark": "核实图片破损，同意退货退款"
}
```

- **边界防御**：`REFUND_ONLY` 仅限 `PENDING_SHIP`，同意后直退并于退款成功后自动回补库存；`RETURN_REFUND` 限 `SHIPPED` 或窗口期内 `COMPLETED`，确认收货退款成功后因需人工质检不自动回补库存。`MallOrderMaintenanceScheduler` 采用双层锁（Redis，非生产可降级本地锁）无 `COUNT` 分批推进超时关单、`REFUNDING` 宽限主动查单（遇 `FAILED` 回退重试并递增 `retrySeq`）与发货满期自动收货。`ExtMallStartupAndProdGuard` 在启用态强校 `ext-member` 就绪，并在 `prod` 下强校加密主密钥、模拟支付双锁死与 `StringRedisTemplate` 可用。

---

## 4. 架构守卫与非功能边界

- **ArchUnit 规则 36 ~ 38**（`ateng-solid-bootstrap/ArchitectureGuardTest`）：强制 `ext.mall` 跨扩展唯一白名单放行 `ext.member.api`、非 Web 核心包零 `jakarta.servlet` 依赖、`/app/mall/public/**` 方法级 `@Anonymous`、`/app/mall/**` 必标 `@SaCheckLogin(type = "app")` 且禁 `@Anonymous`、`/admin/ext/mall/**` 必标 `@SaCheckPermission` 且禁 `@Anonymous`。
- **审计与脱敏隔离**：C 端 `/app/mall/**` 全量禁挂 `@OperateLog`，不污染后台审计表；后台写操作统一留痕 `@OperateLog`，并由启动壳 `default-exclude-params` 排除 `receiverPhone` 与 `clientOrderToken`。
- **错误码号段守卫**：`ResultCodeSegmentTest` 锁定 `128000 ~ 128999` 独占号段与 `ExtMallResultCode` 精确 34 项枚举。

---

## 5. 完整配置清单与错误码附录

### 5.1 完整配置清单（前缀 `ateng.solid.ext.mall`）

| 配置键 | 默认值 | 取值范围 / 约束 | 说明 |
| :--- | :--- | :--- | :--- |
| `enabled` | `false` | 布尔 | 扩展总开关（`SOLID_EXT_MALL_ENABLED`） |
| `mock-pay-enabled` | `false` | 布尔 | 非生产 C 端模拟支付开关（`SOLID_EXT_MALL_MOCK_PAY_ENABLED`） |
| `allow-mock-in-prod` | `false` | 布尔 | 生产 Mock 熔断开关，须永久为 `false`（`SOLID_EXT_MALL_ALLOW_MOCK_IN_PROD`） |
| `pay-merchant-code` | `""` | 字符串 | 可选商户编码覆写，留空路由租户默认启用商户 |
| `public-base-url` | `""` | HTTP(S) 无 query/fragment | 可选公开运营素材外链域名 |
| `order-expire-minutes` | `30` | `[5, 1440]` | 未支付自动关单分钟数 |
| `auto-receive-days` | `7` | `[0, 90]` | 自动确认收货天数（`0` 关闭） |
| `after-sale-window-days` | `7` | `[0, 90]` | 确认收货后售后窗口天数（`0` 关闭） |
| `scheduler.enabled` | `true` | 布尔 | 是否开启 `60s` 扫表调度器 |
| `scheduler.fixed-delay-ms` | `60000` | `>= 5000` | 扫表固定延迟毫秒数 |
| `scheduler.batch-size` | `200` | `[1, 500]` | 单轮无 `COUNT` 分批上限 |
| `scheduler.refund-sync-grace-seconds` | `120` | `>= 0` | `REFUNDING` 宽限主动查单秒数 |
| `limits.max-cart-items` | `50` | 正整数 | 单会员购物车最大 SKU 种类数 |
| `limits.max-item-qty` | `99` | 正整数 | 单次加购/直购单 SKU 上限 |
| `limits.max-addresses` | `20` | 正整数 | 单会员收货地址上限 |
| `limits.max-after-sale-evidence` | `6` | 正整数 | 单张售后单最大凭证图张数 |
| `limits.client-order-token-ttl-seconds` | `300` | 正整数 | `clientOrderToken` 防重键 TTL 秒数 |
| `media.max-size-bytes` | `5242880` | 正整数 | 单张图片上传字节上限（5MB） |

### 5.2 错误码附录（`ExtMallResultCode`，`128001 ~ 128034`）

| 错码 | 枚举名 | 默认文案 |
| :---: | :--- | :--- |
| `128001` | `EXTENSION_NOT_GRANTED` | 当前门店未开通商城服务 |
| `128002` | `BANNER_NOT_FOUND` | 首页轮播配置不存在 |
| `128003` | `BANNER_TARGET_INVALID` | 轮播跳转目标无效或已删除 |
| `128004` | `CATEGORY_NOT_FOUND` | 商品分类不存在 |
| `128005` | `CATEGORY_LEVEL_EXCEEDED` | 商品分类最多支持两级 |
| `128006` | `CATEGORY_NAME_DUPLICATE` | 同级分类名称已存在 |
| `128007` | `CATEGORY_HAS_CHILDREN_OR_PRODUCTS` | 该分类下存在子分类或商品，禁止删除 |
| `128008` | `PRODUCT_NOT_FOUND` | 商品不存在 |
| `128009` | `PRODUCT_CODE_DUPLICATE` | 商品编码已存在 |
| `128010` | `PRODUCT_NOT_ON_SALE` | 商品已下架或暂不可售 |
| `128011` | `PRODUCT_DELETE_FORBIDDEN` | 商品上架中或存在在途订单/售后，禁止删除 |
| `128012` | `PRODUCT_ON_SALE_INVALID` | 上架商品至少需要一个启用且售价大于零的规格 |
| `128013` | `SKU_NOT_FOUND` | 商品规格不存在 |
| `128014` | `SKU_CODE_DUPLICATE` | 规格编码已存在 |
| `128015` | `STOCK_INSUFFICIENT` | 商品库存不足，请调整数量后重试 |
| `128016` | `CART_LIMIT_EXCEEDED` | 购物车商品种类已达上限 |
| `128017` | `CART_ITEM_INVALID` | 购物车中无有效可结算商品 |
| `128018` | `ADDRESS_NOT_FOUND` | 收货地址不存在 |
| `128019` | `ADDRESS_LIMIT_EXCEEDED` | 收货地址数量已达上限 |
| `128020` | `ITEM_QTY_INVALID` | 商品购买数量须在 1 到 99 之间 |
| `128021` | `ORDER_NOT_FOUND` | 订单不存在 |
| `128022` | `ORDER_STATE_NOT_ALLOWED` | 当前订单状态不支持此操作 |
| `128023` | `ORDER_PRICE_CHANGED` | 商品价格已变动，请确认最新金额后重新提交 |
| `128024` | `ORDER_DUPLICATE_SUBMIT` | 订单已提交，请勿重复操作 |
| `128025` | `ORDER_EXPIRED` | 订单已超时关闭，请重新下单 |
| `128026` | `ORDER_HAS_ACTIVE_AFTER_SALE` | 该订单存在处理中的售后申请，暂不能发货或重复操作 |
| `128027` | `PAY_SERVICE_UNAVAILABLE` | 支付服务未启用，暂不支持在线支付或退款 |
| `128028` | `PAY_OPENID_REQUIRED` | 请先绑定微信账号后再使用微信支付 |
| `128029` | `MOCK_PAY_DISABLED` | 模拟支付未启用或当前环境禁止使用 |
| `128030` | `AFTER_SALE_NOT_FOUND` | 售后申请单不存在 |
| `128031` | `AFTER_SALE_DUPLICATE` | 该订单已存在进行中的售后申请 |
| `128032` | `AFTER_SALE_WINDOW_EXPIRED` | 订单已超过售后申请有效期 |
| `128033` | `AFTER_SALE_STATE_NOT_ALLOWED` | 当前售后状态不支持此操作 |
| `128034` | `AFTER_SALE_EVIDENCE_INVALID` | 售后凭证图片不合法或超过张数上限 |

### 关联文档

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 架构决策记录：[`ADR-0029`](../docs/adr/0029-ext-mall-architecture.md)
- 依赖会员纯契约：[`ateng-solid-ext-member-api`](../ateng-solid-ext-member-api/README.md)
- 后端总览与索引：[`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
