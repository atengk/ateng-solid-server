package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;

/**
 * PDF 256-AES 口令与权限保护配置（覆写 {@link #toString()} 严禁输出任何口令明文）。
 *
 * @param ownerPassword 管理口令（允许修改权限、印章与解密控制）
 * @param userPassword  打开口令（查阅文档前须输入的访问口令）
 * @param allowPrint    是否允许打印
 * @param allowCopy     是否允许复制文本与图像
 * @param allowModify   是否允许编辑或注释修改
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentSecuritySpec(
        String ownerPassword,
        String userPassword,
        Boolean allowPrint,
        Boolean allowCopy,
        Boolean allowModify
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
        return "DocumentSecuritySpec[hasOwnerPassword=" + (ownerPassword != null && !ownerPassword.isBlank())
                + ", hasUserPassword=" + (userPassword != null && !userPassword.isBlank())
                + ", allowPrint=" + allowPrint
                + ", allowCopy=" + allowCopy
                + ", allowModify=" + allowModify + "]";
    }
}
