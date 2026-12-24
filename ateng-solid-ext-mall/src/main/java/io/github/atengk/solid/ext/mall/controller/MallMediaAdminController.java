package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallMediaUploadVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 后台商城公开运营素材上传控制器（路由前缀：{@code /admin/ext/mall/media}，独立于 {@code ext-file}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/media")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallMediaAdminController {

    private final MallMediaStorageHelper mediaStorageHelper;
    private final MallTenantGuardSupport tenantGuardSupport;

    /**
     * 上传轮播、分类、商品或 SKU 公开运营素材（仅允许白名单扩展名与目录，启用严格二进制魔数校验）。
     *
     * @param file   上传图片文件
     * @param folder 目标目录白名单（{@code banner}/{@code category}/{@code product}/{@code sku}）
     * @return 持久化对象键与当前可预览地址
     */
    @SaCheckPermission(
            value = {
                    "ext:mall:product:create",
                    "ext:mall:product:update",
                    "ext:mall:banner:create",
                    "ext:mall:banner:update",
                    "ext:mall:category:create",
                    "ext:mall:category:update"
            },
            mode = SaMode.OR
    )
    @OperateLog(module = "商城管理", type = OperateTypeEnum.INSERT, description = "上传商城公开运营素材")
    @PostMapping("/upload")
    public Result<MallMediaUploadVO> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("folder") String folder
    ) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "图片文件不能为空");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "读取上传图片内容失败");
        }
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        MallMediaUploadVO uploaded = mediaStorageHelper.uploadPublicMedia(
                tenantId,
                folder,
                content,
                file.getOriginalFilename(),
                file.getContentType()
        );
        return Result.success(uploaded);
    }
}
