package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 审批附件现签受控下载短链响应视图对象（强制 {@code Content-Disposition: attachment}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowAttachmentDownloadVO {

    /**
     * 附件台账主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long fileId;

    /**
     * 安全下载展示文件名
     */
    private String fileName;

    /**
     * 核验后的安全 MIME 类型
     */
    private String contentType;

    /**
     * 文件真实字节大小
     */
    private Long fileSize;

    /**
     * 现签 5 分钟受控下载短链
     */
    private String downloadUrl;

    /**
     * 短链失效时间
     */
    private LocalDateTime expireAt;
}
