package io.github.atengk.solid.ext.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * AI 知识库表 {@code ext_ai_kb} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtAiKbMapper extends BaseMapper<ExtAiKb> {

    /**
     * 原子 CAS 锁定知识库进入重建状态（互斥防重并发触发重建）。
     *
     * @param id            知识库主键
     * @param tenantId      所属租户主键
     * @param targetVersion 目标新索引版本号
     * @param updateBy      操作人标识
     * @param now           当前时间
     * @return 影响行数（1 表示抢占成功，0 表示不存在或已在重建中）
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb SET rebuild_status = 'REBUILDING', rebuilding_index_version = #{targetVersion}, "
            + "update_by = #{updateBy}, update_time = #{now} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 AND rebuild_status <> 'REBUILDING'")
    int tryLockForRebuild(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("targetVersion") int targetVersion,
            @Param("updateBy") String updateBy,
            @Param("now") LocalDateTime now
    );

    /**
     * 索引重建全量写就绪后，原子切换激活索引版本、检索模式与嵌入模型快照并解除重建锁。
     *
     * @param id                 知识库主键
     * @param tenantId           所属租户主键
     * @param newActiveVersion   新激活索引版本号
     * @param retrievalMode      新检索模式
     * @param embeddingModelId   新嵌入模型主键（BM25_ONLY 可空）
     * @param embeddingDimension 新向量维度（BM25_ONLY 为 0）
     * @param docCount           当前有效文档总数
     * @param chunkCount         新版本有效切片总数
     * @param now                当前时间
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb SET active_index_version = #{newActiveVersion}, rebuilding_index_version = NULL, "
            + "rebuild_status = 'IDLE', retrieval_mode = #{retrievalMode}, embedding_model_id = #{embeddingModelId,jdbcType=BIGINT}, "
            + "embedding_dimension = #{embeddingDimension}, doc_count = #{docCount}, chunk_count = #{chunkCount}, "
            + "update_time = #{now} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 "
            + "AND rebuild_status = 'REBUILDING' AND rebuilding_index_version = #{newActiveVersion}")
    int finishRebuildAtomically(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("newActiveVersion") int newActiveVersion,
            @Param("retrievalMode") String retrievalMode,
            @Param("embeddingModelId") Long embeddingModelId,
            @Param("embeddingDimension") int embeddingDimension,
            @Param("docCount") int docCount,
            @Param("chunkCount") int chunkCount,
            @Param("now") LocalDateTime now
    );

    /**
     * 重建任务失败后标记失败状态并释放重建目标版本号（线上仍保留旧激活版本可检）。
     *
     * @param id            知识库主键
     * @param tenantId      所属租户主键
     * @param targetVersion 失败的目标版本号
     * @param now           当前时间
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb SET rebuild_status = 'FAILED', rebuilding_index_version = NULL, update_time = #{now} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 "
            + "AND rebuild_status = 'REBUILDING' AND rebuilding_index_version = #{targetVersion}")
    int markRebuildFailed(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("targetVersion") int targetVersion,
            @Param("now") LocalDateTime now
    );

    /**
     * 刷新知识库冗余文档数与激活版本有效切片数。
     *
     * @param id         知识库主键
     * @param tenantId   所属租户主键
     * @param docCount   当前未删除文档数
     * @param chunkCount 当前激活版本启用切片数
     * @param now        当前时间
     * @return 影响行数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE ext_ai_kb SET doc_count = #{docCount}, chunk_count = #{chunkCount}, update_time = #{now} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    int refreshCounts(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("docCount") int docCount,
            @Param("chunkCount") int chunkCount,
            @Param("now") LocalDateTime now
    );
}
