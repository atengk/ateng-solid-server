package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * C 端会员头像专用独立存储守卫、事务外上传、失败反向补偿与提交后旧对象清理协作者
 * （与全局附件 {@code StorageGuard} 彻底解耦，零依赖 {@code ext-file} 与 {@code system} 实现）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class MemberAvatarStorageHelper {

    /**
     * 会员头像对象存储路径根前缀
     */
    public static final String AVATAR_PATH_PREFIX = "member-avatar/";

    private static final Set<String> AVATAR_ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final MemberAvatarUrlResolver avatarUrlResolver;
    private final StorageGuard avatarGuard;

    public MemberAvatarStorageHelper(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            MemberAvatarUrlResolver avatarUrlResolver,
            SolidExtMemberProperties properties
    ) {
        this.storageOperationsProvider = storageOperationsProvider;
        this.avatarUrlResolver = avatarUrlResolver;
        long maxBytes = properties != null && properties.getAvatar() != null
                ? properties.getAvatar().getMaxSizeBytes()
                : SolidExtMemberProperties.DEFAULT_AVATAR_MAX_SIZE_BYTES;
        this.avatarGuard = createAvatarGuard(maxBytes);
    }

    /**
     * 校验会员头像上传文件的扩展名白名单、字节上限与二进制魔数。
     *
     * @param content          文件字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明的 MIME 类型
     * @return 已验证的扩展名与 MIME 元信息
     */
    public ValidatedAvatar validateUpload(byte[] content, String originalFilename, String contentType) {
        if (content == null || content.length == 0) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "头像文件不能为空");
        }
        String extension = extractSafeExtension(originalFilename);
        try {
            avatarGuard.validateFileSize(content.length);
            StorageGuard.GuardResult result = avatarGuard.inspect(
                    "avatar." + extension,
                    new ByteArrayInputStream(content),
                    contentType
            );
            String mimeType = StringUtils.hasText(result.getDetectedMimeType())
                    ? result.getDetectedMimeType()
                    : contentType;
            return new ValidatedAvatar(extension, StringUtils.hasText(mimeType) ? mimeType : "image/" + extension);
        } catch (StorageException ex) {
            log.warn("会员头像文件安全校验未通过: msg={}", ex.getMsg());
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, ex.getMsg());
        }
    }

    /**
     * 获取当前可用的对象存储操作模板；未装配时拒绝上传。
     *
     * @return {@link StorageOperations} 实例
     */
    public StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "对象存储服务未启用，无法上传头像");
        }
        return storage;
    }

    /**
     * 在数据库事务外上传会员头像私有对象（调用方须在写库失败时调用 {@link #deleteQuietly} 补偿）。
     *
     * @param storage   对象存储操作模板
     * @param tenantId  租户主键
     * @param memberId  会员主键
     * @param content   文件字节内容
     * @param validated 前置校验元信息
     * @return 落盘相对对象键
     */
    public String uploadWithoutTransaction(
            StorageOperations storage,
            Long tenantId,
            Long memberId,
            byte[] content,
            ValidatedAvatar validated
    ) {
        String objectPath = String.format(
                "%s%d/%d/%s.%s",
                AVATAR_PATH_PREFIX,
                tenantId,
                memberId,
                UUID.randomUUID().toString().replace("-", ""),
                validated.extension()
        );
        StorageUploadRequest uploadRequest = StorageUploadRequest.builder()
                .path(objectPath)
                .inputStream(new ByteArrayInputStream(content))
                .contentType(validated.mimeType())
                .size(content.length)
                .publicRead(false)
                .overwrite(false)
                .build();
        try {
            StorageObject uploaded = storage.upload(uploadRequest);
            return uploaded != null && StringUtils.hasText(uploaded.getPath())
                    ? uploaded.getPath().trim()
                    : objectPath;
        } catch (StorageException ex) {
            if (isFileGuardError(ex)) {
                log.warn("会员头像上传触发存储守卫拦截: objectPath={}, msg={}", objectPath, ex.getMsg());
                throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, ex.getMsg());
            }
            throw ex;
        }
    }

    /**
     * 静默删除指定对象（供数据库写事务失败补偿使用，吞掉次生异常保留根因）。
     *
     * @param storage    对象存储操作模板
     * @param objectPath 待补偿删除的相对对象键
     */
    public void deleteQuietly(StorageOperations storage, String objectPath) {
        if (storage == null || !StringUtils.hasText(objectPath)) {
            return;
        }
        try {
            storage.delete(objectPath.trim());
        } catch (RuntimeException | Error ex) {
            log.warn("会员头像事务失败补偿删除异常（已静默忽略保留主异常）: objectPath={}", objectPath, ex);
        }
    }

    /**
     * 注册数据库事务提交后的旧头像对象清理任务（自动跳过外部直链与空值）。
     *
     * @param storage       对象存储操作模板
     * @param oldAvatarKey  旧头像字段值
     * @param newObjectPath 新头像相对对象键
     */
    public void scheduleDeleteOldAvatarAfterCommit(StorageOperations storage, String oldAvatarKey, String newObjectPath) {
        if (storage != null
                && StringUtils.hasText(oldAvatarKey)
                && !MemberAvatarUrlResolver.isExternalHttpUrl(oldAvatarKey)
                && !Objects.equals(oldAvatarKey.trim(), newObjectPath)) {
            storage.deleteAfterCommit(oldAvatarKey.trim());
        }
    }

    /**
     * 解析会员头像可预览地址（2 小时 {@code inline} 预签名或外链直通）。
     *
     * @param objectPath 相对对象键或外链
     * @return 可访问 URL 或降级对象键
     */
    public String resolvePreviewUrl(String objectPath) {
        return avatarUrlResolver.resolve(objectPath);
    }

    /**
     * 校验某个头像地址是否属于当前会员私有的对象键前缀且无路径穿越风险。
     *
     * @param tenantId 租户主键
     * @param memberId 会员主键
     * @param value    待校验地址
     * @return 合法本系统对象键返回 {@code true}
     */
    public static boolean isOwnAvatarKey(Long tenantId, Long memberId, String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String prefix = AVATAR_PATH_PREFIX + tenantId + "/" + memberId + "/";
        if (!value.startsWith(prefix)) {
            return false;
        }
        return !value.contains("..") && !value.contains("\\") && value.chars().noneMatch(Character::isWhitespace);
    }

    private static String extractSafeExtension(String originalFilename) {
        if (!StringUtils.hasText(originalFilename)) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "头像文件名不能为空");
        }
        String cleanName = originalFilename.trim();
        int slashIdx = Math.max(cleanName.lastIndexOf('/'), cleanName.lastIndexOf('\\'));
        if (slashIdx >= 0) {
            cleanName = cleanName.substring(slashIdx + 1);
        }
        int dotIdx = cleanName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == cleanName.length() - 1) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "头像文件必须包含合法图片扩展名");
        }
        String ext = cleanName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        if (!AVATAR_ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException(CommonBizResultCode.FILE_GUARD_REJECTED, "头像仅支持 jpg、jpeg、png、webp 格式");
        }
        return ext;
    }

    private static boolean isFileGuardError(StorageException ex) {
        return ex.getResultCode() == StorageResultCode.STORAGE_FILE_NOT_ALLOWED
                || ex.getResultCode() == StorageResultCode.STORAGE_FILE_TYPE_MISMATCH
                || ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED
                || ex.getResultCode() == StorageResultCode.INVALID_PATH;
    }

    private static StorageGuard createAvatarGuard(long maxBytes) {
        StorageGuardProperties props = new StorageGuardProperties();
        props.setEnabled(true);
        props.setStrictMagicCheck(true);
        props.setAllowedExtensions(AVATAR_ALLOWED_EXTENSIONS);
        props.setMaxFileSize(DataSize.ofBytes(maxBytes));
        return new StorageGuard(props);
    }

    /**
     * 经守卫校验后的头像元信息载体。
     *
     * @param extension 规范化小写扩展名
     * @param mimeType  已识别或声明的 MIME 类型
     */
    public record ValidatedAvatar(String extension, String mimeType) {
    }
}
