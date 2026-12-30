package io.github.atengk.solid.ext.file.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 不可变附件台账持久层 Mapper（仅在 {@code ateng.solid.ext.file.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public interface ExtFileMapper extends AtengBaseMapper<ExtFile> {

    /**
     * 仅在记录未删除且摘要尚未写入时异步回填服务端实算的 {@code content_sha256}（幂等更新）。
     *
     * @param tenantId      所属租户主键
     * @param id            附件主键
     * @param contentSha256 64 位小写 SHA-256 十六进制摘要
     * @return 更新行数
     */
    @Update("""
            UPDATE ext_file
            SET content_sha256 = #{contentSha256}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND deleted = 0
              AND (content_sha256 IS NULL OR content_sha256 = '')
            """)
    int updateContentSha256IfBlank(
            @Param("tenantId") Long tenantId,
            @Param("id") Long id,
            @Param("contentSha256") String contentSha256
    );
}
