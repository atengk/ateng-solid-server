package io.github.atengk.solid.ext.screen.request;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 保存设计器草稿画布请求模型（支持并发保存乐观锁校验）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenDraftSaveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 完整画布 Schema 结构
     */
    @NotNull(message = "草稿画布结构不能为空")
    @JsonAlias("schema")
    private ScreenSchema draftSchema;

    /**
     * 乐观锁预期版本号（传入且与库内不一致时立即触发 117020）
     */
    private Integer version;
}
