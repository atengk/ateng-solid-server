package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.request.PayReconcileBatchPageQuery;
import io.github.atengk.solid.ext.pay.request.PayReconcileDiffHandleRequest;
import io.github.atengk.solid.ext.pay.request.PayReconcileDiffPageQuery;
import io.github.atengk.solid.ext.pay.request.PayReconcileTriggerRequest;
import io.github.atengk.solid.ext.pay.service.PayReconcileService;
import io.github.atengk.solid.ext.pay.vo.PayReconcileBatchVO;
import io.github.atengk.solid.ext.pay.vo.PayReconcileDiffVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

/**
 * 支付日终三源对账批次与差异补账/核销管理控制器（路由前缀：{@code /admin/ext/pay/reconcile}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/reconcile")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayReconcileController {

    private final PayReconcileService reconcileService;

    /**
     * 分页查询对账批次列表。
     *
     * @param query 分页筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:reconcile:query")
    @GetMapping("/batches/page")
    public Result<PageResult<PayReconcileBatchVO>> pageBatches(@Valid PayReconcileBatchPageQuery query) {
        return Result.success(reconcileService.pageBatches(query));
    }

    /**
     * 手动触发指定商户与日期的渠道下载或模拟生成对账。
     *
     * @param request 触发参数
     * @return 新建批次视图
     */
    @SaCheckPermission("ext:pay:reconcile:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.INSERT, description = "触发支付日终对账")
    @PostMapping("/batches/trigger")
    public Result<PayReconcileBatchVO> trigger(@Valid @RequestBody PayReconcileTriggerRequest request) {
        return Result.success(reconcileService.triggerReconcile(request));
    }

    /**
     * 上传本地 CSV / ZIP / GZIP 离线对账单文件并执行流式核对（上限 20MB）。
     *
     * @param merchantId 目标商户主键
     * @param billDate   对账日期 {@code yyyy-MM-dd}
     * @param billType   账单类型（ALL / SUCCESS / REFUND）
     * @param file       离线对账单文件
     * @return 新建批次视图
     */
    @SaCheckPermission("ext:pay:reconcile:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.INSERT, description = "上传离线对账单执行对账")
    @PostMapping(value = "/batches/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<PayReconcileBatchVO> upload(
            @RequestParam Long merchantId,
            @RequestParam String billDate,
            @RequestParam(required = false, defaultValue = "ALL") String billType,
            @RequestPart("file") MultipartFile file
    ) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID, "请上传非空对账单文件");
        }
        try (InputStream in = file.getInputStream()) {
            return Result.success(reconcileService.uploadAndReconcile(
                    merchantId, billDate, billType, file.getOriginalFilename(), file.getSize(), in));
        } catch (IOException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                    "读取上传对账单文件失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 分页查询对账差异明细。
     *
     * @param query 筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:reconcile:query")
    @GetMapping("/diffs/page")
    public Result<PageResult<PayReconcileDiffVO>> pageDiffs(@Valid PayReconcileDiffPageQuery query) {
        return Result.success(reconcileService.pageDiffs(query));
    }

    /**
     * 对 {@code STATUS_MISMATCH} 或 {@code REFUND_MISMATCH} 差异发起实时复核自动补账。
     *
     * @param id 差异明细主键
     * @return 更新后的差异视图
     */
    @SaCheckPermission("ext:pay:reconcile:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "对账差异实时复核自动补账")
    @PostMapping("/diffs/{id:\\d+}/sync-fix")
    public Result<PayReconcileDiffVO> syncFix(@PathVariable Long id) {
        return Result.success(reconcileService.syncFixDiff(id));
    }

    /**
     * 人工核销或忽略对账差异（强制备注）。
     *
     * @param id      差异明细主键
     * @param request 处置请求
     * @return 更新后的差异视图
     */
    @SaCheckPermission("ext:pay:reconcile:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "人工核销支付对账差异")
    @PostMapping("/diffs/{id:\\d+}/handle")
    public Result<PayReconcileDiffVO> handle(
            @PathVariable Long id,
            @Valid @RequestBody PayReconcileDiffHandleRequest request
    ) {
        return Result.success(reconcileService.handleDiff(id, request));
    }
}
