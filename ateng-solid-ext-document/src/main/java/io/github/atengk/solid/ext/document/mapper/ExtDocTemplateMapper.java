package io.github.atengk.solid.ext.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文档模板定义表 {@code ext_doc_template} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtDocTemplateMapper extends BaseMapper<ExtDocTemplate> {
}
