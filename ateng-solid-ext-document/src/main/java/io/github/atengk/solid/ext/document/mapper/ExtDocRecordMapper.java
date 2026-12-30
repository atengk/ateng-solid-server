package io.github.atengk.solid.ext.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 文档生成与治理只读不可篡改台账表 {@code ext_doc_record} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtDocRecordMapper extends BaseMapper<ExtDocRecord> {

    /**
     * 在配置打印份数硬上限时，以单条原子条件 SQL 累加打印份数并更新末次打印观测列。
     * <p>
     * 并发高争用下由数据库行锁与 {@code print_count + #{copies} <= #{maxPrintCount}} 条件保证绝不超限；
     * 同时限定 {@code artifact_cleaned = 0}，杜绝与清理定时任务并发穿透。
     * </p>
     *
     * @param id            台账主键
     * @param tenantId      租户主键
     * @param copies        本次打印份数（{@code 1..99}）
     * @param maxPrintCount 模板配置的打印份数硬上限
     * @param now           回执时间
     * @param actor         操作人账号
     * @return 更新行数（{@code 1} 表示成功，{@code 0} 表示超限或产物已被清理）
     */
    @Update("""
            UPDATE ext_doc_record
               SET print_count = print_count + #{copies},
                   last_printed_at = #{now},
                   last_printed_by = #{actor}
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND artifact_cleaned = 0
               AND print_count + #{copies} <= #{maxPrintCount}
            """)
    int incrementPrintCountWithLimit(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("copies") int copies,
            @Param("maxPrintCount") int maxPrintCount,
            @Param("now") LocalDateTime now,
            @Param("actor") String actor
    );

    /**
     * 无上限场景（纯 PDF 治理无模板、原模板已删或未设 {@code maxPrintCount}）下原子累加打印份数。
     *
     * @param id       台账主键
     * @param tenantId 租户主键
     * @param copies   本次打印份数（{@code 1..99}）
     * @param now      回执时间
     * @param actor    操作人账号
     * @return 更新行数
     */
    @Update("""
            UPDATE ext_doc_record
               SET print_count = print_count + #{copies},
                   last_printed_at = #{now},
                   last_printed_by = #{actor}
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND artifact_cleaned = 0
            """)
    int incrementPrintCountUnlimited(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("copies") int copies,
            @Param("now") LocalDateTime now,
            @Param("actor") String actor
    );
}
