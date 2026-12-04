package io.github.atengk.solid.system.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.command.UploadAvatarCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link AvatarStorageHelper} 头像独立安全守卫单元测试，验证头像上传彻底解耦全局 {@code StorageGuard} 后
 * 依然严格锁定 2MB 容量、图片白名单与魔数一致性校验。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class AvatarStorageHelperTest {

    private static final byte[] VALID_PNG_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    );

    @SuppressWarnings("unchecked")
    private final AvatarStorageHelper helper = new AvatarStorageHelper(
            (ObjectProvider<StorageOperations>) mock(ObjectProvider.class),
            mock(AvatarUrlResolver.class)
    );

    @Test
    @DisplayName("应当放行 2MB 以内的合法图片头像并返回规范化扩展名与 MIME")
    void shouldAllowValidImageAvatarWithin2Mb() {
        AvatarStorageHelper.ValidatedAvatar validated = helper.validateUpload(
                UploadAvatarCommand.builder()
                        .originalFilename("dir/avatar.PNG")
                        .contentType("image/png")
                        .content(VALID_PNG_BYTES)
                        .build()
        );
        assertThat(validated.extension()).isEqualTo("png");
        assertThat(validated.mimeType()).isEqualTo("image/png");
    }

    @Test
    @DisplayName("应当拦截空内容、超 2MB 合法 PNG 头像、非图片扩展名与伪造魔数头像")
    void shouldRejectOversizeDisallowedOrForgedAvatar() {
        assertThatThrownBy(() -> helper.validateUpload(
                UploadAvatarCommand.builder()
                        .originalFilename("empty.png")
                        .contentType("image/png")
                        .content(new byte[0])
                        .build()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        byte[] oversizePng = new byte[2 * 1024 * 1024 + 1024];
        System.arraycopy(VALID_PNG_BYTES, 0, oversizePng, 0, VALID_PNG_BYTES.length);
        assertThatThrownBy(() -> helper.validateUpload(
                UploadAvatarCommand.builder()
                        .originalFilename("large.png")
                        .contentType("image/png")
                        .content(oversizePng)
                        .build()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        assertThatThrownBy(() -> helper.validateUpload(
                UploadAvatarCommand.builder()
                        .originalFilename("doc.pdf")
                        .contentType("application/pdf")
                        .content("%PDF-1.4".getBytes(StandardCharsets.UTF_8))
                        .build()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        assertThatThrownBy(() -> helper.validateUpload(
                UploadAvatarCommand.builder()
                        .originalFilename("fake.png")
                        .contentType("image/png")
                        .content("<html>not-png</html>".getBytes(StandardCharsets.UTF_8))
                        .build()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());
    }
}
