# ateng-solid-ext-file 文件与附件管理中心扩展模块

> 一句话定位：Wave 1 可插拔业务扩展（路由前缀 `/admin/ext/file/**`，业务错误码段 `110000~110999`，独立 Flyway 模块 `ext_file`），提供租户隔离的不可变附件台账、三态自适应上传协议、四步 Fail-Closed 安全闸、纯文本安全预览及公开直链降级分发；严格受 `ateng.solid.ext.file.enabled=true`（默认 `false`）条件守卫，零耦合系统核心实现与头像守卫。

---

## 0. 对外契约、安全引擎与端点全景速查

| 能力域 | 产物 / 入口 | 核心端点 / SPI / 配置键 | 核心输入 / 输出与边界约定 | 锚定验证测试 (`*Test.java`) |
| :--- | :--- | :--- | :--- | :--- |
| 台账检索、详情与删除 | [`ExtFileController`](./src/main/java/io/github/atengk/solid/ext/file/controller/ExtFileController.java)<br/>[`ExtFileService`](./src/main/java/io/github/atengk/solid/ext/file/service/ExtFileService.java) | `GET /admin/ext/file/page` (`ext:file:list`)<br/>`GET /admin/ext/file/{id}` (`ext:file:list`)<br/>`DELETE /admin/ext/file/{ids}` (`ext:file:delete`, `@OperateLog`) | 分页按 `tenant_id` 隔离且不预签 URL；支持 `originalName`/`accessLevel`/`fileCategory`/`bizType`/`uploadUserName`/`beginTime`/`endTime`；批量删除限制 `1~100`（默认 `50`），任一越权/缺失即整批拒绝 `110001`，事务提交后调用 `StorageOperations.deleteBatchAfterCommit` 异步删对象 | [`ExtFileLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtFileLifecycleAndApiIntegrationTest.java)<br/>[`CloudSystemExtFileEnabledIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtFileEnabledIntegrationTest.java) |
| 访问外链与纯文本预览 | [`ExtFileController`](./src/main/java/io/github/atengk/solid/ext/file/controller/ExtFileController.java)<br/>[`ExtFileAccessUrlSupport`](./src/main/java/io/github/atengk/solid/ext/file/support/ExtFileAccessUrlSupport.java) | `GET /admin/ext/file/{id}/access-url` (`ext:file:download`)<br/>`GET /admin/ext/file/{id}/text-preview` (`ext:file:download`) | `disposition` 仅支持 `attachment`（默认）或 `inline`；仅 `PUBLIC` + 非 `local` 存储 + 显式配置 `public-base-url` 时返回永久 `PUBLIC_DIRECT`，其余一律安全降级为 `PRESIGNED`；纯文本预览仅放行 `txt/csv/md/json` 且体积 `<= text-preview-max-size`（默认 `2MB`，上限 `10MB`） | [`ExtFileLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtFileLifecycleAndApiIntegrationTest.java)<br/>[`CloudGatewayExtFileRouteIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtFileRouteIntegrationTest.java) |
| 三态自适应上传协议 | [`ExtFileUploadController`](./src/main/java/io/github/atengk/solid/ext/file/controller/ExtFileUploadController.java)<br/>[`ExtFileUploadService`](./src/main/java/io/github/atengk/solid/ext/file/service/ExtFileUploadService.java)<br/>[`ExtFileUploadSupport`](./src/main/java/io/github/atengk/solid/ext/file/support/ExtFileUploadSupport.java) | `POST /admin/ext/file/upload/init` (`ext:file:upload`, `@RateLimiter` USER `60/60s`)<br/>`PUT /admin/ext/file/upload/proxy/{uploadToken}/{partNumber}` (`ext:file:upload`, `application/octet-stream`)<br/>`POST /admin/ext/file/upload/confirm` (`ext:file:upload`, `@RateLimiter` USER `60/60s`, `@OperateLog`)<br/>`POST /admin/ext/file/upload/abort` (`ext:file:upload`) | 根据 `upload-mode`、`storage.type` 与 `fileSize` 裁决 `PRESIGNED_SINGLE` / `PRESIGNED_MULTIPART` / `SERVER_PROXY`；对象键规范为 `{private\|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}`；代理端点显式禁标 `@OperateLog` 并由 [`ExactLengthInputStream`](./src/main/java/io/github/atengk/solid/ext/file/support/ExactLengthInputStream.java) 严控字节数 | [`ExtFileUploadProtocolIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtFileUploadProtocolIntegrationTest.java)<br/>[`CloudSystemExtFileAssemblyIntegrationTest`](../ateng-solid-cloud/ateng-solid-cloud-system/src/test/java/io/github/atengk/solid/cloud/system/CloudSystemExtFileAssemblyIntegrationTest.java) |
| 独立安全守卫与会话存储 | [`ExtFileSecurityGuard`](./src/main/java/io/github/atengk/solid/ext/file/support/ExtFileSecurityGuard.java)<br/>[`DefaultFileUploadSessionStore`](./src/main/java/io/github/atengk/solid/ext/file/session/DefaultFileUploadSessionStore.java) | `ateng.solid.ext.file.allowed-extensions`<br/>`ateng.solid.ext.file.session-ttl`<br/>`ateng.boot.redis.enabled` | 启动期 Fail-Fast 拦截 30+ 高危扩展名（`svg/html/js/sh/exe` 等）；`confirm` 阶段区间读前 `8KB` 头部执行魔数与伪装脚本嗅探；Redis 启用时走 [`RedisFileUploadSessionStore`](./src/main/java/io/github/atengk/solid/ext/file/session/RedisFileUploadSessionStore.java)（Lua 原子抢占 + 异常 Fail-Closed `110008`），无 Redis 时退回有界内存会话 | [`SolidExtFilePropertiesTest`](./src/test/java/io/github/atengk/solid/ext/file/properties/SolidExtFilePropertiesTest.java)<br/>[`ExtFileUploadProtocolIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtFileUploadProtocolIntegrationTest.java) |
| 自动装配、Flyway 与扩展描述符 | [`ExtFileAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/file/autoconfigure/ExtFileAutoConfiguration.java)<br/>[`SolidExtFileProperties`](./src/main/java/io/github/atengk/solid/ext/file/properties/SolidExtFileProperties.java) | `ateng.solid.ext.file.enabled`<br/>`FlywayModuleRegistration` (`ext_file`)<br/>`SolidExtensionDescriptor` (`file`) | 受 `@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")` 守卫；注册独立 MySQL/PostgreSQL 迁移历史表 `flyway_schema_history_ext_file` 与菜单种子 `51000~51004`；声明登录前不可见、双态可用、多租户套餐门控 | [`ExtFileLifecycleAndApiIntegrationTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ExtFileLifecycleAndApiIntegrationTest.java)<br/>[`CloudGatewayExtFileContractTest`](../ateng-solid-cloud/ateng-solid-cloud-gateway/src/test/java/io/github/atengk/solid/cloud/gateway/CloudGatewayExtFileContractTest.java)<br/>[`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) |

---

## 1. 模块定位与依赖边界

- **严格编译隔离**：本模块仅依赖 `ateng-solid-common`、`ateng-solid-system-api` 及必需的 `ateng-boot-{web,mybatis-plus,satoken,storage}`（`ateng-boot-flyway` 与 `ateng-boot-redis` 为 `<optional>true</optional>`），**严禁反向依赖** `ateng-solid-system`、`ateng-solid-auth`、`ateng-solid-security` 或任何启动壳与 Cloud/Dubbo 依赖（由 [`ArchitectureGuardTest`](../ateng-solid-bootstrap/src/test/java/io/github/atengk/solid/ArchitectureGuardTest.java) 规则 18 硬守卫）。
- **双层可选（编译期裁剪 + 运行期开关）**：
  - **运行期开关**：`ateng.solid.ext.file.enabled` 默认 `false`（对应环境变量 `SOLID_EXT_FILE_ENABLED`）。关闭时本模块全部控制器、服务、独立 Flyway 迁移与扩展描述符均不装配，接口返回 `404`；开启并切回关闭态后系统内核零回归。
  - **编译期裁剪**：支持通过工作区 `customize.sh --extensions none` 按 `# === EXT:FILE_DEP/CFG/COMPOSE ===` 围栏与扩展清单整体剥离。
- **双态同源共享**：单体宿主 `ateng-solid-bootstrap` 与微服务系统壳 `ateng-solid-cloud-system` 均复用同一份扩展模块；Cloud 网关壳 `ateng-solid-cloud-gateway` 在默认路由与 Nacos `gateway-routes.json` 中为 `/admin/ext/file/**` 预置 `solid-ext-file` 独立路由（`response-timeout: 60000`）。

---

## 2. 核心架构与流转状态机

```mermaid
flowchart TD
    INIT["POST /admin/ext/file/upload/init<br/>白名单校验 + 生成对象键 + 写上传会话"] --> MODE{"裁决 uploadMode<br/>(storage.type / upload-mode / fileSize)"}

    MODE -->|"local 或 SERVER_PROXY"| PROXY["PUT /admin/ext/file/upload/proxy/{token}/{part}<br/>ExactLengthInputStream 有界流分片代理"]
    MODE -->|"S3 且 < 20MB"| PS["PRESIGNED_SINGLE<br/>浏览器直传 S3 预签名 PUT URL"]
    MODE -->|"S3 且 >= 20MB"| PM["PRESIGNED_MULTIPART<br/>浏览器并发直传 1..N 分片预签名 URL"]

    PROXY & PS & PM -->|"上传完成"| CONFIRM["POST /admin/ext/file/upload/confirm<br/>1.Lua 原子抢占 CONFIRMING<br/>2.服务端 listParts+completeChunkedUpload<br/>3.核对真实落盘字节一致<br/>4.区间读前 8KB 魔数与伪装脚本嗅探<br/>5.落库 ext_file 不可变台账"]
    PROXY & PS & PM -->|"用户取消/切租户"| ABORT["POST /admin/ext/file/upload/abort<br/>中止分片 + 清理对象 + 销毁会话"]

    CONFIRM --> ACCESS["GET /admin/ext/file/{id}/access-url<br/>?disposition=attachment|inline"]
    ACCESS --> PUB{"accessLevel == PUBLIC<br/>且 非 local<br/>且 public-base-url 非空?"}
    PUB -->|"是"| DIRECT["返回永久直链 PUBLIC_DIRECT<br/>{public-base-url}/{objectKey}"]
    PUB -->|"否 (含所有 PRIVATE)"| SIGN["安全降级返回短效 PRESIGNED<br/>expireAt (access-url-ttl 默认 15m)"]
```

---

## 3. 核心能力实现（配置 · 调用 · 边界闭环）

### 3.1 不可变附件台账、独立 Flyway 与多租户隔离

1. **数据库表与独立迁移脚本**：
   - MySQL 8.x & H2 MySQL 脚本：[`mysql/V1.0.0__ext_file_init.sql`](./src/main/resources/db/migration/ext_file/mysql/V1.0.0__ext_file_init.sql)
   - PostgreSQL 15+ 脚本：[`postgresql/V1.0.0__ext_file_init.sql`](./src/main/resources/db/migration/ext_file/postgresql/V1.0.0__ext_file_init.sql)
   - 核心表为 `ext_file`（继承 `BaseLogicEntity` 并实现 `TenantAware<Long>`），同时幂等写入 5 条确定性菜单与按钮权限种子（主键 `51000~51004`，挂载于 `parent_id = 2000` 基础配置目录，`platform_only = 0` 支持租户套餐分配）：
     - `51000`：文件管理（`/ext/file`，视图 `ext/file/index`）
     - `51001`：`ext:file:list` · `51002`：`ext:file:upload` · `51003`：`ext:file:download` · `51004`：`ext:file:delete`
2. **核心业务边界**：
   - 台账入库后**不可变**：模块有意不提供 `PUT/PATCH /admin/ext/file` 编辑接口，也不支持在线切换 `PRIVATE`/`PUBLIC`（避免跨前缀对象搬迁与签名失效）；需要变更必须删除后重传。
   - 所有查询与删除均通过 `TenantContextHolder.runWithTenant(tenantId, ...)` 严格锁定当前工作租户视角（超级管理员跨租户切换后同样归档于目标工作租户 `tenant_id` 下）。
   - `ExtFileAutoConfiguration` 显式声明 `@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")`，避免定制短包名场景下 `@MapperScan` 提前触发屏蔽主库 Mapper 自动扫描。

### 3.2 三态自适应上传协议与有界流服务端代理

1. **专属配置片段（`application-local.example.yml` / `application.yml`）**：

```yaml
ateng:
  solid:
    ext:
      file:
        enabled: ${SOLID_EXT_FILE_ENABLED:false}
        upload-mode: ${SOLID_EXT_FILE_UPLOAD_MODE:AUTO}   # AUTO | SERVER_PROXY
        max-file-size: 500MB
        presigned-single-threshold: 20MB
        part-size: 5MB                                   # >= 5MB；SERVER_PROXY 模式下 <= 8MB
        session-ttl: 2h
        presigned-upload-ttl: 1h                         # 不得超过 session-ttl
```

2. **三态裁决与会话状态流转**：
   - `upload-mode=SERVER_PROXY` 或底层驱动 `storage.type=local` 时，强制走 `SERVER_PROXY`，始终保持 `ateng.boot.storage.local.upload-endpoint-enabled: false` 与全局 `5MB` Multipart 防线不放宽，前端直接 `PUT /admin/ext/file/upload/proxy/{uploadToken}/{partNumber}` 传输原始二进制流（`application/octet-stream`），由 [`ExactLengthInputStream`](./src/main/java/io/github/atengk/solid/ext/file/support/ExactLengthInputStream.java) 校验真实字节数与期望分片大小完全一致（越界或不足立即抛 `110005`）。
   - `AUTO` + `s3` 时，小于 `presigned-single-threshold`（默认 `20MB`）裁决 `PRESIGNED_SINGLE`，大于等于 `20MB` 裁决 `PRESIGNED_MULTIPART` 并一次性签发全部 `1..totalParts` 分片预签名 URL；[`ExtFileUploadSupport.sanitizePresignedHeaders`](./src/main/java/io/github/atengk/solid/ext/file/support/ExtFileUploadSupport.java) 自动剔除 `content-length`、`host`、`connection` 等浏览器禁用请求头。
   - **高可用会话一致性**：上传会话强绑定发起时的 `tenantId` 与 `userId`；启用 Redis 时通过 [`RedisFileUploadSessionStore`](./src/main/java/io/github/atengk/solid/ext/file/session/RedisFileUploadSessionStore.java) 使用 Hash + Lua 原子脚本防止并发重复 `confirm`/`abort`，Redis 故障严格 Fail-Closed 抛出 `110008`（绝不静默降级内存导致多副本状态撕裂）。

### 3.3 四步 Fail-Closed 安全闸与独立守卫

1. **与系统头像防线物理隔离**：[`ExtFileSecurityGuard`](./src/main/java/io/github/atengk/solid/ext/file/support/ExtFileSecurityGuard.java) 在模块内部独立实例化受控 `StorageGuard`，绝不放宽内核头像上传的 `2MB` 容量与安全图片白名单，也不依赖容器全局 `StorageGuardProperties` 放宽规则。
2. **上传确认四步核验（`ExtFileUploadService.confirmUpload`）**：
   1. Lua 原子将会话由 `UPLOADING` 抢占为 `CONFIRMING` 并校验工作租户与操作人一致性（切换租户即返 `110004`）；
   2. 若为多分片模式（`totalParts > 1`），由后端主动调用 `storage.completeChunkedUpload` 完成存储侧列片合并（**免除对浏览器响应暴露 `ETag` CORS 头的强依赖**）；
   3. 调用 `storage.getMetadata` 核对真实落盘字节数与 `init` 声明大小严格一致；
   4. 调用 `storage.download(objectKey, 0L, 8192)` 仅区间读取前 `8KB` 头部执行魔数检查及 `<!doctype html` / `<svg` / `<script` / `<?php` / `<%` 等脚本伪装嗅探（拒绝扩展名伪造攻击并返回 `110002`）。
   - 上述任意一步失败即执行 `cleanupFailedConfirm`：中止未合并分片、删除孤儿对象并清理会话。

### 3.4 访问链接签发、RustFS/S3 CORS 与公开直链配置指引

1. **专属配置片段（含内外网预签名分流与公开直链）**：

```yaml
ateng:
  boot:
    storage:
      type: ${SOLID_STORAGE_TYPE:s3}
      s3:
        # 后端服务内网访问 S3 的地址（如 http://rustfs:9000）
        endpoint: ${SOLID_S3_ENDPOINT:http://YOUR_S3_HOST:9000}
        # 浏览器直传/下载预签名地址；容器内网分流或反代场景填浏览器可达域名，同源直连留空
        presign-endpoint: ${SOLID_S3_PRESIGN_ENDPOINT:}
        bucket: ${SOLID_S3_BUCKET:YOUR_S3_BUCKET}
        access-key: ${SOLID_S3_ACCESS_KEY:YOUR_S3_ACCESS_KEY}
        secret-key: ${SOLID_S3_SECRET_KEY:YOUR_S3_SECRET_KEY}
        region: ${SOLID_S3_REGION:us-east-1}
        path-style: ${SOLID_S3_PATH_STYLE:true}
  solid:
    ext:
      file:
        enabled: ${SOLID_EXT_FILE_ENABLED:true}
        upload-mode: ${SOLID_EXT_FILE_UPLOAD_MODE:AUTO}
        # 公开附件直链根地址（末尾不带 / 与 /public）；留空自动安全降级为 access-url-ttl 短效预签名链接
        public-base-url: ${SOLID_EXT_FILE_PUBLIC_BASE_URL:}
        access-url-ttl: 15m
```

2. **S3 / RustFS 浏览器直传 CORS 前置条件（`upload-mode=AUTO` 时）**：
   - 前端在 `AUTO` 模式下直接向 `presign-endpoint`（未配置时复用 `endpoint`）发起跨域 `PUT` 请求，对象存储 Bucket 必须配置 CORS：
     - `AllowedOrigins`：允许的前端源站（本地开发如 `http://localhost:28000`、`http://localhost:28001`）
     - `AllowedMethods`：`PUT`、`GET`、`HEAD`、`OPTIONS`
     - `AllowedHeaders`：`*`（至少覆盖 `content-type`、`content-length`）
     - `ExposeHeaders`：`ETag`（可选，分片合并已由后端 `listParts` 接管，无强依赖）
   - 若部署环境不允许浏览器直连对象存储或暂未配置 CORS，可将 `upload-mode` 设为 `SERVER_PROXY`（环境变量 `SOLID_EXT_FILE_UPLOAD_MODE=SERVER_PROXY`），全部上传经同源后端中转。
3. **开启 `PUBLIC_DIRECT` 永久公开直链的完整条件**：
   - **步骤 ①（存储侧放行 `public/*` 匿名只读）**：在 RustFS / S3 控制台仅为 Bucket 的 `public/*` 前缀配置匿名 `s3:GetObject` 策略，**严禁将整桶设为公开**以免泄露 `private/*` 私有文件（注意 RustFS 自定义策略要求 `Principal` 为对象数组 `{"AWS": ["*"]}`）：
     ```json
     {
       "Version": "2012-10-17",
       "Statement": [
         {
           "Sid": "AllowPublicReadOnlyPrefix",
           "Effect": "Allow",
           "Principal": { "AWS": ["*"] },
           "Action": ["s3:GetObject"],
           "Resource": ["arn:aws:s3:::YOUR_S3_BUCKET/public/*"]
         }
       ]
     }
     ```
   - **步骤 ②（应用侧显式配置 `public-base-url`）**：在 `application-local.yml` / `application-cloud-local.yml`（修改后需重新编译或执行 `bash ./scripts/solid.sh restart server --build` 使 `target/` 生效）或环境变量中配置 `SOLID_EXT_FILE_PUBLIC_BASE_URL=http://YOUR_S3_HOST:9000/YOUR_S3_BUCKET`（或 CDN 根域名，**末尾不带 `/` 与 `/public`**）。
   - **安全降级保障**：当 `public-base-url` 为空、文件级别为 `PRIVATE` 或当前驱动为 `local` 时，系统自动降级返回限时 `PRESIGNED` 链接（`local` 驱动指向 `/storage/local/download?...`），绝不强行拼出 403 裸链，也不隐式复用 `storage.s3.domain`。

---

## 4. 扩展点与非功能防线

- **可插拔 SPI**：[`ExtFileAutoConfiguration`](./src/main/java/io/github/atengk/solid/ext/file/autoconfigure/ExtFileAutoConfiguration.java) 注册 `SolidExtensionDescriptor`（`extensionId = "file"`、`exposeBeforeLogin = false`、`isTenantPackageGated = true`）与 `FlywayModuleRegistration`（`moduleName = "ext_file"`），并支持通过自定义 `@Bean FileUploadSessionStore`（`@ConditionalOnMissingBean`）替换会话存储实现。
- **并发与事务边界**：
  - 删除接口仅在数据库事务**提交后**通过 `storage.deleteBatchAfterCommit(objectKeys)` 清理对象存储实体，防止事务回滚后出现“账在文件没了”的幽灵记录；
  - 代理上传分片端点严禁标注 `@OperateLog` 与 `RateLimiter` 过严阈值，防止大文件多片上传触发审计表膨胀或限流误伤；
  - 限流仅保护 `/upload/init` 与 `/upload/confirm`（每用户每分钟 `60` 次）。

---

## 5. 完整配置清单、错误码附录与关联文档

### 5.1 全量配置字典（`ateng.solid.ext.file.*`）

| 配置键 | 默认值 | 校验边界 / 说明 |
| :--- | :--- | :--- |
| `enabled` | `false` | 扩展模块总开关（对应 `SOLID_EXT_FILE_ENABLED`） |
| `upload-mode` | `AUTO` | `AUTO`（S3 按阈值直传 / `local` 降级代理）或 `SERVER_PROXY` |
| `public-base-url` | `""` | 公开直链根地址（须为合法 `http/https` 且不含查询参数与片段） |
| `max-file-size` | `500MB` | 单文件最大允许大小（须 `> 0`） |
| `presigned-single-threshold` | `20MB` | S3 单文件直传切换分片直传的字节阈值（须 `> 0`） |
| `part-size` | `5MB` | 分片大小（须 `>= 5MB`；`SERVER_PROXY` 模式下启动校验 `<= 8MB`） |
| `session-ttl` | `2h` | 上传会话令牌有效期（须为正时长） |
| `presigned-upload-ttl` | `1h` | S3 预签名上传 URL 有效期（正时长且不得超过 `session-ttl`） |
| `access-url-ttl` | `15m` | 预签名访问/下载链接有效期（须为正时长） |
| `text-preview-max-size` | `2MB` | 纯文本在线预览上限（须在 `(0, 10MB]` 范围内） |
| `batch-delete-max-size` | `50` | 单次批量删除最大允许文件数（范围 `[1, 100]`） |
| `allowed-extensions` | 21 项安全扩展名 | 启动期禁止出现 `FORBIDDEN_DANGEROUS_EXTENSIONS` 内任意高危扩展名 |

### 5.2 业务错误码附录（`110000~110999`）

| 枚举常量 | 错误码 | 默认提示文案 |
| :--- | :---: | :--- |
| `FILE_NOT_FOUND` | `110001` | 文件不存在或无权访问 |
| `FILE_TYPE_NOT_ALLOWED` | `110002` | 不支持的文件类型或存在安全风险，已拒绝 |
| `FILE_SIZE_INVALID` | `110003` | 文件大小不合法或超出允许限制 |
| `UPLOAD_SESSION_INVALID` | `110004` | 上传会话无效、已过期或租户上下文已变更 |
| `UPLOAD_PART_INVALID` | `110005` | 上传分片编号或分片大小不合法 |
| `UPLOAD_CONFIRM_FAILED` | `110006` | 文件上传确认失败 |
| `FILE_PREVIEW_NOT_SUPPORTED` | `110007` | 当前文件类型或体积不支持在线纯文本预览 |
| `FILE_STORAGE_UNAVAILABLE` | `110008` | 文件存储或上传会话服务暂不可用 |
| `FILE_BATCH_DELETE_EXCEEDED` | `110009` | 单次批量删除文件数量超出允许上限 |

### 5.3 关联文档与模板

- 领域词汇表：[`CONTEXT.md`](./CONTEXT.md)
- 单体本地敏感配置模板：[`application-local.example.yml`](../ateng-solid-bootstrap/src/main/resources/application-local.example.yml)
- 微服务本地共享配置模板：[`application-cloud-local.example.yml`](../ateng-solid-cloud/application-cloud-local.example.yml)
- 服务端架构总览：[`README.md`](../README.md) · [`CONTEXT-MAP.md`](../CONTEXT-MAP.md) · [`llms.txt`](../llms.txt)
