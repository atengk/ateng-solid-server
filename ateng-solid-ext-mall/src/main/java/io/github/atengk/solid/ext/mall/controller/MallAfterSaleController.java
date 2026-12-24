package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleApplyRequest;
import io.github.atengk.solid.ext.mall.request.MallAfterSalePageQuery;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleReturnLogisticsRequest;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleService;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleVO;
import io.github.atengk.solid.ext.mall.vo.MallMediaUploadVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * C 端会员私有售后凭证与整单售后受保护控制器（路由前缀：{@code /app/mall/after-sales}，零 {@code @Anonymous}、零 {@code @OperateLog}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/app/mall/after-sales")
@SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallAfterSaleController {

    private final MallAfterSaleService afterSaleService;

    /**
     * 上传私有售后凭证图片（独立守卫校验扩展名、魔数与 5MB 上限）。
     *
     * @param file 上传图片分片
     * @return 对象键与 2 小时 inline 预签名地址
     */
    @PostMapping("/evidence/upload")
    public Result<MallMediaUploadVO> uploadEvidence(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "凭证图片不能为空");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "读取凭证图片失败");
        }
        return Result.success(afterSaleService.uploadEvidence(
                currentTenantId(),
                currentMemberId(),
                content,
                file.getOriginalFilename(),
                file.getContentType()
        ));
    }

    /**
     * 提交整单售后申请。
     *
     * @param request 申请参数
     * @return 售后详情视图
     */
    @PostMapping
    public Result<MallAfterSaleVO> apply(@Valid @RequestBody MallAfterSaleApplyRequest request) {
        return Result.success(afterSaleService.applyAfterSale(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 分页查询当前会员本人售后单列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @GetMapping("/page")
    public Result<PageResult<MallAfterSaleVO>> page(@Valid MallAfterSalePageQuery query) {
        return Result.success(afterSaleService.pageMemberAfterSales(currentTenantId(), currentMemberId(), query));
    }

    /**
     * 查询本人售后单详情（含 2 小时 inline 预签名私有凭证）。
     *
     * @param afterSaleNo 售后单号
     * @return 售后详情视图
     */
    @GetMapping("/{afterSaleNo}")
    public Result<MallAfterSaleVO> detail(@PathVariable String afterSaleNo) {
        return Result.success(afterSaleService.getMemberAfterSaleDetail(currentTenantId(), currentMemberId(), afterSaleNo));
    }

    /**
     * 回填或更新退货物流单号（仅 {@code RETURN_REFUND && APPROVED} 允许）。
     *
     * @param afterSaleNo 售后单号
     * @param request     物流参数
     * @return 更新后详情视图
     */
    @PostMapping("/{afterSaleNo}/return-logistics")
    public Result<MallAfterSaleVO> submitReturnLogistics(
            @PathVariable String afterSaleNo,
            @Valid @RequestBody MallAfterSaleReturnLogisticsRequest request
    ) {
        return Result.success(afterSaleService.submitReturnLogistics(
                currentTenantId(), currentMemberId(), afterSaleNo, request
        ));
    }

    /**
     * 退款发起前主动撤销售后申请并复位主单 {@code after_sale_status = NONE}。
     *
     * @param afterSaleNo 售后单号
     * @return 更新后详情视图
     */
    @PostMapping("/{afterSaleNo}/cancel")
    public Result<MallAfterSaleVO> cancel(@PathVariable String afterSaleNo) {
        return Result.success(afterSaleService.cancelAfterSale(currentTenantId(), currentMemberId(), afterSaleNo));
    }

    private static long currentMemberId() {
        return LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
    }

    private static long currentTenantId() {
        String tenantId = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
        return StringUtils.hasText(tenantId) ? Long.parseLong(tenantId.trim()) : SolidConstants.PLATFORM_TENANT_ID;
    }
}
