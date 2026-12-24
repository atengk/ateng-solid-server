# ADR-0029: 精简示范精品商城 (`ext-mall`) 弱耦合支付闭环、正交售后状态机与双层媒体隔离架构决策

- **状态**：`Accepted`
- **日期**：`2026-12-25`
- **作者**：Ateng
- **关联模块**：`ateng-solid-common`、`ateng-solid-ext-pay`、`ateng-solid-ext-member-api`、`ateng-solid-ext-mall`（拟建）、`ateng-solid-bootstrap`、`ateng-solid-cloud-{gateway,system}`、`scripts/customize`
- **关联上游与全端约束**：[根仓 ADR-0002（行级多租户 BIGINT 模型）](../../../docs/adr/0002-multi-tenant-bigint-and-package-model.md) · [根仓 ADR-0004（零补丁底座协同）](../../../docs/adr/0004-foundation-driven-framework-coevolution.md) · [根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [根仓 ADR-0008（脚手架脱壳与引用计数）](../../../docs/adr/0008-scaffold-customization-and-agent-handoff.md) · [根仓 ADR-0010（双轨管理端架构）](../../../docs/adr/0010-dual-admin-web-vben-architecture.md) · [根仓 ADR-0013（移动端小程序与 C 端双层扩展架构）](../../../docs/adr/0013-mobile-mini-program-and-c-end-extension-architecture.md) · [ADR-0024（统一商业支付中心架构）](./0024-ext-pay-multi-tenant-gateway-and-reconcile-architecture.md) · [ADR-0028（C 端会员底座架构）](./0028-ext-member-architecture.md) · [第三阶段总蓝图](../../../docs/specs/phase3-mobile-mini-program-blueprint.md) · [`Spec 11A`（会员底座详规）](../../../docs/specs/phase3-spec11a-security-seam-and-member.md) · [`Spec 11B`（精简商城详规）](../../../docs/specs/phase3-spec11b-mall.md) · [`contracts.md`](../../../docs/agents/contracts.md)

---

## 1. 背景与难以逆转的约束

在第三阶段完成 C 端通用会员底座（`ext-member`）之后，精简示范精品商城 **`ext-mall`** 需作为社区可开箱运行的完整参考交易闭环，同时保持可被非电商二开团队一键裁剪的弱耦合边界。进入规格定稿时存在五项一旦落表或定契约便难以低成本逆转的架构张力：

1. **C 端离线模拟支付闭环与零编译耦合 `ext-pay` 的矛盾**：`ext-pay` 既有的 `MOCK` 代签触发入口仅挂载于后台管理员接口（`/admin/ext/pay/sandbox/mock-notify`），而 `common/spi/pay` 门面 `PayGatewayService` 仅包含统一下单、查询、关单、退款与退款查询。若不提供受生产熔断保护的消费端模拟确认契约，后续 `ateng-solid-mp` H5 预览与端到端测试在零真实商户密钥下将无法以纯消费者视角穿透真实回调验签与领域事件链路。
2. **整单退款后的订单主状态、库存回补与销量口径一致性**：商城订单主状态机约定为 `PENDING_PAY` / `PENDING_SHIP` / `SHIPPED` / `COMPLETED` / `CLOSED` 五态。若退款完成后仍滞留 `PENDING_SHIP` 将引发误发货；若在无二次预占阶段冗余维护 `locked_stock` 将增加原子扣减复杂度；若对退货退款无条件自动回库则会把待质检残次品重新放出超卖。
3. **异步渠道退款无失败事件、`126010` 关单竞态与极端迟到支付风险**：`ext-pay` 在真实微信支付场景下发起退款先返回 `PENDING`，后续失败时 `settleRefundFailed` 不释放领域事件；同时 `ext-pay` 要求 `expireMinutes >= 5` 且对已非 `WAITING` 的支付单执行 `closeOrder` 会抛出 `126010`。若缺少先查后关与异步轮询补偿机制，会导致退款单永久卡死、并发关单异常中断或极端迟到付款静默吞单/误出账。
4. **公开运营商品素材与私有买家售后凭证的隔离边界**：`ext-mall` 严禁依赖 `ext-file`，商品轮播/主图面向匿名游客浏览，而售后退款凭证图含买家隐私票据或实物瑕疵照片。若共用公开路径或把临时预签名 URL 直接持久化入库，将分别引发隐私泄露与链接过期死图。
5. **运行期前置依赖、多租户双套餐与手机号安全检索**：`ext-mall` 强依赖 `ext-member-api` 提供买家摘要与微信 `openId`；多租户下若仅校验 `mall` 套餐而忽略 `member` 套餐会导致入口不一致；收货手机号既要落库加密，又需支持管理台列表脱敏、精确检索与详情明文打单联络。

---

## 2. 核心架构决策

### 2.1 非生产受控 `PayGatewayService#confirmMockPayment` 最小 SPI 增量

- **决策**：
  1. 在 `ateng-solid-common` 的 `common/spi/pay` 中新增纯 Java 不可变载体 `PayMockConfirmCommand`、`PayMockConfirmResult`，并在 `PayGatewayService` 增补默认返回不可用结果的 `confirmMockPayment(PayMockConfirmCommand)`（`NoopPayGatewayService` 沿用不可用兜底）。
  2. 在 `ext-pay` `PayGatewayServiceImpl` 中通过 **`ObjectProvider<PayNotifyService>`** 惰性注入回调服务以避免构造函数循环依赖；执行时强校 `non-prod || allowMockInProd`、目标支付单确属 `MOCK` 渠道，若已达 `SUCCESS` 则幂等返回成功，仅在 `WAITING` 态复用 `MockPayChannelExecutor#signMockNotify` 构造 HMAC-SHA256 签名请求穿透真实 `PayNotifyService#handleInboundNotify` 完成验签、CAS 结算与 `PaySucceededEvent` 发布。
  3. `ext-mall` 暴露受 `mock-pay-enabled`（默认 `false`）与 `allow-mock-in-prod = false` 双重熔断保护且强制校验 `order.member_id == currentMemberId` 的 `POST /app/mall/orders/{orderNo}/mock-pay`，确保 H5 预览与端到端验收在不编译依赖 `ext-pay`、不切换管理员会话的前提下完整穿透真实支付回调链路。

### 2.2 订单五主态 + 正交 `after_sale_status`、裁掉冻结库存及分流售后状态机

- **决策**：
  1. **主状态与售后状态正交**：`ext_mall_order` 维持五项主状态（`PENDING_PAY` / `PENDING_SHIP` / `SHIPPED` / `COMPLETED` / `CLOSED`），并新增正交列 `after_sale_status`（`NONE` / `IN_PROGRESS` / `REFUNDED`）。整单售后退款成功后，订单主状态统一收口为 **`CLOSED`**（`close_reason = "售后退款完成"`）且 `after_sale_status = REFUNDED`，彻底杜绝已退款单滞留 `PENDING_SHIP` 被误发货。
  2. **原子直扣库存与精确回补口径**：下单直接通过数据库原子条件更新扣减 `ext_mall_sku.stock`（`WHERE stock >= qty`），**彻底裁掉无二次冻结意义的 `locked_stock` 列**，仅保留 `stock` 与 `sold_count`。仅在**未付取消、超时关单与待发货仅退款（`REFUND_ONLY`）退款成功**时自动原子回补 `stock`；已发货/已收货退货退款（`RETURN_REFUND`）因实物需质检入库，**严禁自动回补库存**。
  3. **销量口径**：`ext_mall_spu.sales_count` 与 `ext_mall_sku.sold_count` 在**支付成功**时累加，在**售后退款成功**时安全扣减（下限归零）；未支付关单不计入销量。
  4. **两类售后分流与在途护栏**：`PENDING_SHIP` 仅允许发起 `REFUND_ONLY`（后台审核通过立即触发原路退款并推进 `APPLIED ➔ REFUNDING`，同步成功直达 `REFUNDED`），且存在 `APPLIED` / `REFUNDING` 售后单时**硬阻断后台发货**；`SHIPPED` / `COMPLETED` 仅允许发起 `RETURN_REFUND`（后台同意退货进 `APPROVED` 并填写退货收件说明，买家可选回填退货物流公司与单号且保持 `APPROVED` 态不扩枚举，商家确认收货后再触发退款进 `REFUNDING ➔ REFUNDED`）。`COMPLETED` 订单受可配置售后窗口期约束（默认 `7 天`，`0` 为确认收货后关闭售后）；退款发起前允许买家主动撤销置 `CANCELED`。

### 2.3 三合一 `60s` 后台扫表、先查后关防 `126010` 与迟到支付异常留痕

- **决策**：
  1. **三合一低耦合定时扫表（`MallOrderMaintenanceScheduler`）**：复用 `ext-pay` 成熟范式，在 `ext-mall` 局部启用 `@Scheduled(fixedDelay = 60s)` 与双层互斥锁（Redis 分布式锁在无 Redis 环境下退化为本地进程锁 + 单订单/单售后互斥锁），在 `runWithoutTenant` 下无 `COUNT` 分批执行三项任务：① 超期未支付订单先查后关与补单；② 处于 `REFUNDING` 超过宽限秒数的售后单主动调用 `PayGatewayService#queryRefund(syncFromChannel = true)` 同步终态，若确认退款 `FAILED` 则记录 `refund_fail_reason` 并回退至可重试态（`REFUND_ONLY` 回 `APPLIED`、`RETURN_REFUND` 回 `APPROVED`），重试时按 `{afterSaleNo}-R{retrySeq}` 生成新 `outRefundBizNo`；③ 发货满 `auto-receive-days`（默认 `7 天`，`0` 关闭）且无在途售后的 `SHIPPED` 订单自动推进 `COMPLETED`。
  2. **先查后关规避 `126010` 竞态与精确过滤 `PayClosedEvent`**：买卖双方读写侧访问超期 `PENDING_PAY` 订单时立即触发惰性拦截；取消或超时关单前一律先调用 `queryOrder(syncFromChannel = true)`——已 `SUCCESS` 则补推进 `PENDING_SHIP` 并中止关单，已 `CLOSED` / `EXPIRED` 则跳过 `closeOrder`，仅在 `WAITING` 时调用 `closeOrder` 并捕获并发 `126010` 后二次回查确认。消费 `PayClosedEvent` 时仅当 `bizType == "MALL_ORDER"`、`payOrderNo` 匹配订单当前 `pay_order_no`、`closeStatus == EXPIRED` 且商城单确已超过 `expire_time` 时才联动关单回库，避免买家切换支付渠道关闭旧尝试单时误关商城单。
  3. **极端迟到支付人工核退防误出账**：若商城单已因超时进入 `CLOSED` 却收到 `PaySucceededEvent`，不在事件线程内静默自动发起资金原路退款，而是将 `ext_mall_order` 置 `pay_anomaly = 1`、回写关联 `pay_order_no` / `pay_channel` / `pay_time` 并输出 `ERROR` 级别告警日志，交由运营在管理台核查后人工原路退款。
  4. **独立新事务监听铁律**：全部 `Pay*Event` 监听器采用 `@EventListener` + `bizType == "MALL_ORDER"` 过滤 + **`@Transactional(propagation = Propagation.REQUIRES_NEW)`** + `TenantContextHolder.runWithTenant(event.getTenantId(), ...)`，防止 `afterCommit` 广播阶段因原事务已提交导致更新静默丢失。

### 2.4 单/多规格聚合模型、零 HTML 图文块与双层媒体存储隔离

- **决策**：
  1. **单/多规格并存与聚合保存**：`ext_mall_spu` 增加 `spec_mode`（`SINGLE` / `MULTI`）、`spec_schema_json`（单规格为空数组 `[]`）与 `is_recommended`（直供首页推荐区不扩表）；`ext_mall_sku` 存储标准化 `spec_values_json`（单规格为 `[]`，展示文案为 `"默认规格"`）。后台商品新建/编辑采用单事务 SPU + SKU 聚合保存（差量增改/停用保留历史库存与销量），另配快捷上下架与快捷调库存接口；全站默认包邮并保留 `goods_amount`、`freight_amount`（固定 `0.00`）、`pay_amount` 三字段预留扩展位。
  2. **结构化详情块零 HTML 防 XSS**：`ext_mall_spu.detail_blocks_json` 严格限定为 `[{ type: "TEXT" | "IMAGE", text?, imageUrl? }]` 纯结构化数组，严禁存储 HTML 富文本，天然免疫 XSS 并适配微信小程序原生视图渲染。
  3. **双层独立媒体存储隔离**：零依赖 `ext-file`，自建 `MallMediaStorageHelper`（独立 `StorageGuard`，仅放行 `jpg` / `jpeg` / `png` / `webp` 与二进制魔数校验，单张默认上限 `5MB`）。公开运营素材落 `public/{tenantId}/mall/{folder}/{uuid}.{ext}`（`publicRead = true`，读侧仅在非 `local` 存储且配置 `public-base-url` 时拼公开直链，否则降级 2 小时 `inline` 预签名）；买家售后凭证落**私有路径** `mall-after-sale/{tenantId}/{memberId}/{uuid}.{ext}`（`publicRead = false`，读侧恒签 2 小时 `inline` 预签名并校验归属前缀）。**数据库一律仅存相对对象键或合法 `https://` 外链，严禁落盘临时预签名 URL**。

### 2.5 运行期前置强校验、双套餐门禁与确定性手机号加密

- **决策**：
  1. **全环境前置 `ext-member` Fail-Fast 与 `prod` 三项硬熔断**：`ateng.solid.ext.mall.enabled = true` 时，启动期守卫 `ExtMallStartupAndProdGuard` 强校验 `ext-member` 已启用且容器存在 `RemoteMemberService`（缺失立即阻断启动）；生产 Profile 下额外强校加密主密钥合法性、`mock-pay-enabled == false && allow-mock-in-prod == false` 以及 `StringRedisTemplate` 已装配。
  2. **多租户双套餐门禁**：`SolidExtensionDescriptor#isTenantPackageGated()` 设为 `true`；多租户开启且目标租户非 `0` 时，`/app/mall/public/**` 与 `/app/mall/**` 均校验目标租户套餐**同时获授 `member` 与 `mall`**。
  3. **确定性收货手机号加密**：`ext_mall_address.receiver_phone` 与 `ext_mall_order.receiver_phone` 统一采用 `DeterministicEncryptTypeHandler` 加密落库，不增设冗余哈希列；后台订单列表通过 `@FieldSensitive` 动态脱敏并仅支持精确手机号检索，后台详情按 `ADR-0007` 返回明文便于打单联络，C 端本人地址维护返回明文。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **C 端 Mock 支付闭环** | 不扩展 `PayGatewayService` SPI，H5 与端到端验收切管理员调 `/admin/ext/pay/sandbox/mock-notify` | 割裂消费者收银体验且要求测试客户端持有后台超管凭据，不利于纯 C 端闭环演示与独立回归 |
| **退款完成后订单主状态** | 增设第六主状态 `REFUNDED` 或保持停留在 `PENDING_SHIP` / `SHIPPED` | 停留在 `PENDING_SHIP` 易触发误发货；收口为 `CLOSED` 搭配正交 `after_sale_status = REFUNDED` 最简洁且完整保留历史履约上下文 |
| **库存预占模型** | 保留 `locked_stock` 列执行下单冻结、付款扣减双阶段 | 精简精品商城无仓配分波与预售抢购场景，双列库存只会增加并发条件更新与异常对账心智负担 |
| **退货退款库存回补** | `RETURN_REFUND` 退款成功后自动将数量加回 `ext_mall_sku.stock` | 买家寄回实物未经仓库质检（可能破损/错发），自动回库会导致不可售商品被二次拍下 |
| **极端迟到支付处置** | 收到已关单订单的 `PaySucceededEvent` 后立即自动调用 `PayGatewayService#refund` | 缺乏人工核查与重试限流防护，易在网络波动或账务异常时引发自动资金出账风险与状态回绕 |
| **商品详情格式** | 存储 HTML 富文本并在小程序端依赖 `rich-text` 解析 | 带来跨端样式漂移、图片懒加载差异及 XSS 过滤安全维护负担；结构化图文块更纯净安全 |
| **商品图片上传托管** | 强制编译依赖 `ext-file` 统一附件中心 | 破坏扩展间零强耦合裁剪边界，单裁 `ext-file` 会导致商城无法启动或丢失商品传图能力 |
| **前置 `ext-member` 缺失行为** | `ext-member` 未启用时静默跳过 `ext-mall` 装配 | 会让运维误以为已开启商城却在运行时遇到难以定位的路由 404，启动期显式报错更可诊断 |

---

## 4. 关联后果与约束

1. **跨模块最小增量**：`ateng-solid-common` 的 `common/spi/pay` 新增 `PayMockConfirmCommand`、`PayMockConfirmResult` 与 `PayGatewayService#confirmMockPayment`（`NoopPayGatewayService` 同步兜底）；`ateng-solid-ext-pay` `PayGatewayServiceImpl` 实现该方法；其余扩展模块零修改。
2. **数据与契约配额冻结**：`ateng-solid-ext-mall` 单模块双态同源（`bootstrap` + `cloud-system`），独占双库 Flyway `ext_mall`（顺位 `270`，9 表：`ext_mall_{banner,category,spu,sku,cart_item,address,order,order_item,after_sale}`）、确定性菜单权限种子 `67000 ~ 67504`（预留号段 `67000 ~ 67999`，全量 `platform_only = 0`）与业务错误码段 `128000 ~ 128999`（实际 `128001 ~ 128034`）。
3. **架构守卫与裁剪约束**：`ArchitectureGuardTest` 增补规则 36~38（跨扩展仅白名单放行 `ext.member.api`、核心包零 `jakarta.servlet`、`/app/mall/public/**` 与受保护路径鉴权注解硬断言）；`ResultCodeSegmentTest` 纳管 `128000 ~ 128999`；`scripts/customize/extensions-manifest.mjs` 登记 `id: 'mall'` 与 `requiresExtensions: ['member']`，确保“单裁商城保留纯会员底座”与“全裁回纯净后台”均无残留。
