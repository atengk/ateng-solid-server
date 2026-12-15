package io.github.atengk.solid.ext.workflow.entity;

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
 * 审批附件防越权台账实体（映射 {@code ext_wf_attachment}，严格遵守 {@code ADR-0002} 行级 {@code tenant_id BIGINT} 隔离）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_wf_attachment")
public class ExtWfAttachment extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属工作租户主键
     */
    private Long tenantId;

    /**
     * 绑定流程实例主键（草稿态为 {@code null}）
     */
    private Long instanceId;

    /**
     * 所属表单字段路径（顶层 {@code fieldKey} 或子表列 {@code subformKey.childKey}，草稿态为 {@code null}）
     */
    private String fieldKey;

    /**
     * 上传人用户主键
     */
    private Long uploaderId;

    /**
     * StorageOperations 对象存储相对键
     */
    private String objectKey;

    /**
     * 净化后的安全原始文件名
     */
    private String fileName;

    /**
     * 小写安全扩展名（不含点）
     */
    private String fileExt;

    /**
     * 核验魔数后的安全 MIME 内容类型
     */
    private String contentType;

    /**
     * 真实落盘字节大小
     */
    private Long fileSize;

    /**
     * 附件状态（DRAFT / BOUND）
     */
    private String status;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 最后更新时间
     */
    private LocalDateTime updateTime;
}
