package io.github.atengk.solid.ext.member.storage.vo;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;

/**
 * 后台原生 App 三态版本发布分页与详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Value
@Builder
public class MemberAppVersionVO {

    Long id;
    Long tenantId;
    String platform;
    String versionName;
    Integer versionCode;
    Integer minSupportedCode;
    String updateLog;
    String downloadUrl;
    Integer status;
    LocalDateTime publishTime;
    String remark;
    LocalDateTime createTime;
    LocalDateTime updateTime;
}
