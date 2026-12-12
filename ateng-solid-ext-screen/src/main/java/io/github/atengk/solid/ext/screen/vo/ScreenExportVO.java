package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 脱敏可移植的大屏 JSON 导出视图（不含内部主键、租户标识或分享令牌）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenExportVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 导出格式规范标识
     */
    private String format = "ateng-solid-screen";

    /**
     * 画布 Schema 版本号
     */
    private Integer schemaVersion = 1;

    /**
     * 大屏名称
     */
    private String screenName;

    /**
     * 大屏编码
     */
    private String screenCode;

    /**
     * 大屏业务说明
     */
    private String description;

    /**
     * 导出时间戳（ISO-8601）
     */
    private String exportedAt;

    /**
     * 脱敏画布结构载体
     */
    private ScreenSchema schema;
}
