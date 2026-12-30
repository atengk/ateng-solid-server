package io.github.atengk.solid.ext.file;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaTokenContext;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.storage.model.HashAlgorithm;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageChunkPart;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.entity.ExtFileShare;
import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.enums.ExtFileShareStatus;
import io.github.atengk.solid.ext.file.enums.ExtFileUploadMode;
import io.github.atengk.solid.ext.file.listener.ExtFileUserDeletedListener;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.mapper.ExtFileShareMapper;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.request.FileShareAccessRequest;
import io.github.atengk.solid.ext.file.request.FileShareCreateRequest;
import io.github.atengk.solid.ext.file.request.FileSharePageQueryRequest;
import io.github.atengk.solid.ext.file.request.FileUploadConfirmRequest;
import io.github.atengk.solid.ext.file.request.FileUploadInitRequest;
import io.github.atengk.solid.ext.file.search.ExtFileGlobalSearchProvider;
import io.github.atengk.solid.ext.file.service.ExtFileService;
import io.github.atengk.solid.ext.file.service.ExtFileShareService;
import io.github.atengk.solid.ext.file.service.ExtFileUploadService;
import io.github.atengk.solid.ext.file.session.InMemoryFileUploadSessionStore;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileSecurityGuard;
import io.github.atengk.solid.ext.file.support.ExtFileShareVerifyGuard;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileShareAccessVO;
import io.github.atengk.solid.ext.file.vo.FileSharePublicMetaVO;
import io.github.atengk.solid.ext.file.vo.FileShareVO;
import io.github.atengk.solid.ext.file.vo.FileUploadInitVO;
import io.github.atengk.solid.ext.file.vo.FileUploadSessionVO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code ext-file} 桌面端演进全链路单元测试：覆盖双库 {@code V1.0.1} 迁移、断点续传、防窃密复制秒传、
 * 个人快传空间、租户套餐门控、受控外链与防爆破、离职删人联动及全局聚合检索。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@ExtendWith(MockitoExtension.class)
class ExtFileDesktopEvolutionTest {

    private static final byte[] VALID_PNG_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    );
    private static final String VALID_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Mock
    private ExtFileMapper extFileMapper;

    @Mock
    private ExtFileShareMapper extFileShareMapper;

    @Mock
    private StorageOperations storageOperations;

    @Mock
    private RemoteExtensionService remoteExtensionService;

    @Mock
    private RemoteTenantService remoteTenantService;

    private SolidExtFileProperties properties;
    private SolidTenantProperties tenantProperties;
    private ExtFileAccessControlSupport accessControlSupport;
    private InMemoryFileUploadSessionStore sessionStore;
    private ExtFileService extFileService;
    private ExtFileUploadService extFileUploadService;
    private ExtFileShareVerifyGuard shareVerifyGuard;
    private ExtFileShareService extFileShareService;

    @BeforeAll
    static void initMybatisMeta() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtFile.class);
        TableInfoHelper.initTableInfo(assistant, ExtFileShare.class);
    }

    @BeforeEach
    void setUp() {
        properties = new SolidExtFileProperties();
        properties.setEnabled(true);
        properties.setUploadMode(ExtFileUploadMode.AUTO);
        properties.afterPropertiesSet();

        tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);

        accessControlSupport = new ExtFileAccessControlSupport(
                providerOf(tenantProperties),
                providerOf(remoteExtensionService)
        );
        sessionStore = new InMemoryFileUploadSessionStore();

        StorageProperties storageProps = new StorageProperties();
        storageProps.setType("s3");

        extFileService = new ExtFileService(
                extFileMapper,
                properties,
                accessControlSupport,
                providerOf(storageOperations),
                providerOf(storageProps)
        );
        extFileUploadService = new ExtFileUploadService(
                extFileMapper,
                properties,
                new ExtFileSecurityGuard(properties),
                sessionStore,
                accessControlSupport,
                providerOf(storageOperations),
                providerOf(storageProps)
        );
        shareVerifyGuard = new ExtFileShareVerifyGuard(properties, providerOf(null));
        extFileShareService = new ExtFileShareService(
                extFileShareMapper,
                extFileMapper,
                properties,
                accessControlSupport,
                shareVerifyGuard,
                providerOf(storageOperations),
                providerOf(remoteTenantService)
        );

        lenient().when(remoteExtensionService.resolveTenantGrantedExtensions(eq(2L), eq(List.of("file"))))
                .thenReturn(List.of("file"));
        lenient().when(remoteTenantService.isTenantAvailable(anyLong())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        extFileUploadService.destroy();
    }

    @Test
    @DisplayName("H2 MySQL 与 PostgreSQL 双库对称通过 V1.0.0 + V1.0.1 迁移、ext_file_share 建表与 51005 幂等种子")
    void shouldMigrateV101SymmetricallyAcrossMysqlAndPostgresql() {
        verifyFlywayDialect(
                "jdbc:h2:mem:ext_file_v101_mysql_" + System.nanoTime()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_file/mysql"
        );
        verifyFlywayDialect(
                "jdbc:h2:mem:ext_file_v101_pg_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_file/postgresql"
        );
    }

    @Test
    @DisplayName("断点续传合并 listUploadedChunks 并仅续签未传分片预签名 URL，跨视角会话令牌被拒绝 110004")
    void shouldResumeMultipartSessionAndRejectCrossScopeTokenUsage() {
        when(storageOperations.initiateChunkedUpload(anyString())).thenReturn("chunk-upload-001");
        when(storageOperations.getPresignedUploadPartUrl(anyString(), eq("chunk-upload-001"), anyInt(), any()))
                .thenAnswer(inv -> {
                    int part = inv.getArgument(2);
                    return PresignedUrl.builder()
                            .url("https://s3.example.com/part/" + part)
                            .expiration(Instant.now().plusSeconds(1800))
                            .headers(Map.of("Host", "s3.example.com", "X-Part", String.valueOf(part)))
                            .build();
                });
        when(storageOperations.listUploadedChunks("chunk-upload-001")).thenReturn(List.of(
                StorageChunkPart.builder().chunkIndex(1).size(5L * 1024 * 1024).etag("e1").build(),
                StorageChunkPart.builder().chunkIndex(3).size(5L * 1024 * 1024).etag("e3").build()
        ));

        try (MockedStatic<SaManager> saManager = mockStatic(SaManager.class);
             MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            mockAdminActor(saManager, loginHelper, 2L, 100L, "alice", Set.of());

            FileUploadInitRequest initReq = new FileUploadInitRequest();
            initReq.setOriginalName("archive.zip");
            initReq.setContentType("application/zip");
            initReq.setFileSize(25L * 1024 * 1024); // >= 20MB -> PRESIGNED_MULTIPART (5 parts)

            FileUploadInitVO initVO = extFileUploadService.initPersonalUpload(initReq);
            assertThat(initVO.getUploadMode()).isEqualTo("PRESIGNED_MULTIPART");
            assertThat(initVO.getTotalParts()).isEqualTo(5);
            assertThat(initVO.getInstantUploaded()).isFalse();

            FileUploadSessionVO sessionVO = extFileUploadService.getPersonalUploadSession(initVO.getUploadToken());
            assertThat(sessionVO.getBizScope()).isEqualTo(ExtFileBizScope.PERSONAL_DROP);
            assertThat(sessionVO.getUploadedParts()).containsExactly(1, 3);
            assertThat(sessionVO.getRemainingPartUrls())
                    .extracting(u -> u.getPartNumber())
                    .containsExactly(2, 4, 5);
            assertThat(sessionVO.getExpireAt()).isEqualTo(initVO.getExpireAt());

            // 跨视角拿个人空间令牌调用后台台账会话查询 -> 拒绝 110004
            TenantContextHolder.setTenantId(2L);
            assertThatThrownBy(() -> extFileUploadService.getUploadSession(initVO.getUploadToken()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.UPLOAD_SESSION_INVALID.getCode());
        }
    }

    @Test
    @DisplayName("confirm 同步验真 SHA-256 拒绝伪造哈希并清理对象，合法秒传经 storage.copy 生成独立对象键一步返回")
    void shouldVerifySha256OnConfirmAndPerformScopedCopyInstantUpload() {
        when(storageOperations.getPresignedUploadUrl(any(PresignedUploadRequest.class)))
                .thenReturn(PresignedUrl.builder()
                        .url("https://s3.example.com/single")
                        .expiration(Instant.now().plusSeconds(1800))
                        .headers(Map.of("Content-Type", "image/png"))
                        .build());
        when(storageOperations.getMetadata(anyString())).thenAnswer(inv -> StorageObject.builder()
                .path(inv.getArgument(0))
                .size((long) VALID_PNG_BYTES.length)
                .contentType("image/png")
                .etag("etag-png")
                .build());
        when(storageOperations.download(anyString(), anyLong(), anyLong()))
                .thenAnswer(inv -> new ByteArrayInputStream(VALID_PNG_BYTES));
        when(storageOperations.calculateHash(anyString(), eq(HashAlgorithm.SHA256)))
                .thenReturn(VALID_SHA256);

        try (MockedStatic<SaManager> saManager = mockStatic(SaManager.class);
             MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            mockAdminActor(saManager, loginHelper, 2L, 100L, "alice", Set.of());

            // 1. 伪造哈希在 confirm 时必须被拒绝 110006 并删除物理对象
            FileUploadInitRequest forgedReq = new FileUploadInitRequest();
            forgedReq.setOriginalName("shot.png");
            forgedReq.setContentType("image/png");
            forgedReq.setFileSize((long) VALID_PNG_BYTES.length);
            forgedReq.setContentSha256("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff");
            FileUploadInitVO forgedInit = extFileUploadService.initPersonalUpload(forgedReq);

            FileUploadConfirmRequest confirmReq = new FileUploadConfirmRequest();
            confirmReq.setUploadToken(forgedInit.getUploadToken());
            assertThatThrownBy(() -> extFileUploadService.confirmPersonalUpload(confirmReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.UPLOAD_CONFIRM_FAILED.getCode());
            verify(storageOperations).delete(forgedInit.getObjectKey());

            // 2. 命中本人已验真源记录 -> storage.copy 生成全新独立对象键一步秒传
            ExtFile existingSource = new ExtFile();
            existingSource.setId(501L);
            existingSource.setTenantId(2L);
            existingSource.setObjectKey("private/2/2026/12/30/source.png");
            existingSource.setEtag("etag-png");
            existingSource.setFileExt("png");
            when(extFileMapper.selectOne(any())).thenReturn(existingSource);
            when(storageOperations.copy(eq("private/2/2026/12/30/source.png"), anyString())).thenReturn(true);
            when(extFileMapper.insert(any(ExtFile.class))).thenAnswer(inv -> {
                ExtFile inserted = inv.getArgument(0);
                inserted.setId(502L);
                return 1;
            });

            FileUploadInitRequest dedupReq = new FileUploadInitRequest();
            dedupReq.setOriginalName("copy-shot.png");
            dedupReq.setContentType("image/png");
            dedupReq.setFileSize((long) VALID_PNG_BYTES.length);
            dedupReq.setContentSha256(VALID_SHA256);

            FileUploadInitVO instantVO = extFileUploadService.initPersonalUpload(dedupReq);
            assertThat(instantVO.getInstantUploaded()).isTrue();
            assertThat(instantVO.getFile()).isNotNull();
            assertThat(instantVO.getFile().getId()).isEqualTo(502L);
            assertThat(instantVO.getFile().getContentSha256()).isEqualTo(VALID_SHA256);
            assertThat(instantVO.getFile().getBizScope()).isEqualTo(ExtFileBizScope.PERSONAL_DROP);
            assertThat(instantVO.getObjectKey()).isNotEqualTo(existingSource.getObjectKey());
        }
    }

    @Test
    @DisplayName("个人空间严禁删除后台 LEDGER 或他人文件（110016），租户未开通套餐拦截 403")
    void shouldGuardPersonalSpaceDeleteBoundaryAndTenantPackageGate() {
        try (MockedStatic<SaManager> saManager = mockStatic(SaManager.class);
             MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            mockAdminActor(saManager, loginHelper, 2L, 100L, "alice", Set.of());

            ExtFile ledgerOwnedByMe = new ExtFile();
            ledgerOwnedByMe.setId(601L);
            ledgerOwnedByMe.setObjectKey("private/2/ledger.pdf");
            ledgerOwnedByMe.setUploadUserId(100L);
            ledgerOwnedByMe.setBizScope(ExtFileBizScope.LEDGER);
            when(extFileMapper.selectList(any())).thenReturn(List.of(ledgerOwnedByMe));

            assertThatThrownBy(() -> extFileService.deleteMyFiles("601"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.FILE_PERSONAL_SCOPE_FORBIDDEN.getCode());

            // 租户未开通 file 套餐 -> 拦截 403
            when(remoteExtensionService.resolveTenantGrantedExtensions(eq(3L), eq(List.of("file"))))
                    .thenReturn(List.of());
            mockAdminActor(saManager, loginHelper, 3L, 200L, "bob", Set.of());
            assertThatThrownBy(() -> extFileService.pageMyFiles(null))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.FORBIDDEN.getCode());
        }
    }

    @Test
    @DisplayName("受控外链覆盖参数校验、管理台零明文泄漏、5次错锁15分、原子限次、3m附件下载与删人自动撤销")
    void shouldEnforceControlledFileShareLifecycleBruteForceLockAndUserDeletedCleanup() {
        ExtFile myFile = new ExtFile();
        myFile.setId(701L);
        myFile.setTenantId(2L);
        myFile.setOriginalName("proposal.pdf");
        myFile.setObjectKey("private/2/2026/12/30/proposal.pdf");
        myFile.setFileSize(2048L);
        myFile.setFileExt("pdf");
        myFile.setBizScope(ExtFileBizScope.PERSONAL_DROP);
        myFile.setUploadUserId(100L);

        try (MockedStatic<SaManager> saManager = mockStatic(SaManager.class);
             MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            mockAdminActor(saManager, loginHelper, 2L, 100L, "alice", Set.of("ext:file:share:manage"));
            when(extFileMapper.selectOne(any())).thenReturn(myFile);

            // 1. 超过有效期上限 / 申请永不过期拦截 110015
            FileShareCreateRequest permanentReq = new FileShareCreateRequest();
            permanentReq.setFileId(701L);
            permanentReq.setPermanent(true);
            assertThatThrownBy(() -> extFileShareService.createMyShare(permanentReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.FILE_SHARE_INVALID_PARAMS.getCode());

            FileShareCreateRequest tooLongReq = new FileShareCreateRequest();
            tooLongReq.setFileId(701L);
            tooLongReq.setExpireDays(31);
            assertThatThrownBy(() -> extFileShareService.createMyShare(tooLongReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.FILE_SHARE_INVALID_PARAMS.getCode());

            // 2. 合法创建并验证管理台列表隐藏明文提取码
            ExtFileShare storedShare = new ExtFileShare();
            storedShare.setId(801L);
            storedShare.setTenantId(2L);
            storedShare.setFileId(701L);
            storedShare.setShareCode("AbCdEf234567");
            storedShare.setExtractCodeEnc("K9M2");
            storedShare.setHasExtractCode(1);
            storedShare.setExpireTime(LocalDateTime.now().plusDays(7));
            storedShare.setMaxDownloads(1);
            storedShare.setDownloadCount(0);
            storedShare.setStatus(ExtFileShareStatus.CODE_ACTIVE);
            storedShare.setCreatorUserId(100L);
            storedShare.setCreatorUserName("alice");

            Page<ExtFileShare> mockPage = new Page<>(1, 10);
            mockPage.setRecords(List.of(storedShare));
            mockPage.setTotal(1);
            when(extFileShareMapper.selectPage(any(), any())).thenReturn(mockPage);
            when(extFileMapper.selectList(any())).thenReturn(List.of(myFile));

            TenantContextHolder.setTenantId(2L);
            PageResult<FileShareVO> adminPage = extFileShareService.pageAdminShares(new FileSharePageQueryRequest());
            assertThat(adminPage.getRecords()).hasSize(1);
            assertThat(adminPage.getRecords().getFirst().getHasExtractCode()).isTrue();
            assertThat(adminPage.getRecords().getFirst().getExtractCode()).isNull();

            PageResult<FileShareVO> myPage = extFileShareService.pageMyShares(new FileSharePageQueryRequest());
            assertThat(myPage.getRecords().getFirst().getExtractCode()).isEqualTo("K9M2");

            // 3. 公开脱敏元信息与 5 次错码防爆破锁定 110014
            when(extFileShareMapper.selectOne(any())).thenReturn(storedShare);
            FileSharePublicMetaVO metaVO = extFileShareService.getPublicShareMeta("AbCdEf234567");
            assertThat(metaVO.getOriginalName()).isEqualTo("proposal.pdf");
            assertThat(metaVO.getHasExtractCode()).isTrue();
            assertThat(metaVO.getAvailable()).isTrue();

            FileShareAccessRequest wrongReq = new FileShareAccessRequest();
            wrongReq.setExtractCode("0000");
            for (int i = 1; i <= 4; i++) {
                assertThatThrownBy(() -> extFileShareService.accessPublicShare("AbCdEf234567", wrongReq, "203.0.113.10"))
                        .isInstanceOf(BusinessException.class)
                        .extracting(ex -> ((BusinessException) ex).getCode())
                        .isEqualTo(ExtFileResultCode.FILE_SHARE_EXTRACT_CODE_INVALID.getCode());
            }
            assertThatThrownBy(() -> extFileShareService.accessPublicShare("AbCdEf234567", wrongReq, "203.0.113.10"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.FILE_SHARE_LOCKED.getCode());

            // 4. 其他 IP 正确输入提取码触发原子扣次，首次成功签发 3m 强制 attachment 链接，第二次超限拦截 110012
            AtomicInteger atomicSeq = new AtomicInteger(0);
            when(extFileShareMapper.incrementDownloadCountAtomically(eq(2L), eq(801L), any()))
                    .thenAnswer(inv -> atomicSeq.incrementAndGet() == 1 ? 1 : 0);
            when(storageOperations.getPresignedUrl(any(PresignedDownloadRequest.class)))
                    .thenAnswer(inv -> {
                        PresignedDownloadRequest dlReq = inv.getArgument(0);
                        assertThat(dlReq.getDuration()).isEqualTo(Duration.ofMinutes(3));
                        assertThat(dlReq.getResponseContentDisposition()).startsWith("attachment;");
                        return PresignedUrl.builder()
                                .url("https://s3.example.com/share/download")
                                .expiration(Instant.now().plusSeconds(180))
                                .build();
                    });

            FileShareAccessRequest okReq = new FileShareAccessRequest();
            okReq.setExtractCode("K9M2");
            FileShareAccessVO accessVO = extFileShareService.accessPublicShare("AbCdEf234567", okReq, "203.0.113.11");
            assertThat(accessVO.getDownloadUrl()).isEqualTo("https://s3.example.com/share/download");
            assertThat(accessVO.getRemainingDownloads()).isZero();

            assertThatThrownBy(() -> extFileShareService.accessPublicShare("AbCdEf234567", okReq, "203.0.113.11"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtFileResultCode.FILE_SHARE_DOWNLOAD_LIMIT_EXCEEDED.getCode());

            // 5. 离职删人事件自动撤销外链但不删除企业台账附件
            new ExtFileUserDeletedListener(extFileShareService).onUserDeleted(
                    UserDeletedEvent.builder().tenantId(2L).userIds(List.of(100L)).build()
            );
            verify(extFileShareMapper).revokeActiveSharesByCreator(eq(2L), eq(100L), any(), eq("SYSTEM"));
            verify(extFileMapper, never()).delete(any());
        }
    }

    @Test
    @DisplayName("ExtFileGlobalSearchProvider 强锁 ownerTenantId 与套餐/权限边界并返回合规深链")
    void shouldProvideGlobalSearchHitsLockedToOwnerTenantAndPermissions() {
        ExtFileGlobalSearchProvider provider = new ExtFileGlobalSearchProvider(extFileMapper, accessControlSupport);
        assertThat(provider.getCategory()).isEqualTo(SolidGlobalSearchCategories.FILE);

        SolidGlobalSearchContext enabledCtx = new SolidGlobalSearchContext(
                2L, 99L, 100L, Set.of("ext:file:list"), Set.of("file")
        );
        assertThat(provider.isEnabledFor(enabledCtx)).isTrue();

        SolidGlobalSearchContext disabledExtCtx = new SolidGlobalSearchContext(
                2L, 2L, 100L, Set.of("ext:file:list"), Set.of("notice")
        );
        assertThat(provider.isEnabledFor(disabledExtCtx)).isFalse();

        ExtFile file = new ExtFile();
        file.setId(901L);
        file.setOriginalName("季度财务汇报.pdf");
        file.setFileExt("pdf");
        file.setFileSize(1024L * 512L);
        file.setBizScope(ExtFileBizScope.PERSONAL_DROP);
        file.setCreateTime(LocalDateTime.of(2026, 12, 30, 9, 0));
        Page<ExtFile> hitPage = new Page<>(1, 5, false);
        hitPage.setRecords(List.of(file));
        when(extFileMapper.selectPage(any(), any())).thenReturn(hitPage);

        List<SolidGlobalSearchHit> hits = provider.search(new SolidGlobalSearchQuery(
                2L, 99L, 100L, Set.of(), "财务", 5
        ));
        assertThat(hits).hasSize(1);
        assertThat(hits.getFirst().category()).isEqualTo(SolidGlobalSearchCategories.FILE);
        assertThat(hits.getFirst().id()).isEqualTo("901");
        assertThat(hits.getFirst().badge()).isEqualTo("个人快传");
        assertThat(hits.getFirst().bizUrl()).isEqualTo("/ext/file?fileId=901");
    }

    private static void verifyFlywayDialect(String jdbcUrl, String location) {
        DriverManagerDataSource ds = new DriverManagerDataSource(jdbcUrl, "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS sys_menu (
                    id BIGINT NOT NULL PRIMARY KEY,
                    parent_id BIGINT NOT NULL,
                    menu_type VARCHAR(1) NOT NULL,
                    title VARCHAR(64) NOT NULL,
                    name VARCHAR(64),
                    path VARCHAR(255),
                    component VARCHAR(255),
                    redirect VARCHAR(255),
                    perms VARCHAR(100),
                    icon VARCHAR(100),
                    sort INT NOT NULL,
                    visible INT NOT NULL,
                    status INT NOT NULL,
                    keep_alive INT NOT NULL,
                    is_external INT NOT NULL,
                    platform_only INT NOT NULL,
                    create_by VARCHAR(64) NOT NULL,
                    create_time TIMESTAMP NOT NULL,
                    update_by VARCHAR(64) NOT NULL,
                    update_time TIMESTAMP NOT NULL,
                    deleted BIGINT NOT NULL DEFAULT 0
                )
                """);

        Flyway flyway = Flyway.configure()
                .dataSource(ds)
                .locations(location)
                .table("flyway_schema_history_ext_file")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load();
        flyway.migrate();
        MigrateResult secondRun = flyway.migrate();
        assertThat(secondRun.migrationsExecuted).isZero();

        Integer shareTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'ext_file_share'",
                Integer.class
        );
        assertThat(shareTableCount).isEqualTo(1);

        Integer newColsCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE LOWER(table_name) = 'ext_file' AND LOWER(column_name) IN ('content_sha256', 'biz_scope')",
                Integer.class
        );
        assertThat(newColsCount).isEqualTo(2);

        String sharePerm = jdbc.queryForObject(
                "SELECT perms FROM sys_menu WHERE id = 51005",
                String.class
        );
        assertThat(sharePerm).isEqualTo("ext:file:share:manage");
    }

    private static void mockAdminActor(
            MockedStatic<SaManager> saManager,
            MockedStatic<LoginHelper> loginHelper,
            Long ownerTenantId,
            Long userId,
            String username,
            Set<String> permissions
    ) {
        SaTokenContext ctx = mock(SaTokenContext.class);
        lenient().when(ctx.isValid()).thenReturn(true);
        saManager.when(SaManager::getSaTokenContext).thenReturn(ctx);

        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(userId))
                .tenantId(String.valueOf(ownerTenantId))
                .userAccount(username)
                .userName(username)
                .permissions(permissions)
                .build();
        loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
        loginHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(userId);
        loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE))
                .thenReturn(String.valueOf(ownerTenantId));
        loginHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }
}
