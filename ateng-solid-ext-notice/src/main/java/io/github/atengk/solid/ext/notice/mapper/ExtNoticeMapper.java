package io.github.atengk.solid.ext.notice.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxVO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知公告与站内信主表持久层 Mapper（仅在 {@code ateng.solid.ext.notice.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public interface ExtNoticeMapper extends AtengBaseMapper<ExtNotice> {

    /**
     * 个人收件箱跨库标准 SQL 分页查询（全员公告零扇出动态聚合，定向通知关联已有回执）。
     *
     * @param page             分页对象
     * @param tenantId         登录人归属租户主键
     * @param userId           登录人用户主键
     * @param userCreateTime   登录人账号创建时间（全员公告时间下界，可空）
     * @param noticeType       体裁筛选（可空）
     * @param level            重要程度筛选（可空）
     * @param isRead           已读状态筛选（0/1，可空）
     * @param likeTitlePattern 已转义 LIKE 模式串（可空）
     * @param sincePublishTime 可选发布时间下界过滤（含，可空）
     * @param prioritizeUnread 是否优先将未读排在前面
     * @return 个人收件箱分页列表
     */
    @Select("""
            <script>
            SELECT n.id AS id,
                   n.notice_type AS noticeType,
                   n.level AS level,
                   n.title AS title,
                   n.target_type AS targetType,
                   n.biz_url AS bizUrl,
                   n.publish_time AS publishTime,
                   COALESCE(r.is_read, 0) AS isRead,
                   r.read_time AS readTime,
                   COALESCE(r.is_hidden, 0) AS isHidden
            FROM ext_notice n
            LEFT JOIN ext_notice_receipt r
              ON r.tenant_id = n.tenant_id
             AND r.notice_id = n.id
             AND r.user_id = #{userId}
            WHERE n.tenant_id = #{tenantId}
              AND n.deleted = 0
              AND n.status = 'PUBLISHED'
              AND COALESCE(r.is_hidden, 0) = 0
              AND (
                   (n.target_type = 'ALL'
                    <if test="userCreateTime != null">
                      AND n.publish_time &gt;= #{userCreateTime}
                    </if>
                   )
                OR (n.target_type &lt;&gt; 'ALL' AND r.id IS NOT NULL)
              )
              <if test="noticeType != null">
                AND n.notice_type = #{noticeType}
              </if>
              <if test="level != null">
                AND n.level = #{level}
              </if>
              <if test="isRead != null">
                AND COALESCE(r.is_read, 0) = #{isRead}
              </if>
              <if test="likeTitlePattern != null">
                AND n.title LIKE #{likeTitlePattern} ESCAPE '!'
              </if>
              <if test="sincePublishTime != null">
                AND n.publish_time &gt;= #{sincePublishTime}
              </if>
            <choose>
              <when test="prioritizeUnread">
                ORDER BY COALESCE(r.is_read, 0) ASC, n.publish_time DESC, n.id DESC
              </when>
              <otherwise>
                ORDER BY n.publish_time DESC, n.id DESC
              </otherwise>
            </choose>
            </script>
            """)
    Page<NoticeInboxVO> selectInboxPage(
            Page<NoticeInboxVO> page,
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("userCreateTime") LocalDateTime userCreateTime,
            @Param("noticeType") String noticeType,
            @Param("level") String level,
            @Param("isRead") Integer isRead,
            @Param("likeTitlePattern") String likeTitlePattern,
            @Param("sincePublishTime") LocalDateTime sincePublishTime,
            @Param("prioritizeUnread") boolean prioritizeUnread
    );

    /**
     * 个人收件箱增量游标同步查询（按 {@code (publish_time ASC, id ASC)} 升序返回完整最新回执状态，包含已隐藏项供客户端校准）。
     *
     * @param page             限制条数的分页对象（{@code searchCount=false}）
     * @param tenantId         登录人归属租户主键
     * @param userId           登录人用户主键
     * @param userCreateTime   登录人账号创建时间（全员公告时间下界，可空）
     * @param sincePublishTime 发布时间游标（可空）
     * @param afterNoticeId    同发布时间秒内的通知主键游标（仅与 {@code sincePublishTime} 联用，可空）
     * @return 增量同步通知批次
     */
    @Select("""
            <script>
            SELECT n.id AS id,
                   n.notice_type AS noticeType,
                   n.level AS level,
                   n.title AS title,
                   n.target_type AS targetType,
                   n.biz_url AS bizUrl,
                   n.publish_time AS publishTime,
                   COALESCE(r.is_read, 0) AS isRead,
                   r.read_time AS readTime,
                   COALESCE(r.is_hidden, 0) AS isHidden
            FROM ext_notice n
            LEFT JOIN ext_notice_receipt r
              ON r.tenant_id = n.tenant_id
             AND r.notice_id = n.id
             AND r.user_id = #{userId}
            WHERE n.tenant_id = #{tenantId}
              AND n.deleted = 0
              AND n.status = 'PUBLISHED'
              AND (
                   (n.target_type = 'ALL'
                    <if test="userCreateTime != null">
                      AND n.publish_time &gt;= #{userCreateTime}
                    </if>
                   )
                OR (n.target_type &lt;&gt; 'ALL' AND r.id IS NOT NULL)
              )
              <if test="sincePublishTime != null and afterNoticeId != null">
                AND (
                     n.publish_time &gt; #{sincePublishTime}
                  OR (n.publish_time = #{sincePublishTime} AND n.id &gt; #{afterNoticeId})
                )
              </if>
              <if test="sincePublishTime != null and afterNoticeId == null">
                AND n.publish_time &gt;= #{sincePublishTime}
              </if>
            ORDER BY n.publish_time ASC, n.id ASC
            </script>
            """)
    Page<NoticeInboxVO> selectInboxSyncBatch(
            Page<NoticeInboxVO> page,
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("userCreateTime") LocalDateTime userCreateTime,
            @Param("sincePublishTime") LocalDateTime sincePublishTime,
            @Param("afterNoticeId") Long afterNoticeId
    );

    /**
     * 统计登录人当前归属租户下未读可见通知总数（兼容全员零扇出与个人隐藏过滤）。
     *
     * @param tenantId       登录人归属租户主键
     * @param userId         登录人用户主键
     * @param userCreateTime 登录人账号创建时间（可空）
     * @return 未读计数
     */
    @Select("""
            <script>
            SELECT COUNT(1)
            FROM ext_notice n
            LEFT JOIN ext_notice_receipt r
              ON r.tenant_id = n.tenant_id
             AND r.notice_id = n.id
             AND r.user_id = #{userId}
            WHERE n.tenant_id = #{tenantId}
              AND n.deleted = 0
              AND n.status = 'PUBLISHED'
              AND COALESCE(r.is_hidden, 0) = 0
              AND COALESCE(r.is_read, 0) = 0
              AND (
                   (n.target_type = 'ALL'
                    <if test="userCreateTime != null">
                      AND n.publish_time &gt;= #{userCreateTime}
                    </if>
                   )
                OR (n.target_type &lt;&gt; 'ALL' AND r.id IS NOT NULL)
              )
            </script>
            """)
    long countInboxUnread(
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("userCreateTime") LocalDateTime userCreateTime
    );

    /**
     * 查询登录人当前处于可见未隐藏状态的全部已有未读回执主键列表（供两步法全部已读第一步使用）。
     *
     * @param tenantId 登录人归属租户主键
     * @param userId   登录人用户主键
     * @return 待置为已读的回执主键列表
     */
    @Select("""
            SELECT r.id
            FROM ext_notice_receipt r
            INNER JOIN ext_notice n
               ON n.id = r.notice_id
              AND n.tenant_id = r.tenant_id
            WHERE r.tenant_id = #{tenantId}
              AND r.user_id = #{userId}
              AND r.is_hidden = 0
              AND r.is_read = 0
              AND n.deleted = 0
              AND n.status = 'PUBLISHED'
            """)
    List<Long> selectVisibleUnreadReceiptIds(
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId
    );

    /**
     * 查询尚未落库个人回执的有效全员已发布公告主键列表（供两步法全部已读第二步补插使用）。
     *
     * @param tenantId       登录人归属租户主键
     * @param userId         登录人用户主键
     * @param userCreateTime 登录人账号创建时间（可空）
     * @return 缺失回执的全员公告主键列表
     */
    @Select("""
            <script>
            SELECT n.id
            FROM ext_notice n
            LEFT JOIN ext_notice_receipt r
              ON r.tenant_id = n.tenant_id
             AND r.notice_id = n.id
             AND r.user_id = #{userId}
            WHERE n.tenant_id = #{tenantId}
              AND n.deleted = 0
              AND n.status = 'PUBLISHED'
              AND n.target_type = 'ALL'
              <if test="userCreateTime != null">
                AND n.publish_time &gt;= #{userCreateTime}
              </if>
              AND r.id IS NULL
            </script>
            """)
    List<Long> selectMissingAllNoticeIdsForReadAll(
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("userCreateTime") LocalDateTime userCreateTime
    );
}
