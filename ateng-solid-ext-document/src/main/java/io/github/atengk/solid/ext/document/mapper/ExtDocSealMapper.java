package io.github.atengk.solid.ext.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.document.entity.ExtDocSeal;
import org.apache.ibatis.annotations.Mapper;

/**
 * 双域视觉印章素材表 {@code ext_doc_seal} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtDocSealMapper extends BaseMapper<ExtDocSeal> {
}
