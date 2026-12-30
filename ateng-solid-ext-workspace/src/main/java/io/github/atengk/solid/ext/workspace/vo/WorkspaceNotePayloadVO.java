package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 同步协议中 Markdown 便签的强类型载荷视图（墓碑行仅保留核心元信息，{@code content} 为空）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceNotePayloadVO {

    /**
     * 便签标题
     */
    private String title;

    /**
     * Markdown 正文内容（墓碑精简快照下可为空）
     */
    private String content;

    /**
     * 是否置顶
     */
    private Boolean pinned;

    /**
     * 标签集合（永不为 {@code null}）
     */
    @Builder.Default
    private List<String> tags = Collections.emptyList();
}
