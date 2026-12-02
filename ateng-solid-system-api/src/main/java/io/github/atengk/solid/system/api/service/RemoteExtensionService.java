package io.github.atengk.solid.system.api.service;

import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;

import java.util.List;

/**
 * 可插拔扩展能力元数据与租户套餐授权裁决跨模块远程服务契约。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public interface RemoteExtensionService {

    /**
     * 查询系统服务侧当前已装配并启用的全部扩展描述符集合。
     *
     * @return 已启用扩展元数据列表；无启用扩展时保底返回空集合
     */
    List<ExtensionDescriptorDTO> listSystemExtensions();

    /**
     * 根据登录人归属租户绑定的有效租户套餐菜单权限，裁决候选扩展标识集合中允许访问的子集。
     *
     * @param ownerTenantId         登录人归属租户主键，不可为 {@code null}
     * @param candidateExtensionIds 候选受套餐管控的扩展标识集合
     * @return 获准访问的扩展标识列表；未匹配或入参为空时保底返回空集合
     */
    List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds);
}
