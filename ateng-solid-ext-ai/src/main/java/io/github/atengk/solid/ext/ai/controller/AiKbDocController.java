package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.request.AiKbChunkPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbChunkUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiKbDocPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbDocUploadCommitRequest;
import io.github.atengk.solid.ext.ai.request.AiKbDocUploadInitRequest;
import io.github.atengk.solid.ext.ai.request.AiKbManualDocCreateRequest;
import io.github.atengk.solid.ext.ai.service.AiKbDocService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiKbChunkVO;
import io.github.atengk.solid.ext.ai.vo.AiKbDocVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadInitVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadPartVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 知识库文档三模自适应上传、手工 FAQ 录入、失败重试与单切片在线微调控制器（路由前缀：{@code /admin/ext/ai/kbs}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/kbs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiKbDocController {

    private final AiKbDocService docService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 初始化知识库文档三模自适应上传会话（上限 20MB，支持 PDF/DOCX/XLSX/TXT/MD）。
     *
     * @param kbId    目标知识库主键
     * @param request 初始化参数
     * @return 上传会话令牌及调度协议
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @PostMapping("/{kbId:\\d+}/docs/upload-init")
    public Result<AiKbUploadInitVO> initUpload(
            @PathVariable Long kbId,
            @Valid @RequestBody AiKbDocUploadInitRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.initDocUpload(kbId, request, operator));
    }

    /**
     * 接收 {@code SERVER_PROXY} 模式原始二进制流分片上传（单片强制 {@code <= 4MB}，避开全局 Multipart 限制）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     原始 HTTP 请求体（在 controller 边界收口读流）
     * @return 分片上传回执
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @PutMapping(value = "/upload-parts/{uploadToken}/{partNumber:\\d+}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Result<AiKbUploadPartVO> uploadProxyPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) throws IOException {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.uploadProxyPart(
                uploadToken,
                partNumber,
                request.getContentLengthLong(),
                request.getInputStream(),
                operator
        ));
    }

    /**
     * 一步原子消费上传会话：校验 8KB 魔数/Zip 炸弹、库内 SHA-256 排重、正式前缀归档、清理暂存并入队异步摄取。
     *
     * @param kbId    目标知识库主键
     * @param request 提交请求体
     * @return 新建文档记录视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "提交上传知识库文档")
    @PostMapping("/{kbId:\\d+}/docs/upload-commit")
    public Result<AiKbDocVO> commitUpload(
            @PathVariable Long kbId,
            @Valid @RequestBody AiKbDocUploadCommitRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.commitDocUpload(kbId, request, operator));
    }

    /**
     * 直接录入纯文本 / Markdown 手工 FAQ 文档并入库切片。
     *
     * @param kbId    目标知识库主键
     * @param request 手工文本录入参数
     * @return 新建文档记录视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "手工录入知识库文档")
    @PostMapping("/{kbId:\\d+}/docs/manual")
    public Result<AiKbDocVO> createManual(
            @PathVariable Long kbId,
            @Valid @RequestBody AiKbManualDocCreateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.createManualDoc(kbId, request, operator));
    }

    /**
     * 分页查询指定知识库下文档及异步解析进度。
     *
     * @param kbId  知识库主键
     * @param query 分页与过滤参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:kb:list")
    @GetMapping("/{kbId:\\d+}/docs/page")
    public Result<PageResult<AiKbDocVO>> pageDocs(
            @PathVariable Long kbId,
            @Valid AiKbDocPageQuery query
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.pageDocs(kbId, query, operator));
    }

    /**
     * 手动重试摄取失败（{@code FAILED}）的文档任务。
     *
     * @param docId 文档主键
     * @return 重置为待摄取状态的文档视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.OTHER, description = "重试失败知识库文档摄取")
    @PostMapping("/docs/{docId:\\d+}/retry")
    public Result<AiKbDocVO> retryDoc(@PathVariable Long docId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.retryDoc(docId, operator));
    }

    /**
     * 删除知识库文档并回收对应版本切片、Milvus 向量与正式归档源对象。
     *
     * @param docId 文档主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "删除知识库文档")
    @DeleteMapping("/docs/{docId:\\d+}")
    public Result<Void> deleteDoc(@PathVariable Long docId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        docService.deleteDoc(docId, operator);
        return Result.success();
    }

    /**
     * 分页检视指定文档当前激活索引版本下的全部切片明细。
     *
     * @param docId 文档主键
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:kb:list")
    @GetMapping("/docs/{docId:\\d+}/chunks/page")
    public Result<PageResult<AiKbChunkVO>> pageChunks(
            @PathVariable Long docId,
            @Valid AiKbChunkPageQuery query
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.pageChunks(docId, query, operator));
    }

    /**
     * 在线修改单条切片正文或启停状态（正文变动将自动重算嵌入向量并广播缓存驱逐）。
     *
     * @param chunkId 切片主键
     * @param request 更新参数
     * @return 更新后的切片视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "编辑或启停知识切片")
    @PutMapping("/chunks/{chunkId:\\d+}")
    public Result<AiKbChunkVO> updateChunk(
            @PathVariable Long chunkId,
            @Valid @RequestBody AiKbChunkUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docService.updateChunk(chunkId, request, operator));
    }
}
