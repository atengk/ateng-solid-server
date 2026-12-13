package io.github.atengk.solid.ext.message.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息渠道连通性探测或试发即时结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageChannelTestResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 本次连通性测试记录对应的发送台账主键（{@code isTest = 1}）
     */
    private Long logId;

    /**
     * 是否连通或试发成功
     */
    private boolean success;

    /**
     * 第三方网关返回回执主键（如有）
     */
    private String providerMsgId;

    /**
     * 失败错误码（成功时为 null）
     */
    private String errorCode;

    /**
     * 结果或脱敏错误摘要
     */
    private String errorMessage;

    /**
     * 本次探测耗时（毫秒）
     */
    private long durationMs;
}
