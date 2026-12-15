package io.github.atengk.solid.ext.taskcenter.session;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 异步任务导入源文件上传会话快照。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskUploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 全局唯一上传会话令牌
     */
    private String uploadToken;

    /**
     * 工作租户主键
     */
    private Long tenantId;

    /**
     * 操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 操作人账号快照
     */
    private String operatorUsername;

    /**
     * 强绑定的异步任务处理器编码
     */
    private String taskCode;

    /**
     * 净化后的原始文件名
     */
    private String originalName;

    /**
     * 规划的对象存储相对键（task-center/input/...）
     */
    private String objectKey;

    /**
     * 底层存储驱动类型
     */
    private String storageType;

    /**
     * 规范小写扩展名
     */
    private String fileExt;

    /**
     * 安全 MIME 内容类型
     */
    private String contentType;

    /**
     * 初始化声明字节大小
     */
    private Long declaredSize;

    /**
     * 裁决上传模式
     */
    private String uploadMode;

    /**
     * 分片字节大小
     */
    private Long partSize;

    /**
     * 总分片数
     */
    private Integer totalParts;

    /**
     * 分片上传任务标识
     */
    private String multipartUploadId;

    /**
     * 当前会话状态
     */
    @Builder.Default
    private TaskUploadSessionStatus status = TaskUploadSessionStatus.INIT;

    /**
     * 服务端代理模式下已完成分片序号集合
     */
    @Builder.Default
    private Set<Integer> uploadedParts = new LinkedHashSet<>();

    /**
     * 创建时间戳（毫秒）
     */
    private Long createdAtEpochMs;

    /**
     * 过期时间戳（毫秒）
     */
    private Long expireAtEpochMs;
}
