package io.github.atengk.solid.ext.member.storage.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 终端应用连通性探活结果视图对象（脱敏摘要，绝不含 {@code accessToken} 或 {@code appSecret}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Value
@Builder
public class MemberClientProbeVO {

    boolean success;
    long latencyMs;
    String message;
}
