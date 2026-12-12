package io.github.atengk.solid.ext.screen.request;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 导入脱敏大屏 JSON 载体请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenImportRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 载体格式标识（可选；若传入非空值必须为 ateng-solid-screen）
     */
    private String format;

    /**
     * 导入目标大屏名称
     */
    @Size(max = 120, message = "大屏名称长度不能超过 120")
    private String screenName;

    /**
     * 导入目标大屏编码
     */
    @Size(max = 64, message = "大屏编码长度不能超过 64")
    @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9_-]{1,63}$", message = "大屏编码格式不合法")
    private String screenCode;

    /**
     * 导入描述信息
     */
    @Size(max = 500, message = "大屏说明长度不能超过 500")
    private String description;

    /**
     * 导入模式：CREATE（默认新建草稿）或 OVERWRITE_DRAFT（覆盖目标大屏草稿）
     */
    private String mode = "CREATE";

    /**
     * 当 mode=OVERWRITE_DRAFT 时可选指定目标大屏主键
     */
    private Long targetScreenId;

    /**
     * 期望覆盖的大屏版本号（可选）
     */
    private Integer version;

    /**
     * 待导入的画布结构
     */
    @JsonAlias("draftSchema")
    private ScreenSchema schema;
}
