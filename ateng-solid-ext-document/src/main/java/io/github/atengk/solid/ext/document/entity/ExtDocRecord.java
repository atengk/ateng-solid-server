package io.github.atengk.solid.ext.document.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 文档生成与治理只读不可篡改归档台账实体（映射 {@code ext_doc_record}，无软删列）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_doc_record")
public class ExtDocRecord extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 全局唯一记录编号
     */
    private String recordNo;

    /**
     * 关联业务域标签
     */
    private String bizType;

    /**
     * 关联业务单据号
     */
    private String bizNo;

    /**
     * 文档处理与治理操作分类
     */
    private String operationType;

    /**
     * 关联模板主键快照
     */
    private Long templateId;

    /**
     * 模板编码快照
     */
    private String templateCode;

    /**
     * 模板名称快照
     */
    private String templateName;

    /**
     * 命中模板版本号快照
     */
    private Integer templateRevision;

    /**
     * 二次治理来源记录主键
     */
    private Long sourceRecordId;

    /**
     * 发起操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 发起操作人账号快照
     */
    private String operatorUsername;

    /**
     * 治理源文件名
     */
    private String sourceFilename;

    /**
     * 治理源文件 SHA-256 摘要
     */
    private String sourceSha256;

    /**
     * 治理源文件字节数
     */
    private Long sourceFileSize;

    /**
     * 产物对象存储键（doc/artifact/...）
     */
    private String artifactObjectKey;

    /**
     * 产物下载展示文件名
     */
    private String artifactFilename;

    /**
     * 产物 MIME 类型
     */
    private String artifactContentType;

    /**
     * 产物字节数
     */
    private Long artifactFileSize;

    /**
     * 产物 SHA-256 摘要
     */
    private String artifactSha256;

    /**
     * PDF 页数（非 PDF 为 0）
     */
    private Integer pageCount;

    /**
     * 产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    private String retentionPolicy;

    /**
     * 产物到期时间（PERMANENT 为 null 永不过期）
     */
    private LocalDateTime artifactExpireTime;

    /**
     * 产物是否已清理（0 有效，1 已清理；清理绝不篡改 status）
     */
    private Integer artifactCleaned;

    /**
     * 累计已上报本机打印份数（只追加运行态观测列）
     */
    private Integer printCount;

    /**
     * 最近一次本机打印回执时间（只追加运行态观测列）
     */
    private LocalDateTime lastPrintedAt;

    /**
     * 最近一次本机打印回执操作人账号（只追加运行态观测列）
     */
    private String lastPrintedBy;

    /**
     * 剥离口令后的脱敏截断参数摘要 JSON
     */
    private String paramsSnapshotJson;

    /**
     * 执行状态（SUCCESS / FAILED）
     */
    private String status;

    /**
     * 失败原因摘要
     */
    private String errorMessage;

    /**
     * 处理耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 全链路追踪号
     */
    private String traceId;

    /**
     * 记录创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
