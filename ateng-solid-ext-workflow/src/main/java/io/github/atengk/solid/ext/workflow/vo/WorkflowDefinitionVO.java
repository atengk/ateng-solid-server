package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessDefinitionStatus;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 流程定义主模板及草稿视图对象（全部雪花主键以字符串输出，严禁使用 {@code NumericLongSerializer}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowDefinitionVO {

    /**
     * 流程定义主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 流程唯一编码
     */
    private String processKey;

    /**
     * 流程名称
     */
    private String name;

    /**
     * 流程分类编码
     */
    private String category;

    /**
     * 流程分类中文标签
     */
    private String categoryLabel;

    /**
     * 流程状态（DRAFT / PUBLISHED / SUSPENDED）
     */
    private ProcessDefinitionStatus status;

    /**
     * 流程状态中文标签
     */
    private String statusLabel;

    /**
     * 最新已发布版本号
     */
    private Integer latestVersion;

    /**
     * 当前生效发布版本号
     */
    private Integer publishedVersion;

    /**
     * 乐观锁版本号（用于草稿更新并发防覆盖）
     */
    private Integer version;

    /**
     * 草稿流程图定义
     */
    private ProcessGraph draftGraph;

    /**
     * 草稿表单结构 Schema
     */
    @Builder.Default
    private Map<String, Object> draftFormSchema = new LinkedHashMap<>();

    /**
     * 草稿字段权限矩阵
     */
    @Builder.Default
    private Map<String, Map<String, FieldPermission>> draftFieldPermissions = new LinkedHashMap<>();

    /**
     * 草稿流程策略
     */
    private ProcessPolicy draftPolicy;

    /**
     * 服务端是否显式允许 SpEL 条件表达式求值
     */
    private boolean spelEnabled;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
