# ADR-0010: 文件中心（`ext-file`）不可变附件台账、原始流分片代理与四步 Fail-Closed 安全闸决策

- **状态**：`Accepted`
- **日期**：`2026-12-04`
- **作者**：Ateng
- **关联模块**：`ateng-solid-ext-file`、`ateng-solid-system`、`ateng-solid-bootstrap`、`ateng-solid-cloud-system`、`ateng-solid-cloud-gateway`
- **关联上游与全端约束**：[根仓 ADR-0005（可插拔扩展模型）](../../../docs/adr/0005-kernel-plus-pluggable-extensions.md) · [`atengk/ateng-boot#1198` (`B35`)](https://github.com/atengk/ateng-boot/issues/1198) · [`atengk/ateng-boot#1200` (`B40`)](https://github.com/atengk/ateng-boot/issues/1200) · [`atengk/ateng-solid#134`](https://github.com/atengk/ateng-solid/issues/134)

---

## 1. 背景与难以逆转的约束

作为第二阶段 Wave 1 首个真实业务扩展，`ateng-solid-ext-file` 需同时承载面向公有云/内网 S3（RustFS）与封闭本地磁盘的百兆级附件上传、公私分层外链访问以及高安全边界。该领域存在三类一旦外放表结构、存储路径或协议契约后极难低成本推翻的架构分叉：

1. **台账可变性与内容寻址去重分叉**：若允许已落库附件修改元数据、在线切换 `PRIVATE ↔ PUBLIC` 或基于客户端/服务端 `sha256` 做跨记录内容寻址秒传，就会引入对象跨前缀搬迁撕裂历史外链、跨租户物理引用计数竞态与删除垃圾回收（GC）复杂度；
2. **大文件上传代理通道与全局 Multipart 防线分叉**：放宽全局 `spring.servlet.multipart.max-file-size`（当前锁定 `5MB`）或启用底座内置本地上传端点，会直接把业务服务端暴露在 OOM 与无业务归属绕过风险下；而浏览器预签名直传若强依赖 `Access-Control-Expose-Headers: ETag` 或直接传递固定 `domain`，在默认私有桶、Docker 内网部署与宽松 CORS 环境下均易失灵；
3. **直传伪造与内核头像安全耦合分叉**：内核 `AvatarStorageHelper` 原先注入全局 `StorageGuard` Bean，一旦为通用附件中心放宽全局白名单与容量至 `500MB`，用户头像上传防线会被同步击穿；同时前端直传绕过后端控制器，若缺乏原子防重与头部魔数核验，可执行程序或 HTML 改名图片后缀将直接落入存储桶造成存储型 XSS。

---

## 2. 核心架构决策

### 2.1 不可变附件台账与禁用内容寻址去重
- **决策**：`ext_file` 建为**不可变附件台账**（仅支持新增确认与逻辑删后异步物理清理，**不提供更新接口、不设 `ext:file:update` 权限、禁止在线切换 `PRIVATE ↔ PUBLIC`**）；每条记录独占唯一物理对象键 `{private|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}`，**不设 `sha256` 列，不提供内容寻址秒传与跨记录引用计数**；`upload_user_name` 在落库时快照冗余，零跨模块 JOIN 或 RPC。
- **核心依据**：彻底规避对象在 `private/` 与 `public/` 前缀间搬迁导致外链失效，以及跨租户引用计数带来的并发删锁与孤儿垃圾回收复杂度；附件需变更内容或访问级别时，按“删旧传新”显式重建。

### 2.2 内核头像独立守卫解耦与访问链接降级策略
- **决策**：
  1. **内核头像硬隔离**：`AvatarStorageHelper` 彻底剥离对容器全局 `StorageGuard` Bean 的依赖，内部永久锁定 `2MB` 上限、`[jpg, jpeg, png, webp]` 白名单与魔数校验（随内核永久保留，不因扩展裁剪回退）；全局 `ateng.boot.storage.guard` 放宽为 `500MB` 高危黑名单兜底；
  2. **公开直链降级**：`ext-file` 严格独立配置 `ateng.solid.ext.file.public-base-url`（绝不隐式复用 `ateng.boot.storage.s3.domain`）；`GET /admin/ext/file/{id}/access-url` 与 `text-preview` 统一受 `ext:file:download` 权限保护，仅当 `accessLevel == PUBLIC`、存储驱动非 `local` 且显式配置 `public-base-url` 时返回 `PUBLIC_DIRECT`，其余场景一律自动降级签发短效预签名链接（`PRESIGNED`）并返回精确 `expireAt`。

### 2.3 三态自适应上传、原始二进制流代理与 B40 双端点锁定
- **决策**：由 `POST /admin/ext/file/upload/init` 按驱动与大小（`20MB` 分界、`part-size` 默认 `5MB`）裁决 `PRESIGNED_SINGLE`、`PRESIGNED_MULTIPART` 或 `SERVER_PROXY`：
  1. **`SERVER_PROXY` 原始流代理**：统一经 `PUT /admin/ext/file/upload/proxy/{uploadToken}/{partNumber}`（`Content-Type: application/octet-stream`，禁止标注 `@OperateLog`），服务端以 `expectedPartSize + 1` 有界计数流直读拦截超限/短传流，代理单片上限校验 `<= 8MB`（推荐 `5MB` 对齐前端 Nginx `15m` 载荷），**保持全局 `multipart.max-file-size = 5MB` 与 `ateng.boot.storage.local.upload-endpoint-enabled = false` 不可动摇**；Cloud 网关为 `/admin/ext/file/**` 单设独立路由 `solid-ext-file` 并覆写 `response-timeout: 60000`；
  2. **S3 独立公网预签名端点（`B40`）**：通过通用对象存储变量 `SOLID_S3_PRESIGN_ENDPOINT` 透传 `presignEndpoint` 并锁入 `contentLength`（响应头不返浏览器 Forbidden Header `Content-Length`），同时将该变量保留在通用存储段（扩展物理裁剪后仍保留服务头像预签名）。

### 2.4 会话强绑定与 `confirm` 四步 Fail-Closed 安全闸
- **决策**：
  1. **高可用会话**：启用 Redis 时 `FileUploadSessionStore` 强制走分布式 Hash + Lua 原子抢占（`2h` TTL），Redis 异常直接 Fail-Closed 抛 `110008`（严禁静默退回单机内存造成多副本状态撕裂）；会话强绑定发起时**工作租户视角 `tenantId` 与 `userId`**，跨租户观察态切换立即令旧 `uploadToken` 失效（`110004`）；
  2. **四步 Fail-Closed 安全闸**：`POST /admin/ext/file/upload/confirm` 原子抢占确认态后依次执行：① 归属核验 → ② 分片调用 `completeChunkedUpload`（由 S3 服务端主动 `listParts` 合并，**免除对浏览器响应暴露 `ETag` CORS 头的依赖**）→ ③ `getMetadata` 真实落盘字节核对 → ④ Range 读取 `0 ~ min(actualSize, 8192)` 前 `8KB` 魔数与脚本头嗅探（防全文件拉取 OOM）。第 ② 步至落库任一环节失败均立即物理删除对象或中止分片并销毁会话。

---

## 3. 备选方案与权衡

| 维度 | 被放弃备选方案 | 放弃原因 |
| :--- | :--- | :--- |
| **秒传与去重** | 基于 `sha256` 建内容寻址物理对象池 + 引用计数 | 跨租户对象共享会引入复杂并发引用计数与异步 GC 竞态，且违背 `private/{tenantId}/` 租户物理隔离目标 |
| **访问级别变更** | 支持编辑接口在线将 `PRIVATE` 切换为 `PUBLIC` | 需跨存储前缀复制删除对象，易与在途链接、事务回滚或 CDN 缓存产生状态撕裂 |
| **内网/本地上传** | 放宽全局 `5MB` Multipart 或打开底座本地匿名上传口 | 放大全局内存溢出与越权上传攻击面；采用 `application/octet-stream` 分片流仅影响单一扩展端点 |
| **S3 分片合并** | 前端收集每个分片响应 `ETag` 传回后端合并 | 强依赖对象存储 CORS `ExposeHeaders: ETag`，私有部署与部分兼容网关常因漏配导致大文件上传整体失败 |
| **直传内容校验** | 仅校验文件名后缀，或将完整百兆文件拉回 JVM 内存检测 | 仅查后缀无法防改名脚本 XSS；全文件回拉会导致高并发 OOM，`0~8KB` Range 嗅探兼顾安全与恒定低内存开销 |

---

## 4. 关联后果与约束

1. **对上层调用方**：管理端与未来新终端（`mp`/`app`/`portal-web`）不得依赖“文件原地改名/切公私”语义；链接消费方须显式兼容 `FileAccessUrlVO` 的 `PUBLIC_DIRECT` 与限时 `PRESIGNED` 降级分支。
2. **对运维与脚手架裁剪**：`SOLID_S3_PRESIGN_ENDPOINT` 属于通用存储基线变量，执行 `customize.sh --mode full` 剪除 `ext-file` 时不得删除该变量及内核头像独立守卫。
3. **模块架构守卫**：扩展包受 `ArchitectureGuardTest` 规则 18 强制约束，禁止反向依赖 `system` 实现、`auth` 与 `security`。

---

## 5. 演进注记

### 2026-12-30 · 第五阶段 `Spec 13A` 修订（服务端验真复制秒传、个人快传作用域与受控外链）

为支撑跨平台桌面工作台的大文件秒传、截屏快传与受控外链能力，对 §2.1 做出受控增量修订（仍坚守「不可变元数据」「禁止在线切 `PRIVATE↔PUBLIC`」与「每条记录独占唯一物理对象键、零跨记录引用计数」三条核心不变量）：

1. **同租户服务端验真复制秒传与防 Hash-Oracle 窃密**：`ext_file` 增量新增 `content_sha256` 列。为防止客户端伪造哈希引发同租户跨人内容投毒，同时避免 500MB 超大对象同步计算哈希击穿网关 `60s` 超时，`confirm` 阶段仅对体积不超过可配阈值（默认 `50MB`）的文件同步调用 `StorageOperations#calculateHash(SHA256)` 验真落库，超大文件交由受管异步任务回填（回填前不参与秒传）；为防止无下载权用户仅凭已知哈希通过秒传窃取他人 `PRIVATE` 机密文件，个人空间 `/my/upload/init` 查重严格限定 `upload_user_id == 当前登录人 OR access_level == 'PUBLIC'`，后台 `/upload/init` 仅在调用人同时持有 `ext:file:download` 时放开同租户 `LEDGER` 查重（否则同个人空间收敛）。命中后在 `init` 内经 `storage.copy(srcKey, newKey)` 生成独立物理对象键并完成合规校验入库，通过 `FileUploadInitVO` 增量字段 `instantUploaded = true` + `file` 一步返还，彻底消除跨记录引用计数与删错竞态。
2. **个人快传作用域（`PERSONAL_DROP`）**：`ext_file` 增量引入 `biz_scope`（`LEDGER` / `PERSONAL_DROP`）与 `(tenant_id, upload_user_id, create_time)` 索引；`/admin/ext/file/my/**` 仅需 `@SaCheckLogin`，强锁定登录人归属租户（`ownerTenantId`）与本人记录且仅允许自删 `PERSONAL_DROP`，租户文件管理员在后台台账仍具备全租户合规可见与清理权；同步补齐运行期 `RemoteExtensionService` 租户套餐复核与 `UserDeletedEvent` 自动撤销离职人员有效外链。
3. **受控外链分享（`ext_file_share`）**：作为独立无软删审计表（`ACTIVE` / `REVOKED`）挂载于 `ext-file`，采用 12 位安全随机短码、默认有效期 `7d` / 上限 `30d`（默认禁永不过期）、可选 4~8 位 `@FieldEncrypt` 提取码与可选 `1~10000` 下载次数上限；源文件逻辑删除后外链即时失效，匿名公开入口 `/public/ext/file/share/**` 走网关 `anonymous-only-paths` + 加解密/验签排除 + IP 限流与提取码防爆破锁，核验通过后签发 `3m` 强制 `attachment` 预签名链接，并由 DB 原子条件更新防并发超次下载。
