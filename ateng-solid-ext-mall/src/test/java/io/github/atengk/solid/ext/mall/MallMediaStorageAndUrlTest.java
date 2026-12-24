package io.github.atengk.solid.ext.mall;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.vo.MallMediaUploadVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商城双层独立媒体存储（公开运营素材与私有售后凭证）安全守卫、直链/预签名降级与防穿越测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class MallMediaStorageAndUrlTest {

    /**
     * 最小合法 PNG 魔数头（8 字节签名 + IHDR 块头占位）
     */
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01
    };

    @Test
    @DisplayName("非 local 存储且配置合法 public-base-url 时公开素材应返回直链，私有凭证恒签发 2 小时 inline 预签名")
    void shouldResolveDirectUrlForPublicAndAlwaysPresignForPrivate() {
        StorageOperations storage = mock(StorageOperations.class);
        when(storage.getPresignedUrl(any(PresignedDownloadRequest.class)))
                .thenReturn(PresignedUrl.builder().url("https://presign.example.com/signed?X-Amz-Signature=abc").build());

        StorageProperties storageProps = new StorageProperties();
        storageProps.setType("minio");

        SolidExtMallProperties mallProps = new SolidExtMallProperties();
        mallProps.setPublicBaseUrl("https://cdn.example.com/assets");

        MallMediaUrlResolver resolver = new MallMediaUrlResolver(
                singleProvider(storage),
                singleProvider(storageProps),
                mallProps
        );

        String publicKey = "public/2001/mall/product/abc123.png";
        assertThat(resolver.resolvePublicUrl(publicKey))
                .isEqualTo("https://cdn.example.com/assets/public/2001/mall/product/abc123.png");
        assertThat(resolver.resolvePublicUrl("https://static.example.com/ext.jpg"))
                .isEqualTo("https://static.example.com/ext.jpg");
        verify(storage, never()).getPresignedUrl(any());

        String privateKey = "mall-after-sale/2001/9001/ev1.png";
        String resolvedPrivate = resolver.resolvePrivateEvidenceUrl(privateKey);
        assertThat(resolvedPrivate).startsWith("https://presign.example.com/signed");

        ArgumentCaptor<PresignedDownloadRequest> captor = ArgumentCaptor.forClass(PresignedDownloadRequest.class);
        verify(storage).getPresignedUrl(captor.capture());
        assertThat(captor.getValue().getDuration()).isEqualTo(Duration.ofHours(2));
        assertThat(captor.getValue().getResponseContentDisposition()).isEqualTo("inline");
    }

    @Test
    @DisplayName("local 存储或未配 public-base-url 时公开素材应自动降级签发 2 小时 inline 预签名")
    void shouldFallbackToPresignedUrlWhenLocalOrNoBaseUrl() {
        StorageOperations storage = mock(StorageOperations.class);
        when(storage.getPresignedUrl(any(PresignedDownloadRequest.class)))
                .thenReturn(PresignedUrl.builder().url("https://local-presign.example.com/p.png").build());

        StorageProperties localProps = new StorageProperties();
        localProps.setType("local");
        SolidExtMallProperties mallPropsWithDomain = new SolidExtMallProperties();
        mallPropsWithDomain.setPublicBaseUrl("https://cdn.example.com");

        MallMediaUrlResolver localResolver = new MallMediaUrlResolver(
                singleProvider(storage),
                singleProvider(localProps),
                mallPropsWithDomain
        );
        assertThat(localResolver.resolvePublicUrl("public/0/mall/banner/1.png"))
                .isEqualTo("https://local-presign.example.com/p.png");

        StorageProperties minioProps = new StorageProperties();
        minioProps.setType("minio");
        MallMediaUrlResolver noDomainResolver = new MallMediaUrlResolver(
                singleProvider(storage),
                singleProvider(minioProps),
                new SolidExtMallProperties()
        );
        assertThat(noDomainResolver.resolvePublicUrl("public/0/mall/banner/2.png"))
                .isEqualTo("https://local-presign.example.com/p.png");
    }

    @Test
    @DisplayName("上传应拦截非法扩展名、伪造魔数、超 5MB 与非白名单 folder，合法文件按双层前缀落盘")
    void shouldEnforceGuardRulesAndUploadPrefixes() {
        StorageOperations storage = mock(StorageOperations.class);
        when(storage.upload(any(StorageUploadRequest.class))).thenAnswer(inv -> {
            StorageUploadRequest req = inv.getArgument(0);
            return StorageObject.builder().path(req.getPath()).build();
        });
        when(storage.getPresignedUrl(any(PresignedDownloadRequest.class)))
                .thenReturn(PresignedUrl.builder().url("https://presign.example.com/ok.png").build());

        StorageProperties storageProps = new StorageProperties();
        storageProps.setType("minio");
        SolidExtMallProperties mallProps = new SolidExtMallProperties();
        mallProps.setPublicBaseUrl("https://cdn.example.com");

        MallMediaUrlResolver resolver = new MallMediaUrlResolver(
                singleProvider(storage),
                singleProvider(storageProps),
                mallProps
        );
        MallMediaStorageHelper helper = new MallMediaStorageHelper(singleProvider(storage), resolver, mallProps);

        // 非白名单 folder
        assertThatThrownBy(() -> helper.uploadPublicMedia(2001L, "avatar", VALID_PNG_BYTES, "a.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", CommonBizResultCode.PARAM_INVALID.getCode());

        // 非法扩展名
        assertThatThrownBy(() -> helper.uploadPublicMedia(2001L, "product", VALID_PNG_BYTES, "bad.svg", "image/svg+xml"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 伪造 PNG 魔数
        byte[] fakeBytes = "NOT_A_REAL_PNG_CONTENT".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> helper.uploadPublicMedia(2001L, "product", fakeBytes, "fake.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 超 5MB
        byte[] oversized = new byte[5 * 1024 * 1024 + 1];
        System.arraycopy(VALID_PNG_BYTES, 0, oversized, 0, VALID_PNG_BYTES.length);
        assertThatThrownBy(() -> helper.uploadPublicMedia(2001L, "product", oversized, "big.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 合法公开上传
        MallMediaUploadVO publicVo = helper.uploadPublicMedia(2001L, "product", VALID_PNG_BYTES, "cover.png", "image/png");
        assertThat(publicVo.objectKey()).startsWith("public/2001/mall/product/").endsWith(".png");
        assertThat(publicVo.url()).isEqualTo("https://cdn.example.com/" + publicVo.objectKey());

        // 合法私有凭证上传
        MallMediaUploadVO privateVo = helper.uploadPrivateEvidence(2001L, 9001L, VALID_PNG_BYTES, "ev.png", "image/png");
        assertThat(privateVo.objectKey()).startsWith("mall-after-sale/2001/9001/").endsWith(".png");
        assertThat(privateVo.url()).isEqualTo("https://presign.example.com/ok.png");

        ArgumentCaptor<StorageUploadRequest> uploadCaptor = ArgumentCaptor.forClass(StorageUploadRequest.class);
        verify(storage, org.mockito.Mockito.times(2)).upload(uploadCaptor.capture());
        assertThat(uploadCaptor.getAllValues().get(0).isPublicRead()).isTrue();
        assertThat(uploadCaptor.getAllValues().get(1).isPublicRead()).isFalse();
    }

    @Test
    @DisplayName("持久化校验应拒绝临时预签名 URL、http 明文外链、跨租户与路径穿越，补偿删除应吞掉次生异常")
    void shouldRejectPresignedUrlAndTraversalKeys() {
        StorageOperations storage = mock(StorageOperations.class);
        doThrow(new RuntimeException("disk busy")).when(storage).delete(any());

        SolidExtMallProperties mallProps = new SolidExtMallProperties();
        MallMediaUrlResolver resolver = new MallMediaUrlResolver(
                singleProvider(storage),
                emptyProvider(),
                mallProps
        );
        MallMediaStorageHelper helper = new MallMediaStorageHelper(singleProvider(storage), resolver, mallProps);

        assertThatThrownBy(() -> helper.validatePersistablePublicMediaKey(
                2001L, "https://cdn.example.com/a.png?X-Amz-Signature=deadbeef", true, "封面图"
        )).isInstanceOf(BusinessException.class);

        assertThatThrownBy(() -> helper.validatePersistablePublicMediaKey(
                2001L, "http://cdn.example.com/a.png", true, "封面图"
        )).isInstanceOf(BusinessException.class);

        assertThatThrownBy(() -> helper.validatePersistablePublicMediaKey(
                2001L, "public/9999/mall/product/other.png", true, "封面图"
        )).isInstanceOf(BusinessException.class);

        assertThat(MallMediaStorageHelper.isOwnEvidenceKey(2001L, 9001L, "mall-after-sale/2001/9001/ok.png"))
                .isTrue();
        assertThat(MallMediaStorageHelper.isOwnEvidenceKey(2001L, 9001L, "mall-after-sale/2001/9002/other.png"))
                .isFalse();
        assertThat(MallMediaStorageHelper.isOwnEvidenceKey(2001L, 9001L, "mall-after-sale/2001/9001/../9002/a.png"))
                .isFalse();
        assertThat(MallMediaStorageHelper.isOwnEvidenceKey(2001L, 9001L, "mall-after-sale/2001/9001/a\\b.png"))
                .isFalse();

        assertThatThrownBy(() -> helper.validatePersistableEvidenceKey(2001L, 9001L, "mall-after-sale/2001/9002/x.png"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID.getCode());

        // 补偿删除不得抛出次生异常
        helper.deleteQuietly("public/2001/mall/product/orphan.png");
        verify(storage).delete("public/2001/mall/product/orphan.png");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> singleProvider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
