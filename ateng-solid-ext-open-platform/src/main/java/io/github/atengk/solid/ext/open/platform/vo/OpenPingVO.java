package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * {@code GET /open/v1/ping} 入站连通性探针响应视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenPingVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用公钥标识
     */
    private String appKey;

    /**
     * 应用名称
     */
    private String appName;

    /**
     * 应用所属权威工作租户主键（受 {@code long-to-string} 全局策略统一输出字符串）
     */
    private Long tenantId;

    /**
     * 当前应用已授权的 Scope 编码列表
     */
    private List<String> scopes;

    /**
     * 服务端当前格式化时间（{@code yyyy-MM-dd HH:mm:ss}）
     */
    private String serverTime;
}
