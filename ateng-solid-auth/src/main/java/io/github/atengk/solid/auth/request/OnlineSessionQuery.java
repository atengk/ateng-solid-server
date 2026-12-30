package io.github.atengk.solid.auth.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 在线会话分页筛选查询参数。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class OnlineSessionQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 登录账号模糊过滤条件
     */
    @Size(max = 64, message = "登录账号筛选条件长度不能超过 64 个字符")
    private String username;

    /**
     * 客户端来源 IP 或网段过滤条件
     */
    @Size(max = 64, message = "客户端 IP 筛选条件长度不能超过 64 个字符")
    private String clientIp;

    /**
     * 登录终端设备类型筛选条件（白名单归一：{@code WEB} / {@code DESKTOP}）
     */
    @Size(max = 32, message = "登录终端类型筛选条件长度不能超过 32 个字符")
    private String loginDevice;

    /**
     * 客户端持久终端指纹精确筛选条件
     */
    @Size(max = 64, message = "终端指纹筛选条件长度不能超过 64 个字符")
    private String deviceId;
}
