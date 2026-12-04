package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 服务端代理分片上传回执视图对象。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadPartVO {

    /**
     * 上传会话令牌
     */
    private String uploadToken;

    /**
     * 1-based 分片序号
     */
    private Integer partNumber;

    /**
     * 本分片写入字节大小
     */
    private Long partSize;
}
