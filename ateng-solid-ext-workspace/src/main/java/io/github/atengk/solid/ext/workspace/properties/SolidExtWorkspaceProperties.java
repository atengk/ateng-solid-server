package io.github.atengk.solid.ext.workspace.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 个人效率工作空间扩展（{@code ext-workspace}）强类型配置属性，承载单开关装配控制、
 * 个人实体配额、单条正文长度护栏、增量同步批次上限及全局检索单源超时阈值。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.workspace")
public class SolidExtWorkspaceProperties {

    /**
     * 是否启用个人效率工作空间扩展（默认关闭，实现单开关零装配）
     */
    private boolean enabled = false;

    /**
     * 单用户活跃 Markdown 便签数量上限（默认 500）
     */
    private int maxNotesPerUser = 500;

    /**
     * 单用户活跃待办看板条目数量上限（默认 1000）
     */
    private int maxTodosPerUser = 1000;

    /**
     * 单用户活跃常用文本片段数量上限（默认 500）
     */
    private int maxSnippetsPerUser = 500;

    /**
     * 单条 Markdown 便签正文字符长度上限（默认 100,000）
     */
    private int maxNoteContentLength = 100_000;

    /**
     * 单条常用文本片段正文字符长度上限（默认 20,000）
     */
    private int maxSnippetContentLength = 20_000;

    /**
     * 单次 {@code sync/push} 批量推送条目数上限（默认 100）
     */
    private int maxPushBatchSize = 100;

    /**
     * 单次 {@code sync/pull} 未显式传参时的默认拉取条数（默认 100）
     */
    private int defaultPullLimit = 100;

    /**
     * 单次 {@code sync/pull} 允许的最大拉取条数夹逼上限（默认 200）
     */
    private int maxPullLimit = 200;

    /**
     * 全局聚合检索单个提供者硬超时上限（默认 1500ms）
     */
    private Duration searchProviderTimeout = Duration.ofMillis(1500);
}
