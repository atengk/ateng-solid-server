package io.github.atengk.solid.ext.member.storage.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 终端应用非敏感公开配置 JSON 载荷（预留多端扩展参数）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberClientPublicConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 终端应用非敏感公开配置：Apple Services ID / App ID 归属 Team ID（仅 APPLE 渠道使用）
     */
    private String appleTeamId;

    /**
     * 终端应用非敏感公开配置：Apple .p8 私钥对应的 Key ID（仅 APPLE 渠道使用）
     */
    private String appleKeyId;

    /**
     * 预留扩展键值配置
     */
    @Builder.Default
    private Map<String, Object> extras = new LinkedHashMap<>();
}
