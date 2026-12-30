# ateng-solid-ext-desktop

面向企业内部员工跨平台桌面工作台（`ateng-solid-desktop`）的平台统一发版、Tauri v2 签名热更新清单与终端信任/远程擦除治理上下文（错误码段 `129000~129999`，菜单种子 `68000~68204`，双库 Flyway 顺位 `280`）。

## Language

**桌面版本发布记录 (Desktop Release)**:
按 `(channel, target, arch, version)` 唯一标识的平台全局桌面安装包元数据与 Ed25519 签名记录，支持单平台独立热修并面向 Tauri 原生更新器输出 `204` 或裸 JSON 更新清单。
_Avoid_: C 端移动构建号版本（`ext_member_app_version`）、租户私有客户端发版包

**桌面终端信任记录 (Desktop Device Record)**:
按 `(tenant_id, user_id, device_id)` 唯一隔离的内部员工桌面设备安全台账，承载 `ACTIVE`、`REVOKED`、`WIPE_PENDING` 与 `WIPED` 四态生命周期，与客户端本地离线隔离库维度一一对应。
_Avoid_: 仅按物理硬件 ID 全局共享的设备表、无状态在线会话

**防伪设备凭据 (Device Proof Secret)**:
设备首次通过认证心跳建档或管理员恢复信任后由服务端一次性颁发的 32 字节高熵对称密钥与记录主键（`deviceRecordId`），用于在会话失效（`401`）后经带动作前缀的 HMAC-SHA256 完成匿名远程擦除核验与审计回执。
_Avoid_: 明文复用 `satoken-admin`、无防重放保护的裸 `deviceId` 探测

**离职穿透擦除 (Deactivation-Resilient Wipe)**:
即便关联员工已被删除或归属租户已停用，只要防伪设备凭据验签通过，匿名 `wipe-check` 与 `wipe-ack` 仍放行下发 `129010` 指令并回收擦除回执的安全不变量。
_Avoid_: 因用户删除或租户停用而阻断待擦除设备获取远程销毁指令
