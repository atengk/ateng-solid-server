# ateng-solid-ext-mall

精简示范精品商城可插拔业务扩展上下文，面向外部消费端提供商品编目浏览、购物车、收货地址、下单支付与整单售后退款参考闭环，并保持与会员底座弱耦合以便非电商项目一键裁剪。

## Language

- **商品主体（SPU / `ext_mall_spu`）**：同一款商品的公共档案载体，承载名称、副标题、分类、封面图、轮播图、纯结构化详情图文块、规格模式、推荐标记与上下架状态。
  _Avoid_：物料、产品库条目。

- **规格单品（SKU / `ext_mall_sku`）**：SPU 下可独立定价、原子扣减库存与下单结算的最小销售单元；单规格商品仍持久化 1 条默认 SKU（展示文案为 `"默认规格"`）。
  _Avoid_：型号、属性项。

- **结构化详情块（Detail Block）**：由纯 `TEXT` 文本段与 `IMAGE` 图片引用组成的有序 JSON 数组，严禁包含 HTML 富文本标签以免疫 XSS 并适配小程序原生渲染。
  _Avoid_：富文本、HTML 正文。

- **直购结算（`DIRECT_BUY`）**：从商品详情页跳过购物车、直接携带指定 `skuId` 与数量发起的结算预览与下单模式，不改动会员购物车记录。
  _Avoid_：快捷支付、免密下单。

- **购物车结算（`CART`）**：基于会员当前勾选且有效的购物车行发起的结算预览与下单模式，成单时同事务移除对应已结算购物车行。
  _Avoid_：合并下单、批量采购单。

- **商城订单（Mall Order / `ext_mall_order`）**：由会员在租户内发起的交易单据，具备五项主状态（`PENDING_PAY` / `PENDING_SHIP` / `SHIPPED` / `COMPLETED` / `CLOSED`）与独立正交的售后状态（`after_sale_status`）。
  _Avoid_：支付单、交易流水。

- **正交售后状态（`after_sale_status`）**：挂载于订单主表上的售后聚合状态（`NONE` / `IN_PROGRESS` / `REFUNDED`），与订单主状态解耦；整单退款完成后主状态收口为 `CLOSED` 且 `after_sale_status = REFUNDED`。
  _Avoid_：退款子状态、订单第六主态。

- **整单仅退款（`REFUND_ONLY`）**：仅适用于 `PENDING_SHIP` 待发货订单的整单售后类型，后台审核通过即刻触发原路退款，退款成功后自动原子回补商品库存。
  _Avoid_：部分退款、订单取消。

- **整单退货退款（`RETURN_REFUND`）**：仅适用于 `SHIPPED` 已发货或 `COMPLETED` 已收货（售后窗口期内）订单的整单售后类型，审核通过进入待退货阶段并由商家确认收货后触发原路退款，因实物需质检故不自动回补库存。
  _Avoid_：换货、自动回库退款。

- **迟到支付异常（`pay_anomaly`）**：商城订单已因超时关闭为 `CLOSED` 却收到支付渠道成功回调的极端竞态标记；系统留痕高优告警交运营人工核退，绝不静默自动出账。
  _Avoid_：重复支付、渠道掉单。

- **公开运营素材（Public Mall Media）**：归属管理端上传、面向游客与会员展示的轮播图、分类图标、商品主图/轮播/详情图与 SKU 图，落盘于公开素材路径前缀。
  _Avoid_：系统附件、私有凭证。

- **私有售后凭证（After-Sale Evidence）**：由买家上传随售后申请提交的实物瑕疵或票据图片，落盘于买家私有路径前缀，读侧恒签发短时 `inline` 预签名链接。
  _Avoid_：公开评论图、工单附件。

## Boundaries

- **向内允许依赖**：[`ateng-solid-common`](../ateng-solid-common/CONTEXT.md)、[`ateng-solid-system-api`](../ateng-solid-system-api/CONTEXT.md) 与 [`ateng-solid-ext-member-api`](../ateng-solid-ext-member-api/CONTEXT.md)；支付能力仅通过 `common` 中的 `PayGatewayService` SPI 与领域事件弱耦合。
- **绝对禁止依赖**：`ext-member-storage`、`ext-member-auth`、`ext-pay`、`ext-file`、`ext-job-local`、`ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security` 实现。
