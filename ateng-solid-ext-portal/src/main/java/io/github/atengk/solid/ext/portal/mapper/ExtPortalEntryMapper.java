package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门户统一 6 类公开内容聚合主表数据访问接口（含定时发布 CAS、异步计数回写与双库 ANSI 检索）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public interface ExtPortalEntryMapper extends BaseMapper<ExtPortalEntry> {

    /**
     * 条件 CAS 将到期定时发布条目原子推进为已发布状态，防并发编辑或重复扫表覆盖。
     *
     * @param id       条目主键
     * @param tenantId 归属租户主键
     * @param now      当前执行时间
     * @return 受影响行数（1 表示抢占发布成功，0 表示已被其他流程变更）
     */
    @Update("""
            UPDATE ext_portal_entry
            SET status = 'PUBLISHED', update_time = #{now}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND status = 'SCHEDULED'
              AND deleted = 0
              AND publish_time <= #{now}
            """)
    int promoteScheduledToPublished(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("now") LocalDateTime now
    );

    /**
     * 原子累加内容条目的公开阅读量（供异步计数刷库引擎每 60 秒批量回写）。
     *
     * @param id       条目主键
     * @param tenantId 归属租户主键
     * @param delta    增量阅读数（正整数）
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_portal_entry
            SET view_count = COALESCE(view_count, 0) + #{delta}
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND deleted = 0
            """)
    int incrementViewCount(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("delta") long delta
    );

    /**
     * 公开已发布且具备目标语种译文的内容分页查询（严格过滤次语种缺译条目，双库 ANSI 兼容）。
     *
     * @param page       MyBatis-Plus 分页参数
     * @param tenantId   目标站点租户主键
     * @param localeCode 目标协商语种
     * @param entryTypes 允许的内容类型列表
     * @param categoryId 可选分类主键
     * @param featured   可选是否精选（1是 0否）
     * @param keywordEsc 可选转义后的小写 LIKE 模式（含首尾 {@code %}，以 {@code !} 转义）
     * @return 分页条目投影结果
     */
    @Select("""
            <script>
            SELECT
                e.id              AS id,
                e.entry_type      AS entryType,
                e.category_id     AS categoryId,
                e.slug            AS slug,
                e.cover_key       AS coverKey,
                e.publish_time    AS publishTime,
                e.is_pinned       AS isPinned,
                e.is_featured     AS isFeatured,
                e.sort            AS sort,
                e.view_count      AS viewCount,
                e.extra_json      AS extraJson,
                e.update_time     AS updateTime,
                i.locale_code     AS localeCode,
                i.title           AS title,
                i.summary         AS summary,
                i.content_md      AS contentMd,
                i.extra_i18n_json AS extraI18nJson
            FROM ext_portal_entry e
            INNER JOIN ext_portal_entry_i18n i
                    ON i.entry_id = e.id
                   AND i.tenant_id = e.tenant_id
                   AND i.locale_code = #{localeCode}
            WHERE e.tenant_id = #{tenantId}
              AND e.deleted = 0
              AND e.status = 'PUBLISHED'
              AND e.entry_type IN
              <foreach collection="entryTypes" item="type" open="(" separator="," close=")">
                  #{type}
              </foreach>
              <if test="categoryId != null">
                  AND e.category_id = #{categoryId}
              </if>
              <if test="featured != null">
                  AND e.is_featured = #{featured}
              </if>
              <if test="keywordEsc != null and keywordEsc != ''">
                  AND (
                      LOWER(i.title) LIKE #{keywordEsc} ESCAPE '!'
                      OR LOWER(COALESCE(i.summary, '')) LIKE #{keywordEsc} ESCAPE '!'
                      OR LOWER(COALESCE(i.content_md, '')) LIKE #{keywordEsc} ESCAPE '!'
                  )
              </if>
            ORDER BY e.is_pinned DESC, e.sort ASC, e.publish_time DESC, e.id DESC
            </script>
            """)
    IPage<PublicEntryRow> selectPublishedLocalizedPage(
            IPage<PublicEntryRow> page,
            @Param("tenantId") Long tenantId,
            @Param("localeCode") String localeCode,
            @Param("entryTypes") List<String> entryTypes,
            @Param("categoryId") Long categoryId,
            @Param("featured") Integer featured,
            @Param("keywordEsc") String keywordEsc
    );

    /**
     * 公开已发布内容联表投影行（承接列表查询与 5 类聚合检索）。
     */
    @Getter
    @Setter
    @NoArgsConstructor
    class PublicEntryRow {
        private Long id;
        private String entryType;
        private Long categoryId;
        private String slug;
        private String coverKey;
        private LocalDateTime publishTime;
        private Integer isPinned;
        private Integer isFeatured;
        private Integer sort;
        private Long viewCount;
        private String extraJson;
        private LocalDateTime updateTime;
        private String localeCode;
        private String title;
        private String summary;
        private String contentMd;
        private String extraI18nJson;
    }
}
