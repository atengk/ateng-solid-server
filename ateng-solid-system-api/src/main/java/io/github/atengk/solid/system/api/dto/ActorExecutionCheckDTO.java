package io.github.atengk.solid.system.api.dto;

import java.io.Serial;
import java.io.Serializable;

/**
 * 异步或后台任务开跑前实时安全复核结果（零口令密文暴露，一次判定在职、跨租户超管与实时权限）。
 *
 * @param userActive 操作人账号在归属租户下是否正常启用且未软删除
 * @param superAdmin 操作人是否具备平台默认租户有效 {@code super_admin} 角色
 * @param permitted  操作人在目标生效租户下是否允许执行目标权限标识（受跨租户隔离、租户套餐与停用扩展过滤）
 * @author Ateng
 * @since 2026-12-15
 */
public record ActorExecutionCheckDTO(
        boolean userActive,
        boolean superAdmin,
        boolean permitted
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 账号不可用或参数非法的默认拒止快照
     */
    public static final ActorExecutionCheckDTO INACTIVE = new ActorExecutionCheckDTO(false, false, false);
}
