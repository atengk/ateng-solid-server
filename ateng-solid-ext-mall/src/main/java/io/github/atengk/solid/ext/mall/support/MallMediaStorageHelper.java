package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallMediaFolder;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.vo.MallMediaUploadVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 商城双层独立媒体存储隔离组件（零依赖 {@code ext-file}）。
 * <p>
 * 自建独立 {@link StorageGuard}（仅放行 {@code jpg}/{@code jpeg}/{@code png}/{@code webp} 扩展名并开启严格二进制魔数校验，
 * 默认单张上限 {@code 5MB}），区分公开运营素材与私有售后凭证路径，并禁止临时预签名 URL 落盘。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
public class MallMediaStorageHelper {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");
    private static final List<String> PRESIGNED_QUERY_MARKERS = List.of(
            "x-amz-",
            "signature=",
            "ossaccesskeyid=",
            "x-cos-",
            "x-obs-",
            "x-tos-",
            "expires=",
            "policy=",
            "token=",
            "sign="
    );

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final StorageGuard mediaGuard;

    public MallMediaStorageHelper(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            MallMediaUrlResolver mediaUrlResolver,
            SolidExtMallProperties properties
    ) {
        this.storageOperationsProvider = storageOperationsProvider;
        this.mediaUrlResolver = mediaUrlResolver;
        long maxBytes = properties != null && properties.getMedia() != null
                ? properties.getMedia().getMaxSizeBytes()
                : SolidExtMallProperties.DEFAULT_MEDIA_MAX_SIZE_BYTES;
        this.mediaGuard = createMediaGuard(maxBytes);
    }

    /**
     * 校验上传图片的扩展名白名单、字节上限与二进制魔数。
     *
     * @param content          图片字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明的 MIME 类型
     * @return 校验通过的规范化扩展名与 MIME 类型
     */
    public ValidatedMedia validateUpload(byte[] content, String originalFilename, String contentType) {
        if (content == null || content.length == 0) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "图片文件不能为空");
        }
        String extension = extractSafeExtension(originalFilename);
        try {
            mediaGuard.validateFileSize(content.length);
            StorageGuard.GuardResult result = mediaGuard.inspect(
                    "media." + extension,
                    new ByteArrayInputStream(content),
                    contentType
            );
            String detectedMime = StringUtils.hasText(result.getDetectedMimeType())
                    ? result.getDetectedMimeType()
                    : contentType;
            return new ValidatedMedia(extension, StringUtils.hasText(detectedMime) ? detectedMime : "image/" + extension);
        } catch (StorageException ex) {
            log.warn("商城图片安全校验未通过: filename={}, msg={}", originalFilename, ex.getMsg());
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, ex.getMsg());
        }
    }

    /**
     * 上传公开运营素材至 {@code public/{tenantId}/mall/{folder}/{uuid}.{ext}}（{@code publicRead = true}）。
     *
     * @param tenantId         所属租户 ID
     * @param folderCode       目录白名单编码（{@code banner}/{@code category}/{@code product}/{@code sku}）
     * @param content          文件字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明 MIME 类型
     * @return 对象键与可渲染预览地址
     */
    public MallMediaUploadVO uploadPublicMedia(
            Long tenantId,
            String folderCode,
            byte[] content,
            String originalFilename,
            String contentType
    ) {
        MallMediaFolder folder = MallMediaFolder.fromCode(folderCode);
        if (folder == null) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID,
                    "folder 仅支持 banner、category、product、sku"
            );
        }
        ValidatedMedia validated = validateUpload(content, originalFilename, contentType);
        StorageOperations storage = requireStorageOperations();
        String objectPath = String.format(
                "%s%d/mall/%s/%s.%s",
                MallMediaUrlResolver.PUBLIC_PATH_PREFIX,
                tenantId,
                folder.getCode(),
                UUID.randomUUID().toString().replace("-", ""),
                validated.extension()
        );
        String storedKey = uploadObject(storage, objectPath, content, validated, true);
        return new MallMediaUploadVO(storedKey, mediaUrlResolver.resolvePublicUrl(storedKey));
    }

    /**
     * 上传私有售后凭证至 {@code mall-after-sale/{tenantId}/{memberId}/{uuid}.{ext}}（{@code publicRead = false}）。
     *
     * @param tenantId         所属租户 ID
     * @param memberId         当前会员 ID
     * @param content          文件字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明 MIME 类型
     * @return 对象键与 2 小时 {@code inline} 预签名预览地址
     */
    public MallMediaUploadVO uploadPrivateEvidence(
            Long tenantId,
            Long memberId,
            byte[] content,
            String originalFilename,
            String contentType
    ) {
        ValidatedMedia validated = validateUpload(content, originalFilename, contentType);
        StorageOperations storage = requireStorageOperations();
        String objectPath = String.format(
                "%s%d/%d/%s.%s",
                MallMediaUrlResolver.EVIDENCE_PATH_PREFIX,
                tenantId,
                memberId,
                UUID.randomUUID().toString().replace("-", ""),
                validated.extension()
        );
        String storedKey = uploadObject(storage, objectPath, content, validated, false);
        return new MallMediaUploadVO(storedKey, mediaUrlResolver.resolvePrivateEvidenceUrl(storedKey));
    }

    /**
     * 获取当前容器可用的对象存储操作模板，未装配时抛出业务异常。
     *
     * @return {@link StorageOperations}
     */
    public StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "对象存储服务未启用，无法上传图片");
        }
        return storage;
    }

    /**
     * 静默删除指定对象（写库失败反向补偿使用，吞掉次生异常保留根因）。
     *
     * @param objectPath 待删除相对对象键
     */
    public void deleteQuietly(String objectPath) {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        deleteQuietly(storage, objectPath);
    }

    /**
     * 静默删除指定对象（写库失败反向补偿使用，吞掉次生异常保留根因）。
     *
     * @param storage    对象存储模板
     * @param objectPath 待删除相对对象键
     */
    public void deleteQuietly(StorageOperations storage, String objectPath) {
        if (storage == null || !StringUtils.hasText(objectPath)) {
            return;
        }
        try {
            storage.delete(objectPath.trim());
        } catch (RuntimeException | Error ex) {
            log.warn("商城媒体写库失败补偿删除异常（已静默忽略保留主异常）: objectPath={}", objectPath, ex);
        }
    }

    /**
     * 校验待落盘的公开运营素材引用（仅允许本租户 {@code public/{tenantId}/mall/} 相对对象键或无临时签名的合法 {@code https://} 外链）。
     *
     * @param tenantId   当前租户 ID
     * @param value      待持久化图片引用
     * @param required   是否必填
     * @param fieldLabel 错误提示字段名
     * @return 规范化后的持久化对象键或 HTTPS 外链（可为空）
     */
    public String validatePersistablePublicMediaKey(
            Long tenantId,
            String value,
            boolean required,
            String fieldLabel
    ) {
        if (!StringUtils.hasText(value)) {
            if (required) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "不能为空");
            }
            return null;
        }
        String trimmed = value.trim();
        rejectUnsafeCharacters(trimmed, fieldLabel);
        if (MallMediaUrlResolver.isExternalHttpUrl(trimmed)) {
            validatePersistableHttpsUrl(trimmed, fieldLabel);
            return trimmed;
        }
        String requiredPrefix = MallMediaUrlResolver.PUBLIC_PATH_PREFIX + tenantId + "/mall/";
        if (trimmed.startsWith("/") || trimmed.contains("?") || trimmed.contains("#")
                || !trimmed.startsWith(requiredPrefix)
                || trimmed.length() <= requiredPrefix.length()) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID,
                    fieldLabel + "必须为本租户公开素材对象键或合法 HTTPS 外链"
            );
        }
        return trimmed;
    }

    /**
     * 判断对象键是否严格归属当前会员私有售后凭证前缀且无路径穿越风险。
     *
     * @param tenantId 所属租户 ID
     * @param memberId 当前会员 ID
     * @param value    待校验值
     * @return 合法本人私有对象键返回 {@code true}
     */
    public static boolean isOwnEvidenceKey(Long tenantId, Long memberId, String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String trimmed = value.trim();
        String prefix = MallMediaUrlResolver.EVIDENCE_PATH_PREFIX + tenantId + "/" + memberId + "/";
        if (!trimmed.startsWith(prefix) || trimmed.length() <= prefix.length()) {
            return false;
        }
        return !hasUnsafePathChars(trimmed) && !trimmed.contains("?") && !trimmed.contains("#");
    }

    /**
     * 校验待落盘的售后凭证图片引用（严格限定本人私有前缀或无签名参数 HTTPS 外链，否则抛 {@code 128034}）。
     *
     * @param tenantId 所属租户 ID
     * @param memberId 当前会员 ID
     * @param value    待校验引用
     * @return 规范化后的持久化对象键或 HTTPS 外链
     */
    public String validatePersistableEvidenceKey(Long tenantId, Long memberId, String value) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID);
        }
        String trimmed = value.trim();
        if (MallMediaUrlResolver.isExternalHttpUrl(trimmed)) {
            try {
                rejectUnsafeCharacters(trimmed, "售后凭证");
                validatePersistableHttpsUrl(trimmed, "售后凭证");
                return trimmed;
            } catch (BusinessException ex) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID);
            }
        }
        if (!isOwnEvidenceKey(tenantId, memberId, trimmed)) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID);
        }
        return trimmed;
    }

    private String uploadObject(
            StorageOperations storage,
            String objectPath,
            byte[] content,
            ValidatedMedia validated,
            boolean publicRead
    ) {
        StorageUploadRequest uploadRequest = StorageUploadRequest.builder()
                .path(objectPath)
                .inputStream(new ByteArrayInputStream(content))
                .contentType(validated.mimeType())
                .size(content.length)
                .publicRead(publicRead)
                .overwrite(false)
                .build();
        try {
            StorageObject uploaded = storage.upload(uploadRequest);
            return uploaded != null && StringUtils.hasText(uploaded.getPath())
                    ? uploaded.getPath().trim()
                    : objectPath;
        } catch (StorageException ex) {
            if (isFileGuardError(ex)) {
                log.warn("商城媒体上传触发存储守卫拦截: objectPath={}, msg={}", objectPath, ex.getMsg());
                throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, ex.getMsg());
            }
            throw ex;
        }
    }

    private static void rejectUnsafeCharacters(String value, String fieldLabel) {
        if (hasUnsafePathChars(value)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "包含非法路径字符或空白符");
        }
    }

    private static boolean hasUnsafePathChars(String value) {
        return value.contains("..")
                || value.contains("\\")
                || value.chars().anyMatch(Character::isWhitespace);
    }

    private static void validatePersistableHttpsUrl(String url, String fieldLabel) {
        if (!MallMediaUrlResolver.isHttpsUrl(url)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "仅允许使用 HTTPS 外链");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "外链格式不合法");
        }
        if (!StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, fieldLabel + "外链缺少合法域名");
        }
        String rawQuery = uri.getRawQuery();
        if (StringUtils.hasText(rawQuery)) {
            String lowerQuery = rawQuery.toLowerCase(Locale.ROOT);
            for (String marker : PRESIGNED_QUERY_MARKERS) {
                if (lowerQuery.contains(marker)) {
                    throw new BusinessException(
                            CommonBizResultCode.PARAM_INVALID,
                            fieldLabel + "严禁持久化临时预签名 URL，请提交原始对象键"
                    );
                }
            }
        }
    }

    private static String extractSafeExtension(String originalFilename) {
        if (!StringUtils.hasText(originalFilename)) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "图片文件名不能为空");
        }
        String cleanName = originalFilename.trim();
        int slashIdx = Math.max(cleanName.lastIndexOf('/'), cleanName.lastIndexOf('\\'));
        if (slashIdx >= 0) {
            cleanName = cleanName.substring(slashIdx + 1);
        }
        int dotIdx = cleanName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == cleanName.length() - 1) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "图片文件必须包含合法扩展名");
        }
        String ext = cleanName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException(
                    CommonBizResultCode.FILE_GUARD_REJECTED,
                    "图片仅支持 jpg、jpeg、png、webp 格式"
            );
        }
        return ext;
    }

    private static boolean isFileGuardError(StorageException ex) {
        return ex.getResultCode() == StorageResultCode.STORAGE_FILE_NOT_ALLOWED
                || ex.getResultCode() == StorageResultCode.STORAGE_FILE_TYPE_MISMATCH
                || ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED
                || ex.getResultCode() == StorageResultCode.INVALID_PATH;
    }

    private static StorageGuard createMediaGuard(long maxBytes) {
        StorageGuardProperties props = new StorageGuardProperties();
        props.setEnabled(true);
        props.setStrictMagicCheck(true);
        props.setAllowedExtensions(ALLOWED_EXTENSIONS);
        props.setMaxFileSize(DataSize.ofBytes(maxBytes));
        return new StorageGuard(props);
    }

    /**
     * 经守卫校验通过的媒体元信息载体。
     *
     * @param extension 规范化小写扩展名
     * @param mimeType  已检测或声明的 MIME 类型
     */
    public record ValidatedMedia(String extension, String mimeType) {
    }
}
