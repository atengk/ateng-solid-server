package io.github.atengk.solid.ext.workflow.api.properties;

import io.github.atengk.solid.ext.workflow.api.enums.WorkflowAttachmentUploadMode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 轻量审批工作流扩展（{@code ext-workflow}）强类型配置属性。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.workflow")
public class SolidExtWorkflowProperties {

    /**
     * 默认单个流程定义最大节点数量上限
     */
    public static final int DEFAULT_MAX_NODES_PER_GRAPH = 100;

    /**
     * 默认流程定义 JSON 总字节上限（512KB）
     */
    public static final int DEFAULT_MAX_DEFINITION_JSON_BYTES = 524_288;

    /**
     * 默认汇报线选人解析深度上限
     */
    public static final int DEFAULT_MAX_REPORT_LINE_DEPTH = 5;

    /**
     * 系统允许汇报线解析的硬上界
     */
    public static final int HARD_MAX_REPORT_LINE_DEPTH = 10;

    /**
     * 是否启用审批工作流扩展（默认关闭，对应环境变量 SOLID_EXT_WORKFLOW_ENABLED）
     */
    private boolean enabled = false;

    /**
     * 单个流程定义图允许的最大节点数量（默认 100）
     */
    private int maxNodesPerGraph = DEFAULT_MAX_NODES_PER_GRAPH;

    /**
     * graph + formSchema + fieldPermissions + policy 序列化后的 JSON 总字节上限（默认 512KB）
     */
    private int maxDefinitionJsonBytes = DEFAULT_MAX_DEFINITION_JSON_BYTES;

    /**
     * 连续汇报线选人最大解析层级上限（范围 1 ~ 10，默认 5）
     */
    private int maxReportLineDepth = DEFAULT_MAX_REPORT_LINE_DEPTH;

    /**
     * 审批附件子系统安全与生命周期配置
     */
    private AttachmentProperties attachment = new AttachmentProperties();

    /**
     * 审批流转事件与消息通知联动配置
     */
    private NotifyProperties notify = new NotifyProperties();

    /**
     * 计算受上界与下界夹逼后的有效最大节点数上限。
     *
     * @return 有效节点数上限（最小 1）
     */
    public int resolveEffectiveMaxNodesPerGraph() {
        return Math.max(1, maxNodesPerGraph);
    }

    /**
     * 计算受下界保护后的有效定义 JSON 字节上限。
     *
     * @return 有效定义 JSON 字节上限（最小 4096）
     */
    public int resolveEffectiveMaxDefinitionJsonBytes() {
        return Math.max(4096, maxDefinitionJsonBytes);
    }

    /**
     * 计算限制在 {@code [1, 10]} 区间内的有效汇报线解析深度上限。
     *
     * @return 有效汇报线深度上限
     */
    public int resolveEffectiveMaxReportLineDepth() {
        if (maxReportLineDepth < 1) {
            return 1;
        }
        return Math.min(maxReportLineDepth, HARD_MAX_REPORT_LINE_DEPTH);
    }

    /**
     * 审批附件配置属性。
     */
    @Data
    public static class AttachmentProperties {

        private static final long MIN_FILE_SIZE_BYTES = DataSize.ofMegabytes(1).toBytes();
        private static final long MAX_FILE_SIZE_BYTES = DataSize.ofMegabytes(100).toBytes();
        private static final long MIN_PART_SIZE_BYTES = DataSize.ofMegabytes(1).toBytes();
        private static final long MAX_S3_PART_SIZE_BYTES = DataSize.ofMegabytes(8).toBytes();
        private static final long MAX_PROXY_PART_SIZE_BYTES = DataSize.ofMegabytes(5).toBytes();

        /**
         * 附件上传模式（AUTO 或 SERVER_PROXY）
         */
        private WorkflowAttachmentUploadMode uploadMode = WorkflowAttachmentUploadMode.AUTO;

        /**
         * 单个审批附件体积上限（允许范围 1MB ~ 100MB，默认 20MB）
         */
        private DataSize maxFileSize = DataSize.ofMegabytes(20);

        /**
         * 上传分片大小（默认 5MB；服务端代理态自动夹逼至 core 5MB 限制内）
         */
        private DataSize partSize = DataSize.ofMegabytes(5);

        /**
         * 附件上传票据有效时长（默认 1 小时）
         */
        private Duration uploadSessionTtl = Duration.ofHours(1);

        /**
         * 现签下载短链 TTL（默认 5 分钟）
         */
        private Duration downloadUrlTtl = Duration.ofMinutes(5);

        /**
         * 未绑定实例（DRAFT）孤儿附件保留时长（默认 24 小时）
         */
        private Duration draftRetention = Duration.ofHours(24);

        /**
         * 每日低峰清理过期 DRAFT 附件 Cron 表达式（默认每日 03:55）
         */
        private String cleanupCron = "0 55 3 * * ?";

        /**
         * 审批附件白名单小写扩展名列表（严禁 html/svg/js/exe/sh 等可执行脚本格式）
         */
        private List<String> allowedExtensions = new ArrayList<>(List.of(
                "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
                "txt", "csv", "png", "jpg", "jpeg", "webp", "zip"
        ));

        /**
         * 返回限制在 [1MB, 100MB] 范围内的有效单文件字节上限。
         *
         * @return 有效单文件字节上限
         */
        public long resolveEffectiveMaxFileSizeBytes() {
            long raw = maxFileSize != null ? maxFileSize.toBytes() : DataSize.ofMegabytes(20).toBytes();
            return Math.max(MIN_FILE_SIZE_BYTES, Math.min(raw, MAX_FILE_SIZE_BYTES));
        }

        /**
         * 返回分片字节大小（S3 分片范围 [5MB, 8MB]；SERVER_PROXY 分片不超过 core 5MB 限制）。
         *
         * @param proxyMode 是否处于服务端二进制代理模式
         * @return 有效分片字节数
         */
        public long resolveEffectivePartSizeBytes(boolean proxyMode) {
            long raw = partSize != null ? partSize.toBytes() : DataSize.ofMegabytes(5).toBytes();
            long bounded = Math.max(MIN_PART_SIZE_BYTES, Math.min(raw, MAX_S3_PART_SIZE_BYTES));
            return proxyMode ? Math.min(bounded, MAX_PROXY_PART_SIZE_BYTES) : Math.max(bounded, DataSize.ofMegabytes(5).toBytes());
        }
    }

    /**
     * 审批流转通知联动配置属性。
     */
    @Data
    public static class NotifyProperties {

        /**
         * 是否通过公共 NoticeSendService 发送待办、抄送、退回与终态站内信
         */
        private boolean noticeEnabled = true;

        /**
         * 外部消息中心模板编码配置（显式配置非空时才触发外部消息中心推送）
         */
        private MessageTemplateCodes messageTemplateCodes = new MessageTemplateCodes();
    }

    /**
     * 外部消息中心模板编码映射（Opt-in 模式，默认全部为空）。
     */
    @Data
    public static class MessageTemplateCodes {

        /**
         * 待办任务生成模板编码
         */
        private String taskCreated;

        /**
         * 抄送通知模板编码
         */
        private String ccCreated;

        /**
         * 退回修改通知模板编码
         */
        private String returned;

        /**
         * 流程审批完结通知模板编码
         */
        private String processCompleted;
    }
}
