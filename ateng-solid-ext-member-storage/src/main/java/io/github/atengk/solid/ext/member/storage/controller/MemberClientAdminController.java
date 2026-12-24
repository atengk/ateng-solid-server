package io.github.atengk.solid.ext.member.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.member.storage.request.MemberClientCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberClientQrCodeRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberClientAdminService;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientProbeVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台 C 端终端应用配置管理控制器（路由前缀：{@code /admin/ext/member/clients}，共 9 个运营端点）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RestController
@RequestMapping("/admin/ext/member/clients")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
public class MemberClientAdminController {

    private final MemberClientAdminService clientAdminService;

    /**
     * 分页查询终端应用列表（仅返回脱敏掩码）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:member:client:list")
    @GetMapping("/page")
    public Result<PageResult<MemberClientVO>> page(@Valid MemberClientPageQuery query) {
        return Result.success(clientAdminService.pageClients(query));
    }

    /**
     * 查询终端应用详情（不含明文密钥）。
     *
     * @param id 应用主键
     * @return 脱敏应用视图
     */
    @SaCheckPermission("ext:member:client:list")
    @GetMapping("/{id:\\d+}")
    public Result<MemberClientVO> detail(@PathVariable Long id) {
        return Result.success(clientAdminService.getClientDetail(id));
    }

    /**
     * 新增终端应用配置。
     *
     * @param request 新增参数
     * @return 创建后脱敏视图
     */
    @SaCheckPermission("ext:member:client:create")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.INSERT, description = "新增终端应用")
    @PostMapping
    public Result<MemberClientVO> create(@Valid @RequestBody MemberClientCreateRequest request) {
        return Result.success(clientAdminService.createClient(request));
    }

    /**
     * 编辑终端应用配置（锁定渠道与 AppID 不可变，密钥留空保留原密文）。
     *
     * @param id      应用主键
     * @param request 编辑参数
     * @return 更新后脱敏视图
     */
    @SaCheckPermission("ext:member:client:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "编辑终端应用")
    @PutMapping("/{id:\\d+}")
    public Result<MemberClientVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MemberClientUpdateRequest request
    ) {
        return Result.success(clientAdminService.updateClient(id, request));
    }

    /**
     * 逻辑删除未绑定会员身份的终端应用。
     *
     * @param id 应用主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:member:client:delete")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.DELETE, description = "删除终端应用")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        clientAdminService.deleteClient(id);
        return Result.success();
    }

    /**
     * 切换终端应用启停状态并广播集群热驱逐。
     *
     * @param id      应用主键
     * @param request 状态参数
     * @return 更新后视图
     */
    @SaCheckPermission("ext:member:client:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "切换终端应用启停状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MemberClientVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MemberStatusUpdateRequest request
    ) {
        return Result.success(clientAdminService.updateClientStatus(id, request));
    }

    /**
     * 设为当前租户同渠道默认应用。
     *
     * @param id 应用主键
     * @return 更新后视图
     */
    @SaCheckPermission("ext:member:client:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "设置默认终端应用")
    @PutMapping("/{id:\\d+}/default")
    public Result<MemberClientVO> setDefault(@PathVariable Long id) {
        return Result.success(clientAdminService.setDefaultClient(id));
    }

    /**
     * 强制刷新微信令牌执行连通性探活。
     *
     * @param id 应用主键
     * @return 脱敏探活结果
     */
    @SaCheckPermission("ext:member:client:probe")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.OTHER, description = "探测终端应用连通性")
    @PostMapping("/{id:\\d+}/probe")
    public Result<MemberClientProbeVO> probe(@PathVariable Long id) {
        return Result.success(clientAdminService.probeClient(id));
    }

    /**
     * 实时生成不落库微信小程序码 PNG 字节流（失败由全局异常处理返回 JSON {@code Result}）。
     *
     * @param id      应用主键
     * @param request 小程序码参数
     * @return {@code image/png} 二进制响应
     */
    @SaCheckPermission("ext:member:client:qrcode")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.OTHER, description = "生成微信小程序码")
    @PostMapping(value = "/{id:\\d+}/qrcode", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qrcode(
            @PathVariable Long id,
            @Valid @RequestBody MemberClientQrCodeRequest request
    ) {
        byte[] pngBytes = clientAdminService.generateQrCode(id, request);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(pngBytes);
    }
}
