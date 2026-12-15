package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 审批附件完成上传后的脱敏展示对象（永不暴露内部存储桶对象键与路径）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowAttachmentVO {

    /**
     * 附件台账主键（字符串序列化）
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long fileId;

    /**
     * 安全清洗后的原始文件名
     */
    private String fileName;

    /**
     * 真实落盘字节大小
     */
    private Long fileSize;

    /**
     * 核验魔数后的安全 MIME 类型
     */
    private String contentType;
}
