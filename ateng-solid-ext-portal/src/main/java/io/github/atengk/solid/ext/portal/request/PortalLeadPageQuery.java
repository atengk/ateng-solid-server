package io.github.atengk.solid.ext.portal.request;

import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 门户管理端商机留资分页列表与 Fesod 导出统一筛选查询参数（支持明文完整手机号/邮箱经确定性加密精确检索）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalLeadPageQuery {

    /**
     * 跟进状态筛选（{@code NEW}/{@code FOLLOWING}/{@code CONVERTED}/{@code INVALID}）
     */
    private String status;

    /**
     * 咨询类型筛选（{@code DEMO}/{@code LICENSE}/{@code CUSTOM}/{@code OTHER}）
     */
    private String leadType;

    /**
     * 指派跟进人用户主键筛选
     */
    private Long assigneeUserId;

    /**
     * 联系人姓名或企业名称模糊检索关键词
     */
    private String keyword;

    /**
     * 完整明文联系电话（服务端自动转确定性密文精确匹配）
     */
    private String phone;

    /**
     * 完整明文企业邮箱（服务端自动转小写并转确定性密文精确匹配）
     */
    private String email;

    /**
     * 提交开始时间
     */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime createTimeStart;

    /**
     * 提交截止时间
     */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime createTimeEnd;

    /**
     * 当前页码（默认 1）
     */
    private long current = 1L;

    /**
     * 每页条数（默认 10，上限 100）
     */
    private long size = 10L;
}
