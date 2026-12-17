package io.github.atengk.solid.ext.ai.properties;

import io.github.atengk.solid.ext.ai.enums.AiUploadMode;
import io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code ext-ai} AI 知识库与企业助手强类型外部化配置属性（严禁使用 {@code @Value} 与 {@code @RefreshScope}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.ai")
public class SolidExtAiProperties {

    /**
     * 扩展总开关（默认关闭）
     */
    private boolean enabled = false;

    /**
     * 仅 {@code SolidAiService} SPI 按 {@code modelCode} 调用未命中本租户模型时是否允许回落平台共享模型
     */
    private boolean allowPlatformModelFallback = false;

    /**
     * 运维级白名单（域名 / 精确 IP / CIDR），仅命中有权放行内网自部署推理网关；永禁 {@code *} 与云元数据地址
     */
    private List<String> allowedInternalHosts = new ArrayList<>();

    /**
     * 已保存模型连通性探活强限超时
     */
    private Duration modelTestTimeout = Duration.ofSeconds(10);

    /**
     * 无 Redis 环境下模型 / 提示词 / 知识库索引元数据本地回退缓存 TTL（秒）
     */
    private int cacheTtlSeconds = 60;

    /**
     * 向量检索引擎配置
     */
    private VectorStoreProperties vectorStore = new VectorStoreProperties();

    /**
     * 知识库文档三模上传配置
     */
    private UploadProperties upload = new UploadProperties();

    /**
     * 知识库异步摄取与分段配置
     */
    private IngestProperties ingest = new IngestProperties();

    /**
     * 流式对话与上下文预算配置
     */
    private ChatProperties chat = new ChatProperties();

    /**
     * 永久脱敏审计流水配置
     */
    private AuditProperties audit = new AuditProperties();

    /**
     * 向量检索引擎子配置
     */
    @Data
    public static class VectorStoreProperties {

        /**
         * 向量检索引擎模式（db / milvus）
         */
        private AiVectorStoreMode mode = AiVectorStoreMode.DB;

        /**
         * {@code db} 模式单个知识库允许加载进内存检索的最大切片上限（防 OOM）
         */
        private int dbMaxChunksPerKb = 20_000;

        /**
         * {@code db} 模式单节点全局内存向量缓存总切片预算上限（LRU 驱逐）
         */
        private int dbMaxTotalChunks = 100_000;

        /**
         * {@code db} 模式单知识库向量缓存空闲过期时间（秒）
         */
        private int dbCacheTtlSeconds = 600;

        /**
         * {@code milvus} 模式按模型 / 维度与索引版本划分的集合前缀
         */
        private String milvusCollectionPrefix = "ext_ai_kb_";

        /**
         * {@code milvus} 建表时是否将 {@code tenant_id} 建为原生静态 {@code PartitionKey} 字段
         */
        private boolean milvusEnableTenantPartitionKey = true;
    }

    /**
     * 知识库文档上传子配置
     */
    @Data
    public static class UploadProperties {

        /**
         * 知识库文档三模上传裁决策略（AUTO / SERVER_PROXY）
         */
        private AiUploadMode mode = AiUploadMode.AUTO;

        /**
         * 知识库单文件上传上限（默认 20MB）
         */
        private long maxFileBytes = 20_971_520L;

        /**
         * S3 单直传阈值（<= 20MB 走直传或代理）
         */
        private long presignedSingleThreshold = 20_971_520L;

        /**
         * {@code SERVER_PROXY} 二进制分片尺寸（4MB，守住全局 5MB 限制）
         */
        private long partSize = 4_194_304L;

        /**
         * 上传会话令牌 TTL
         */
        private Duration sessionTtl = Duration.ofHours(2);

        /**
         * {@code ext-ai/tmp/} 临时文件孤儿清理 TTL
         */
        private Duration tmpOrphanTtl = Duration.ofHours(24);
    }

    /**
     * 知识库摄取与分块子配置
     */
    @Data
    public static class IngestProperties {

        /**
         * 知识库异步摄取有界线程池核心数
         */
        private int corePoolSize = 2;

        /**
         * 知识库异步摄取有界线程池最大并发数
         */
        private int maxPoolSize = 4;

        /**
         * 摄取队列容量（队列满抛 123xxx 明确繁忙）
         */
        private int queueCapacity = 64;

        /**
         * {@code INDEXING} 状态分布式租约时长（秒，默认 5 分钟）
         */
        private int leaseSeconds = 300;

        /**
         * 超时孤儿扫描周期
         */
        private Duration orphanScanInterval = Duration.ofMinutes(2);

        /**
         * 默认分块长度
         */
        private int defaultChunkSize = 500;

        /**
         * 默认分块重叠长度
         */
        private int defaultChunkOverlap = 80;
    }

    /**
     * 流式对话与上下文预算子配置
     */
    @Data
    public static class ChatProperties {

        /**
         * SSE 流式发射器默认超时（秒，对齐网关 300s 超时）
         */
        private int streamTimeoutSeconds = 300;

        /**
         * 助手默认携带多轮上下文轮数
         */
        private int defaultHistoryTurns = 6;

        /**
         * 单助手允许配置的最大历史轮数硬上限
         */
        private int maxHistoryTurns = 20;

        /**
         * 组装历史上下文硬 Token 预算
         */
        private int maxContextTokens = 16_000;

        /**
         * 持久化 {@code citations_json} 中每条片段摘录截断长度
         */
        private int citationSnippetMaxChars = 300;
    }

    /**
     * 审计与清理子配置
     */
    @Data
    public static class AuditProperties {

        /**
         * {@code ext_ai_audit_log} 脱敏摘要硬截断字符上限
         */
        private int summaryMaxChars = 256;

        /**
         * 审计流水保留天数（<= 0 永久保留）
         */
        private int retentionDays = 90;

        /**
         * 每日低峰审计清理 Cron（凌晨 04:00）
         */
        private String cleanupCron = "0 0 4 * * ?";

        /**
         * 单批清理上限行数
         */
        private int cleanupBatchSize = 1000;
    }
}
