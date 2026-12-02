package io.github.atengk.solid.auth.service;

import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;

import java.util.List;

/**
 * 认证域可插拔扩展目录提供端口（单体态读取本地描述符并直调本地系统契约，Cloud 态由 {@code @Primary} 实现桥接跨壳聚合）。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public interface ExtensionCatalogProvider {

    /**
     * 指示当前是否运行于 Cloud 微服务拆壳模式。
     *
     * @return Cloud 模式返回 {@code true}，单体模式返回 {@code false}
     */
    boolean isCloudMode();

    /**
     * 查询允许在登录前匿名暴露的扩展描述符列表。
     *
     * @return 登录前扩展描述符列表；无匹配时保底返回空集合
     */
    List<ExtensionDescriptorDTO> listBeforeLoginDescriptors();

    /**
     * 查询当前运行态下已启用的全部扩展描述符列表。
     *
     * @return 已启用扩展描述符列表；无匹配时保底返回空集合
     */
    List<ExtensionDescriptorDTO> listAllDescriptors();

    /**
     * 按登录人归属租户绑定的有效租户套餐裁决受门禁约束扩展的可见子集。
     *
     * @param ownerTenantId         登录人归属租户主键
     * @param candidateExtensionIds 候选受套餐管控的扩展标识集合
     * @return 获准访问的扩展标识列表；无匹配时保底返回空集合
     */
    List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds);
}
