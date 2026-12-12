package io.github.atengk.solid.ext.open.platform.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 双密钥平滑轮换请求，支持指定旧主密钥下沉为副密钥的宽限小时数。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class SecretRotateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 宽限期小时数（仅允许 0 / 1 / 6 / 24 / 72，为空则使用系统默认 24 小时；为 0 时不保留副密钥）
     */
    private Integer gracePeriodHours;
}
