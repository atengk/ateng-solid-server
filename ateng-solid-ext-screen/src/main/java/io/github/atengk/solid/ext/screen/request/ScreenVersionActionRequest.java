package io.github.atengk.solid.ext.screen.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 大屏生命周期动作可选乐观锁请求模型（适用于发布、下线与放弃草稿接口）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenVersionActionRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 乐观锁预期版本号（可空；传入且与当前版本不一致时立即触发 117020）
     */
    private Integer version;
}
