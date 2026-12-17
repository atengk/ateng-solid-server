package io.github.atengk.solid.ext.i18n.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 多语言词条表 {@code ext_i18n_message} 数据访问接口（继承 {@link AtengBaseMapper} 以支持真批量与物理删除操作）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface ExtI18nMessageMapper extends AtengBaseMapper<ExtI18nMessage> {

    /**
     * 查询所有持有有效启用覆写或自建词条的非平台租户主键列表（用于启动预热与手动刷新缓存）。
     *
     * @return 去重升序的活跃租户 ID 列表
     */
    @Select("SELECT DISTINCT tenant_id FROM ext_i18n_message WHERE status = 0 AND tenant_id > 0 ORDER BY tenant_id")
    List<Long> selectDistinctActiveTenantIds();
}
