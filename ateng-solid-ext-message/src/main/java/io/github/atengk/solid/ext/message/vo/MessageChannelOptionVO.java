package io.github.atengk.solid.ext.message.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 启用态消息渠道精简下拉选项视图对象。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageChannelOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道主键
     */
    private Long id;

    /**
     * 渠道显示名称
     */
    private String channelName;

    /**
     * 渠道唯一编码
     */
    private String channelCode;

    /**
     * 通道类型
     */
    private String channelType;

    /**
     * 是否默认渠道（0 否，1 是）
     */
    private Integer isDefault;
}
