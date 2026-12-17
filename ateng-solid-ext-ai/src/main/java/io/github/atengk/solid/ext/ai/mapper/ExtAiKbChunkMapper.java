package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbChunk;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 知识切片与持久向量载荷无软删物理表 {@code ext_ai_kb_chunk} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiKbChunkMapper extends BaseMapper<ExtAiKbChunk> {

    /**
     * 物理清理指定知识库与索引版本下的全部切片。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @return 删除行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version = #{indexVersion}")
    int deleteByKbAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("kbId") Long kbId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 物理清理指定知识库下全部分版本切片。
     *
     * @param tenantId 所属租户主键
     * @param kbId     知识库主键
     * @return 删除行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("tenantId") Long tenantId, @Param("kbId") Long kbId);

    /**
     * 物理清理指定文档在特定索引版本下的全部切片。
     *
     * @param tenantId     所属租户主键
     * @param docId        文档主键
     * @param indexVersion 索引版本号
     * @return 删除行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND doc_id = #{docId} AND index_version = #{indexVersion}")
    int deleteByDocAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("docId") Long docId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 物理清理指定文档全部分版本切片。
     *
     * @param tenantId 所属租户主键
     * @param docId    文档主键
     * @return 删除行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND doc_id = #{docId}")
    int deleteByDoc(@Param("tenantId") Long tenantId, @Param("docId") Long docId);

    /**
     * 统计指定知识库与索引版本下全部切片数（含禁用，用于容量基线校验）。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @return 切片总数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version = #{indexVersion}")
    int countByKbAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("kbId") Long kbId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 统计指定知识库与索引版本下处于启用状态的切片数。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @return 启用切片数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version = #{indexVersion} AND enabled = 1")
    int countEnabledByKbAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("kbId") Long kbId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 按确定顺序查询指定知识库与索引版本下全部启用切片（供 {@code db} 模式与 BM25 分片懒加载恢复）。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @return 启用切片有序列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} "
            + "AND index_version = #{indexVersion} AND enabled = 1 ORDER BY doc_id ASC, chunk_no ASC, id ASC")
    List<ExtAiKbChunk> selectEnabledByKbAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("kbId") Long kbId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 查询指定知识库与索引版本下的全部切片主键列表（用于 Milvus 按 ID 精确移除旧版本向量）。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @return 切片主键列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT id FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version = #{indexVersion}")
    List<Long> selectIdsByKbAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("kbId") Long kbId,
            @Param("indexVersion") int indexVersion
    );

    /**
     * 查询指定文档与索引版本下的全部切片主键列表（用于 Milvus 按 ID 精确移除单文档向量）。
     *
     * @param tenantId     所属租户主键
     * @param docId        文档主键
     * @param indexVersion 索引版本号
     * @return 切片主键列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT id FROM ext_ai_kb_chunk WHERE tenant_id = #{tenantId} AND doc_id = #{docId} AND index_version = #{indexVersion}")
    List<Long> selectIdsByDocAndVersion(
            @Param("tenantId") Long tenantId,
            @Param("docId") Long docId,
            @Param("indexVersion") int indexVersion
    );
}
