package io.github.atengk.solid.ext.open.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenCallLog;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenCallLogMapper;
import io.github.atengk.solid.ext.open.platform.request.OpenCallLogPageQuery;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformContextSupport;
import io.github.atengk.solid.ext.open.platform.vo.OpenCallLogVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * 开放平台入站 API 调用审计日志异步落库、节流刷新最近调用时间与只读查询服务（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class OpenCallLogService {

    private static final int MAX_ERROR_MSG_LENGTH = 512;
    private static final long LAST_CALL_THROTTLE_MILLIS = 60_000L;
    private static final int MAX_THROTTLE_CACHE_SIZE = 50_000;

    private final ExtOpenCallLogMapper callLogMapper;
    private final ExtOpenAppMapper appMapper;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Executor asyncExecutor;
    private final ConcurrentHashMap<Long, Long> lastCallTouchMap = new ConcurrentHashMap<>();

    public OpenCallLogService(
            ExtOpenCallLogMapper callLogMapper,
            ExtOpenAppMapper appMapper,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            Executor asyncExecutor
    ) {
        this.callLogMapper = callLogMapper;
        this.appMapper = appMapper;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.asyncExecutor = asyncExecutor;
    }

    /**
     * 提交入站 API 调用审计事件，异步落库并按 60 秒窗口节流更新应用 {@code last_call_time}。
     *
     * @param command 审计日志写入参数（绝不含正文明文与签名串）
     */
    public void recordAsync(OpenCallLogRecord command) {
        if (command == null) {
            return;
        }
        Runnable task = () -> persistCallLogQuietly(command);
        if (asyncExecutor != null) {
            try {
                asyncExecutor.execute(task);
                return;
            } catch (RuntimeException ex) {
                log.warn("提交开放平台调用日志异步任务失败，降级为同步安全写入: error={}", ex.getMessage());
            }
        }
        task.run();
    }

    /**
     * 分页查询当前工作租户下的入站 API 调用审计日志。
     *
     * @param query 分页与筛选参数
     * @return 调用审计日志分页结果
     */
    public PageResult<OpenCallLogVO> pageCallLogs(OpenCallLogPageQuery query) {
        Long tenantId = OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        OpenCallLogPageQuery safeQuery = query != null ? query : new OpenCallLogPageQuery();
        OpenPlatformContextSupport.assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        Page<ExtOpenCallLog> pageRequest = PageUtil.toPage(
                safeQuery, ExtOpenCallLog.class, true, OpenPlatformContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        String httpMethod = OpenPlatformContextSupport.trimUpperToNull(safeQuery.getHttpMethod());

        LambdaQueryWrapper<ExtOpenCallLog> wrapper = Wrappers.<ExtOpenCallLog>lambdaQuery()
                .eq(ExtOpenCallLog::getTenantId, tenantId)
                .eq(safeQuery.getAppId() != null, ExtOpenCallLog::getAppId, safeQuery.getAppId())
                .eq(httpMethod != null, ExtOpenCallLog::getHttpMethod, httpMethod)
                .eq(safeQuery.getHttpStatus() != null, ExtOpenCallLog::getHttpStatus, safeQuery.getHttpStatus())
                .eq(safeQuery.getBizCode() != null, ExtOpenCallLog::getBizCode, safeQuery.getBizCode())
                .ge(safeQuery.getBeginTime() != null, ExtOpenCallLog::getCreateTime, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtOpenCallLog::getCreateTime, safeQuery.getEndTime());
        OpenPlatformContextSupport.applyContainsLike(wrapper, ExtOpenCallLog::getAppKey, safeQuery.getAppKey());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtOpenCallLog::getCreateTime).orderByDesc(ExtOpenCallLog::getId);
        }

        Page<ExtOpenCallLog> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> callLogMapper.selectPage(pageRequest, wrapper)
        );
        return OpenPlatformContextSupport.toPageResult(page, OpenCallLogService::toVO);
    }

    /**
     * 查询当前工作租户下的单条调用审计日志只读详情。
     *
     * @param id 调用日志主键
     * @return 调用日志详情视图
     */
    public OpenCallLogVO getCallLogDetail(Long id) {
        Long tenantId = OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND, "调用日志记录不存在");
        }
        ExtOpenCallLog entity = TenantContextHolder.runWithTenant(tenantId, () -> callLogMapper.selectOne(
                Wrappers.<ExtOpenCallLog>lambdaQuery()
                        .eq(ExtOpenCallLog::getTenantId, tenantId)
                        .eq(ExtOpenCallLog::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND, "调用日志记录不存在");
        }
        return toVO(entity);
    }

    private void persistCallLogQuietly(OpenCallLogRecord command) {
        try {
            long effectiveTenantId = command.tenantId() != null ? command.tenantId() : 0L;
            LocalDateTime now = command.occurredAt() != null ? command.occurredAt() : LocalDateTime.now();

            ExtOpenCallLog logEntity = new ExtOpenCallLog();
            logEntity.setTenantId(effectiveTenantId);
            logEntity.setAppId(command.appId() != null ? command.appId() : 0L);
            logEntity.setAppKey(safeText(command.appKey(), "", 64));
            logEntity.setHttpMethod(safeText(command.httpMethod(), "GET", 16));
            logEntity.setRequestPath(safeText(command.requestPath(), "/", 512));
            logEntity.setClientIp(safeText(command.clientIp(), "0.0.0.0", 64));
            logEntity.setHttpStatus(command.httpStatus());
            logEntity.setBizCode(command.bizCode());
            logEntity.setErrorMsg(OpenPlatformContextSupport.truncate(
                    OpenPlatformContextSupport.trimToNull(command.errorMsg()), MAX_ERROR_MSG_LENGTH));
            logEntity.setDurationMs(Math.max(0L, command.durationMs()));
            logEntity.setTraceId(OpenPlatformContextSupport.truncate(
                    OpenPlatformContextSupport.trimToNull(command.traceId()), 64));
            logEntity.setCreateTime(now);

            TenantContextHolder.runWithTenant(effectiveTenantId, () -> callLogMapper.insert(logEntity));

            if (command.appId() != null
                    && command.appId() > 0L
                    && command.httpStatus() < 400
                    && command.bizCode() == 200
                    && shouldTouchLastCallTime(command.appId())) {
                TenantContextHolder.runWithoutTenant(() -> appMapper.update(
                        null,
                        Wrappers.<ExtOpenApp>lambdaUpdate()
                                .set(ExtOpenApp::getLastCallTime, now)
                                .eq(ExtOpenApp::getId, command.appId())
                ));
            }
        } catch (Exception ex) {
            log.warn(
                    "异步写入开放平台调用审计日志失败: appKey={}, path={}, error={}",
                    command.appKey(),
                    command.requestPath(),
                    ex.getMessage()
            );
        }
    }

    private boolean shouldTouchLastCallTime(Long appId) {
        long nowMillis = System.currentTimeMillis();
        if (lastCallTouchMap.size() >= MAX_THROTTLE_CACHE_SIZE) {
            lastCallTouchMap.clear();
        }
        Long previous = lastCallTouchMap.get(appId);
        if (previous != null && nowMillis - previous < LAST_CALL_THROTTLE_MILLIS) {
            return false;
        }
        lastCallTouchMap.put(appId, nowMillis);
        return true;
    }

    private static OpenCallLogVO toVO(ExtOpenCallLog entity) {
        if (entity == null) {
            return null;
        }
        return OpenCallLogVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .appId(entity.getAppId())
                .appKey(entity.getAppKey())
                .httpMethod(entity.getHttpMethod())
                .requestPath(entity.getRequestPath())
                .clientIp(entity.getClientIp())
                .httpStatus(entity.getHttpStatus())
                .bizCode(entity.getBizCode())
                .errorMsg(entity.getErrorMsg())
                .durationMs(entity.getDurationMs())
                .traceId(entity.getTraceId())
                .createTime(entity.getCreateTime())
                .build();
    }

    private static String safeText(String raw, String fallback, int maxLen) {
        String trimmed = OpenPlatformContextSupport.trimToNull(raw);
        return OpenPlatformContextSupport.truncate(trimmed != null ? trimmed : fallback, maxLen);
    }

    /**
     * 入站 API 调用审计记录命令载荷。
     *
     * @param tenantId    归属租户主键
     * @param appId       命中应用主键（未知应用为 0L）
     * @param appKey      请求 AppKey
     * @param httpMethod  HTTP 方法
     * @param requestPath 请求 URI 路径
     * @param clientIp    客户端 IP
     * @param httpStatus  HTTP 响应状态码
     * @param bizCode     业务响应/错误码
     * @param errorMsg    截断失败摘要
     * @param durationMs  处理耗时毫秒
     * @param traceId     链路追踪 ID
     * @param occurredAt  调用时间
     */
    public record OpenCallLogRecord(
            Long tenantId,
            Long appId,
            String appKey,
            String httpMethod,
            String requestPath,
            String clientIp,
            int httpStatus,
            int bizCode,
            String errorMsg,
            long durationMs,
            String traceId,
            LocalDateTime occurredAt
    ) {
    }
}
