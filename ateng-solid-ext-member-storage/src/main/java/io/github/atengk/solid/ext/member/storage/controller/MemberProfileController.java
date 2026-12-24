package io.github.atengk.solid.ext.member.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.member.storage.request.MemberBindPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberBindWxPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberProfileUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberProfileService;
import io.github.atengk.solid.ext.member.storage.vo.MemberAvatarUploadVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberProfileVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * C 端会员个人中心受保护控制器（路由前缀：{@code /app/member}），
 * 强制校验 {@code satoken-app} 会话登录态，严禁标注 {@code @Anonymous}。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RestController
@RequestMapping("/app/member")
@SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
public class MemberProfileController {

    private final MemberProfileService memberProfileService;

    /**
     * 获取当前登录会员脱敏个人资料。
     *
     * @return 个人资料视图（不含明文手机号）
     */
    @GetMapping("/profile")
    public Result<MemberProfileVO> getProfile() {
        return Result.success(memberProfileService.getProfile(currentTenantId(), currentMemberId()));
    }

    /**
     * 更新当前登录会员昵称、性别或合法头像地址。
     *
     * @param request 资料更新请求
     * @return 更新后的个人资料视图
     */
    @PutMapping("/profile")
    public Result<MemberProfileVO> updateProfile(@Valid @RequestBody MemberProfileUpdateRequest request) {
        return Result.success(memberProfileService.updateProfile(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 上传当前登录会员头像图片（独立守卫校验扩展名、魔数与大小上限）。
     *
     * @param file 头像文件分片
     * @return 对象键与 2 小时预签名访问直链
     */
    @PostMapping("/avatar")
    public Result<MemberAvatarUploadVO> uploadAvatar(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "头像文件不能为空");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "读取上传头像内容失败");
        }
        return Result.success(memberProfileService.uploadAvatar(
                currentTenantId(),
                currentMemberId(),
                content,
                file.getOriginalFilename(),
                file.getContentType()
        ));
    }

    /**
     * 使用微信手机号快速验证凭证自助绑定或更换手机号（拒绝冲突合并）。
     *
     * @param request     微信绑定请求
     * @param headerAppId 可选请求头 {@code X-Mp-App-Id}
     * @return 更新后的个人资料视图
     */
    @PostMapping("/bind-wx-phone")
    public Result<MemberProfileVO> bindWxPhone(
            @Valid @RequestBody MemberBindWxPhoneRequest request,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId
    ) {
        return Result.success(memberProfileService.bindWxPhone(currentTenantId(), currentMemberId(), request, headerAppId));
    }

    /**
     * 使用 {@code BIND_PHONE} 场景短信验证码自助绑定或更换手机号（拒绝冲突合并）。
     *
     * @param request 短信绑号请求
     * @return 更新后的个人资料视图
     */
    @PostMapping("/bind-phone")
    public Result<MemberProfileVO> bindPhone(@Valid @RequestBody MemberBindPhoneRequest request) {
        return Result.success(memberProfileService.bindPhone(currentTenantId(), currentMemberId(), request));
    }

    private static Long currentMemberId() {
        return LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
    }

    private static Long currentTenantId() {
        String tenantId = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
        if (!StringUtils.hasText(tenantId)) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        return Long.valueOf(tenantId.trim());
    }
}
