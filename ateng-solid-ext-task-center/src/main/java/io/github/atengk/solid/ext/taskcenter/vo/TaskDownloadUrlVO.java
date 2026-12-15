package io.github.atengk.solid.ext.taskcenter.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 异步任务产物短效预签名下载链接视图对象（5 分钟现签强制 {@code Content-Disposition: attachment}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskDownloadUrlVO {

    /**
     * 所属异步任务台账主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    /**
     * 短效预签名直链地址
     */
    private String url;

    /**
     * 清洗后的产物下载文件名
     */
    private String filename;

    /**
     * 产物字节大小
     */
    private Long fileSize;

    /**
     * 链接过期时间（Asia/Shanghai）
     */
    private LocalDateTime expireAt;
}
