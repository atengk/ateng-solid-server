package io.github.atengk.solid.ext.mall.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 精简示范精品商城（{@code ext-mall}）独占业务错误码定义（号段 {@code 128000 ~ 128999}，实际使用 {@code 128001 ~ 128034}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum ExtMallResultCode implements IResultCode {

    /**
     * 当前门店未开通商城服务
     */
    EXTENSION_NOT_GRANTED(128001, "当前门店未开通商城服务"),

    /**
     * 首页轮播配置不存在
     */
    BANNER_NOT_FOUND(128002, "首页轮播配置不存在"),

    /**
     * 轮播跳转目标无效或已删除
     */
    BANNER_TARGET_INVALID(128003, "轮播跳转目标无效或已删除"),

    /**
     * 商品分类不存在
     */
    CATEGORY_NOT_FOUND(128004, "商品分类不存在"),

    /**
     * 商品分类最多支持两级
     */
    CATEGORY_LEVEL_EXCEEDED(128005, "商品分类最多支持两级"),

    /**
     * 同级分类名称已存在
     */
    CATEGORY_NAME_DUPLICATE(128006, "同级分类名称已存在"),

    /**
     * 该分类下存在子分类或商品，禁止删除
     */
    CATEGORY_HAS_CHILDREN_OR_PRODUCTS(128007, "该分类下存在子分类或商品，禁止删除"),

    /**
     * 商品不存在
     */
    PRODUCT_NOT_FOUND(128008, "商品不存在"),

    /**
     * 商品编码已存在
     */
    PRODUCT_CODE_DUPLICATE(128009, "商品编码已存在"),

    /**
     * 商品已下架或暂不可售
     */
    PRODUCT_NOT_ON_SALE(128010, "商品已下架或暂不可售"),

    /**
     * 商品上架中或存在在途订单/售后，禁止删除
     */
    PRODUCT_DELETE_FORBIDDEN(128011, "商品上架中或存在在途订单/售后，禁止删除"),

    /**
     * 上架商品至少需要一个启用且售价大于零的规格
     */
    PRODUCT_ON_SALE_INVALID(128012, "上架商品至少需要一个启用且售价大于零的规格"),

    /**
     * 商品规格不存在
     */
    SKU_NOT_FOUND(128013, "商品规格不存在"),

    /**
     * 规格编码已存在
     */
    SKU_CODE_DUPLICATE(128014, "规格编码已存在"),

    /**
     * 商品库存不足
     */
    STOCK_INSUFFICIENT(128015, "商品库存不足，请调整数量后重试"),

    /**
     * 购物车商品种类已达上限
     */
    CART_LIMIT_EXCEEDED(128016, "购物车商品种类已达上限"),

    /**
     * 购物车中无有效可结算商品
     */
    CART_ITEM_INVALID(128017, "购物车中无有效可结算商品"),

    /**
     * 收货地址不存在
     */
    ADDRESS_NOT_FOUND(128018, "收货地址不存在"),

    /**
     * 收货地址数量已达上限
     */
    ADDRESS_LIMIT_EXCEEDED(128019, "收货地址数量已达上限"),

    /**
     * 商品购买数量超出允许范围
     */
    ITEM_QTY_INVALID(128020, "商品购买数量须在 1 到 99 之间"),

    /**
     * 订单不存在
     */
    ORDER_NOT_FOUND(128021, "订单不存在"),

    /**
     * 当前订单状态不支持此操作
     */
    ORDER_STATE_NOT_ALLOWED(128022, "当前订单状态不支持此操作"),

    /**
     * 商品价格已变动，请重新确认金额
     */
    ORDER_PRICE_CHANGED(128023, "商品价格已变动，请确认最新金额后重新提交"),

    /**
     * 订单重复提交
     */
    ORDER_DUPLICATE_SUBMIT(128024, "订单已提交，请勿重复操作"),

    /**
     * 订单已超时关闭
     */
    ORDER_EXPIRED(128025, "订单已超时关闭，请重新下单"),

    /**
     * 订单存在处理中的售后申请
     */
    ORDER_HAS_ACTIVE_AFTER_SALE(128026, "该订单存在处理中的售后申请，暂不能发货或重复操作"),

    /**
     * 支付服务未启用
     */
    PAY_SERVICE_UNAVAILABLE(128027, "支付服务未启用，暂不支持在线支付或退款"),

    /**
     * 使用微信支付需先绑定微信账号
     */
    PAY_OPENID_REQUIRED(128028, "请先绑定微信账号后再使用微信支付"),

    /**
     * 模拟支付未启用或当前环境禁止使用
     */
    MOCK_PAY_DISABLED(128029, "模拟支付未启用或当前环境禁止使用"),

    /**
     * 售后申请单不存在
     */
    AFTER_SALE_NOT_FOUND(128030, "售后申请单不存在"),

    /**
     * 该订单已存在进行中的售后申请
     */
    AFTER_SALE_DUPLICATE(128031, "该订单已存在进行中的售后申请"),

    /**
     * 订单已超过售后申请有效期
     */
    AFTER_SALE_WINDOW_EXPIRED(128032, "订单已超过售后申请有效期"),

    /**
     * 当前售后状态不支持此操作
     */
    AFTER_SALE_STATE_NOT_ALLOWED(128033, "当前售后状态不支持此操作"),

    /**
     * 售后凭证图片不合法或超过张数上限
     */
    AFTER_SALE_EVIDENCE_INVALID(128034, "售后凭证图片不合法或超过张数上限");

    private final Integer code;
    private final String msg;
}
