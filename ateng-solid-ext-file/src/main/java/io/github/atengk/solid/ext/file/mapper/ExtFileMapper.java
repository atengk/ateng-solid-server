package io.github.atengk.solid.ext.file.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.file.entity.ExtFile;

/**
 * 不可变附件台账持久层 Mapper（仅在 {@code ateng.solid.ext.file.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public interface ExtFileMapper extends AtengBaseMapper<ExtFile> {
}
