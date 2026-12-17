package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 知识库文档上传一步原子消费与提交异步摄取请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbDocUploadCommitRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 初始化阶段签发的上传会话令牌
     */
    @NotBlank(message = "上传会话令牌不能为空")
    private String uploadToken;

    /**
     * 可选覆盖展示文档标题（留空沿用净化后的原文件名）
     */
    @Size(max = 255, message = "文档标题长度不能超过 255 个字符")
    private String docName;
}
