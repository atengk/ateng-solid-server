package io.github.atengk.solid.ext.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文档生成与治理只读不可篡改台账表 {@code ext_doc_record} 数据访问接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Mapper
public interface ExtDocRecordMapper extends BaseMapper<ExtDocRecord> {
}
