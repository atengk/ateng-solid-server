package io.github.atengk.solid.ext.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.workflow.entity.ExtWfAttachment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 审批工作流附件台账持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface ExtWfAttachmentMapper extends BaseMapper<ExtWfAttachment> {

    /**
     * 基于上传人与草稿态 CAS 原子绑定审批附件至指定实例及表单字段，防止并发双绑与跨实例盗链嫁接。
     *
     * @param id         附件主键（fileId）
     * @param tenantId   工作租户主键
     * @param uploaderId 上传人用户主键（必须与当前提交操作人一致）
     * @param instanceId 目标流程实例主键
     * @param fieldKey   表单字段路径（顶层或 subformKey.childKey）
     * @param updateTime 更新时间
     * @return 更新影响行数（为 1 表示绑定成功，0 表示已被篡改、跨人或跨实例占用）
     */
    @Update("""
            UPDATE ext_wf_attachment
               SET status = 'BOUND',
                   instance_id = #{instanceId},
                   field_key = #{fieldKey},
                   update_time = #{updateTime}
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND uploader_id = #{uploaderId}
               AND status = 'DRAFT'
            """)
    int bindDraftAttachment(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("uploaderId") Long uploaderId,
            @Param("instanceId") Long instanceId,
            @Param("fieldKey") String fieldKey,
            @Param("updateTime") LocalDateTime updateTime
    );
}
