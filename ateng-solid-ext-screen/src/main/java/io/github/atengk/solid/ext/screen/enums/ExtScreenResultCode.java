package io.github.atengk.solid.ext.screen.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 实时数据大屏扩展模块业务错误码枚举（专属分段：117001 ~ 117020）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@AllArgsConstructor
public enum ExtScreenResultCode implements IResultCode {

    /**
     * 实时大屏扩展未启用
     */
    SCREEN_EXTENSION_DISABLED(117001, "实时大屏扩展未启用"),

    /**
     * 大屏不存在或不属于当前工作租户
     */
    SCREEN_NOT_FOUND(117002, "大屏不存在"),

    /**
     * 大屏尚未发布（草稿态禁建分享或请求 published 运行态）
     */
    SCREEN_NOT_PUBLISHED(117003, "大屏尚未发布"),

    /**
     * 大屏已下线，公开投屏访问拒绝
     */
    SCREEN_OFFLINE(117004, "大屏已下线"),

    /**
     * 同租户下大屏编码已存在
     */
    SCREEN_CODE_EXISTS(117005, "大屏编码已存在"),

    /**
     * 画布 JSON 格式非法、超出体量或卡片上限或含禁传高危键
     */
    SCREEN_SCHEMA_INVALID(117006, "大屏画布配置不合法"),

    /**
     * 指标编码未在白名单注册、卡片形态不匹配或参数及采样间隔非法
     */
    SCREEN_METRIC_NOT_ALLOWED(117007, "指标未注册或卡片配置与指标契约不兼容"),

    /**
     * 指标按需预览采样超时或底层计算失败
     */
    SCREEN_METRIC_QUERY_FAILED(117008, "指标数据采样失败或超时"),

    /**
     * 单屏活跃分享数量达到上限
     */
    SCREEN_SHARE_LIMIT_EXCEEDED(117009, "单屏有效分享数量已达上限"),

    /**
     * 投屏分享不存在、已被删除或不属于当前租户
     */
    SCREEN_SHARE_NOT_FOUND(117010, "投屏分享不存在"),

    /**
     * 投屏分享已被管理员手动撤销
     */
    SCREEN_SHARE_REVOKED(117011, "投屏分享已被撤销"),

    /**
     * 投屏分享已超过有效期
     */
    SCREEN_SHARE_EXPIRED(117012, "投屏分享已过期"),

    /**
     * 投屏查看口令缺失或错误
     */
    SCREEN_SHARE_PASSCODE_INVALID(117013, "查看口令错误或缺失"),

    /**
     * 投屏查看口令连续输错超限触发临时锁定
     */
    SCREEN_SHARE_PASSCODE_LOCKED(117014, "口令错误次数过多，请稍后再试"),

    /**
     * X-Screen-Share-Token 缺失、无效、已过期或已被撤销驱逐
     */
    SCREEN_SHARE_ACCESS_TOKEN_INVALID(117015, "投屏访问凭证无效或已失效"),

    /**
     * 投屏大屏所属工作租户已停用或逻辑删除
     */
    SCREEN_TENANT_UNAVAILABLE(117016, "所属租户不可用"),

    /**
     * realtime-enabled=false 时调用 WS 短票据接口拒止
     */
    SCREEN_REALTIME_DISABLED(117017, "大屏实时推流通道未开启"),

    /**
     * 尚未发布过任何快照无法执行放弃草稿还原
     */
    SCREEN_DRAFT_DISCARD_FORBIDDEN(117018, "大屏尚未发布，无法放弃草稿还原"),

    /**
     * 导入的大屏 JSON 文件结构非法或版本不受支持
     */
    SCREEN_IMPORT_INVALID(117019, "大屏导入文件格式不合法"),

    /**
     * 大屏并发保存触发乐观锁冲突
     */
    SCREEN_VERSION_CONFLICT(117020, "大屏已被他人修改，请刷新后重试");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示
     */
    private final String msg;
}
