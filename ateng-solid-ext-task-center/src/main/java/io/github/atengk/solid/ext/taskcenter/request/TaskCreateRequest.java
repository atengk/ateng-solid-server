package io.github.atengk.solid.ext.taskcenter.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 异步任务提交创建请求（兼作导入文件一步消费安全闸入口）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class TaskCreateRequest {

    /**
     * 目标异步任务处理器编码
     */
    @NotBlank(message = "任务编码不能为空")
    @Size(max = 64, message = "任务编码长度不能超过 64 个字符")
    private String taskCode;

    /**
     * 可选任务展示名称（留空则默认取处理器展示名）
     */
    @Size(max = 128, message = "任务名称长度不能超过 128 个字符")
    private String taskName;

    /**
     * 可选业务执行参数对象（操作审计已被默认屏蔽脱敏，持久层严格加密存储）
     */
    private Map<String, Object> params;

    /**
     * 导入类任务预先通过 init 获取的上传会话令牌（提交瞬间一步原子消费）
     */
    @Size(max = 128, message = "上传令牌长度不能超过 128 个字符")
    private String uploadToken;
}
