package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * 门户首页结构化区块新增与编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalBlockSaveRequest {

    /**
     * 所属页面标识（默认 {@code HOME}）
     */
    @Size(max = 32, message = "页面标识长度不能超过 32 个字符")
    private String pageKey = "HOME";

    /**
     * 10 类白名单结构化区块类型编码
     */
    @NotBlank(message = "区块类型不能为空")
    @Size(max = 32, message = "区块类型长度不能超过 32 个字符")
    private String blockType;

    /**
     * 区块唯一编码（同站点同页面唯一，2~64 位小写字母、数字、下划线或连字符）
     */
    @NotBlank(message = "区块编码不能为空")
    @Size(max = 64, message = "区块编码长度不能超过 64 个字符")
    private String blockCode;

    /**
     * 是否启用展示（1启用 0隐藏，默认 1）
     */
    private Integer enabled = 1;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort = 0;

    /**
     * 语种无关结构化配置（如展示模式、手选条目 ID 列表、列数、配图对象键等，序列化上限 64KB）
     */
    private Map<String, Object> config;

    /**
     * 多语种区块文案与内容项列表（至少填写一种语种）
     */
    @Valid
    @NotEmpty(message = "请至少填写一种语种的区块内容")
    private List<BlockI18nItem> translations;

    /**
     * 区块单语种翻译明细项。
     */
    @Getter
    @Setter
    public static class BlockI18nItem {

        /**
         * 语种编码（BCP-47，如 {@code zh-CN} / {@code en-US}）
         */
        @NotBlank(message = "语种编码不能为空")
        @Size(max = 16, message = "语种编码长度不能超过 16 个字符")
        private String localeCode;

        /**
         * 区块主标题
         */
        @Size(max = 255, message = "区块主标题长度不能超过 255 个字符")
        private String title;

        /**
         * 区块副标题
         */
        @Size(max = 512, message = "区块副标题长度不能超过 512 个字符")
        private String subtitle;

        /**
         * 多语种结构化内容（CTA、指标项、特性卡、FAQ、证言数组等，序列化上限 64KB）
         */
        private Map<String, Object> content;
    }
}
