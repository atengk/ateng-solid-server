package io.github.atengk.solid.ext.file.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 文件与附件分页检索查询请求。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class FilePageQueryRequest extends PageQuery {

    /**
     * 原始文件名关键字（模糊匹配）
     */
    @Size(max = 128, message = "文件名关键字长度不能超过 128 个字符")
    private String originalName;

    /**
     * 访问级别筛选（PRIVATE / PUBLIC）
     */
    @Size(max = 16, message = "访问级别长度不能超过 16 个字符")
    private String accessLevel;

    /**
     * 文件分类筛选（IMAGE / DOCUMENT / TEXT / ARCHIVE / OTHER）
     */
    @Size(max = 32, message = "文件分类长度不能超过 32 个字符")
    private String fileCategory;

    /**
     * 业务类型筛选（模糊匹配）
     */
    @Size(max = 64, message = "业务类型关键字长度不能超过 64 个字符")
    private String bizType;

    /**
     * 业务空间域筛选（LEDGER=后台台账，PERSONAL_DROP=个人快传）
     */
    @Size(max = 32, message = "业务空间域长度不能超过 32 个字符")
    private String bizScope;

    /**
     * 上传人账号关键字（模糊匹配）
     */
    @Size(max = 64, message = "上传人关键字长度不能超过 64 个字符")
    private String uploadUserName;

    /**
     * 上传起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 上传截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
