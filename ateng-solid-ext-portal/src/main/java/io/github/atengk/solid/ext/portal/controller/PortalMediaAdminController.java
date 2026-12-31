package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.vo.PortalMediaUploadVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 门户公开图片安全上传控制器（路由前缀：{@code /admin/ext/portal/media}，上限 5MB，永久封禁裸 SVG）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal/media")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalMediaAdminController {

    private final PortalAdminAccessSupport accessSupport;
    private final PortalMediaStorageHelper mediaStorageHelper;

    /**
     * 上传门户公开栅格图片（仅允许 {@code jpg/jpeg/png/webp/gif/ico}，严格魔数校验且禁传裸 {@code .svg}）。
     *
     * @param file   上传图片文件
     * @param folder 目标子目录（默认 {@code entry}，白名单 {@code site/block/entry/doc/download}）
     * @return 相对对象键与实时预览地址
     */
    @SaCheckPermission(value = {
            "ext:portal:site:update",
            "ext:portal:block:create",
            "ext:portal:block:update",
            "ext:portal:entry:create",
            "ext:portal:entry:update",
            "ext:portal:doc:create",
            "ext:portal:doc:update",
            "ext:portal:download:create",
            "ext:portal:download:update"
    }, mode = SaMode.OR)
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "上传门户公开图片")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<PortalMediaUploadVO> uploadImage(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "folder", defaultValue = "entry") String folder
    ) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传图片不能为空");
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "读取上传图片失败", ex);
        }
        return Result.success(mediaStorageHelper.uploadPublicImage(
                tenantId,
                folder,
                bytes,
                file.getOriginalFilename(),
                file.getContentType()
        ));
    }
}
