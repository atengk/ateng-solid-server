package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 同步协议中常用文本片段的强类型载荷视图（墓碑行仅保留核心元信息，{@code content} 为空）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSnippetPayloadVO {

    /**
     * 文本片段标题
     */
    private String title;

    /**
     * 快捷触发词
     */
    private String shortcut;

    /**
     * 自定义分组分类
     */
    private String category;

    /**
     * 片段正文内容（墓碑精简快照下可为空）
     */
    private String content;

    /**
     * 累计使用次数
     */
    private Integer useCount;
}
