package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentDownloadResult;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentInitResult;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentItem;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentService;
import io.github.atengk.solid.ext.workflow.request.WorkflowAttachmentCompleteRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowAttachmentInitRequest;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAttachmentDownloadVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAttachmentInitVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAttachmentVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.util.CollectionUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;

/**
 * 审批工作流三模受控附件上传、魔数校落库与防越权短链下载控制器（与 {@code ext-file} 物理零耦合）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/workflow/attachments")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
public class WorkflowAttachmentController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowAttachmentService attachmentService;

    /**
     * 初始化审批附件上传会话（拒绝跨租户观察态、校白名单扩展名与体积并裁决三模直传或代理）。
     *
     * @param request 上传初始化声明参数
     * @return 上传会话令牌与直传或分片代理指令
     */
    @PostMapping("/upload-init")
    public Result<WorkflowAttachmentInitVO> uploadInit(@Valid @RequestBody WorkflowAttachmentInitRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        WorkflowAttachmentInitResult init = attachmentService.initUpload(
                operator.effectiveTenantId(),
                operator.ownerTenantId(),
                operator.userId(),
                request.getFileName(),
                request.getFileSize(),
                request.getContentType()
        );
        List<WorkflowAttachmentInitVO.PartPresignedUrlVO> partVos = CollectionUtils.isEmpty(init.partUrls())
                ? Collections.emptyList()
                : init.partUrls().stream()
                        .map(p -> WorkflowAttachmentInitVO.PartPresignedUrlVO.builder()
                                .partNumber(p.partNumber())
                                .uploadUrl(p.uploadUrl())
                                .headers(p.headers() != null ? p.headers() : Collections.emptyMap())
                                .build())
                        .toList();
        return Result.success(WorkflowAttachmentInitVO.builder()
                .uploadToken(init.uploadToken())
                .uploadMode(init.uploadMode())
                .partSize(init.partSize())
                .totalParts(init.totalParts())
                .uploadUrl(init.uploadUrl())
                .uploadHeaders(init.uploadHeaders() != null ? init.uploadHeaders() : Collections.emptyMap())
                .partUrls(partVos)
                .expireAt(init.expireAt())
                .build());
    }

    /**
     * {@code SERVER_PROXY} 模式原始二进制流分片上传入口（免记录操作日志，严守全局 5MB Multipart 限额）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     原始二进制 HTTP 请求对象
     * @return 空成功响应
     */
    @PutMapping(
            value = "/upload-parts/{uploadToken}/{partNumber:\\d+}",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE
    )
    public Result<Void> uploadPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        long contentLength = request.getContentLengthLong();
        try (InputStream bodyStream = request.getInputStream()) {
            attachmentService.uploadProxyPart(
                    operator.effectiveTenantId(),
                    operator.userId(),
                    uploadToken,
                    partNumber,
                    contentLength,
                    bodyStream
            );
            return Result.success();
        } catch (IOException ex) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "读取二进制分片上传流失败", ex);
        }
    }

    /**
     * 核验前 {@code 8KB} 真实文件头魔数与落盘字节数一致，生成 {@code DRAFT} 附件台账并返回脱敏展示信息。
     *
     * @param request 上传完成声明参数
     * @return 脱敏附件展示视图（绝不暴露内部存储路径）
     */
    @PostMapping("/upload-complete")
    public Result<WorkflowAttachmentVO> uploadComplete(@Valid @RequestBody WorkflowAttachmentCompleteRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        WorkflowAttachmentItem item = attachmentService.completeUpload(
                operator.effectiveTenantId(),
                operator.userId(),
                request.getUploadToken()
        );
        return Result.success(WorkflowAttachmentVO.builder()
                .fileId(item.fileId())
                .fileName(item.fileName())
                .fileSize(item.fileSize())
                .contentType(item.contentType())
                .build());
    }

    /**
     * 核验下载权限（{@code DRAFT} 仅限上传人；{@code BOUND} 核参与身份或监控权及非 {@code HIDDEN}）后现签受控短链。
     *
     * @param fileId 附件台账主键
     * @return 现签 5 分钟受控下载短链响应
     */
    @GetMapping("/{fileId:\\d+}/download-url")
    public Result<WorkflowAttachmentDownloadVO> downloadUrl(@PathVariable Long fileId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        WorkflowAttachmentDownloadResult result = attachmentService.createDownloadUrl(
                operator.effectiveTenantId(),
                operator.userId(),
                operator.canMonitor(),
                fileId
        );
        return Result.success(WorkflowAttachmentDownloadVO.builder()
                .fileId(result.fileId())
                .fileName(result.fileName())
                .contentType(result.contentType())
                .fileSize(result.fileSize())
                .downloadUrl(result.downloadUrl())
                .expireAt(result.expireAt())
                .build());
    }
}
