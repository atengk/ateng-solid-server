package io.github.atengk.solid.ext.member.storage.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 后台会员分页查询参数（手机号采用确定性密文精确等值匹配）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MemberUserPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会员编号精确或前缀匹配
     */
    @Size(max = 64, message = "会员编号长度不能超过 64")
    private String memberNo;

    /**
     * 完整 11 位手机号（确定性加密仅支持精确等值匹配）
     */
    @Size(max = 20, message = "手机号长度不能超过 20")
    private String phone;

    /**
     * 会员昵称模糊匹配
     */
    @Size(max = 64, message = "会员昵称长度不能超过 64")
    private String nickname;

    /**
     * 状态筛选（0正常 1停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 注册渠道筛选（WECHAT_MP / SMS / MOCK）
     */
    @Size(max = 32, message = "注册渠道长度不能超过 32")
    private String registerChannel;

    /**
     * 注册开始时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    /**
     * 注册结束时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;
}
