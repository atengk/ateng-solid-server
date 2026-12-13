package io.github.atengk.solid.ext.message.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;

/**
 * 消息模板中心持久层 Mapper（受行级多租户隔离）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public interface ExtMessageTemplateMapper extends BaseMapper<ExtMessageTemplate> {
}
