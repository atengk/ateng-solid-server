package io.github.atengk.solid.ext.desktop.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceActionRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceHeartbeatRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopDevicePageQuery;
import io.github.atengk.solid.ext.desktop.service.DesktopDeviceService;
import io.github.atengk.solid.ext.desktop.vo.DesktopDeviceHeartbeatVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopDeviceVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 桌面终端认证心跳、员工个人终端自服务与管理端租户终端治理控制器（路由前缀：{@code /admin/ext/desktop/devices}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequestMapping("/admin/ext/desktop/devices")
@SaCheckLogin(type = SolidConstants.ADMIN_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.desktop", name = "enabled", havingValue = "true")
public class DesktopDeviceAdminController {

    private final DesktopDeviceService desktopDeviceService;

    /**
     * 桌面客户端认证心跳（仅 {@code @SaCheckLogin}，不挂 {@code @OperateLog} 防高频心跳膨胀操作日志）。
     *
     * @param request         心跳设备元数据
     * @param clientDevice    客户端类型请求头（须为 {@code DESKTOP}）
     * @param deviceId        终端指纹请求头（{@code X-Device-Id}）
     * @param httpRequest     原始 HTTP 请求（用于提取受信任客户端 IP）
     * @return 含 {@code deviceRecordId}、一次性 {@code deviceSecret} 及轻量更新策略的心跳响应
     */
    @PostMapping("/heartbeat")
    public Result<DesktopDeviceHeartbeatVO> heartbeat(
            @RequestBody(required = false) DesktopDeviceHeartbeatRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_DEVICE_HEADER_NAME, required = false) String clientDevice,
            @RequestHeader(value = SolidConstants.DEVICE_ID_HEADER_NAME, required = false) String deviceId,
            HttpServletRequest httpRequest
    ) {
        String clientIp = httpRequest != null ? IpUtil.getClientIp(httpRequest) : null;
        return Result.success(desktopDeviceService.heartbeat(request, clientDevice, deviceId, clientIp));
    }

    /**
     * 查询当前登录员工在归属租户下的全部历史登记桌面终端列表（标注 {@code currentDevice}）。
     *
     * @param deviceId 当前请求携带的可选 {@code X-Device-Id}
     * @return 本人终端列表
     */
    @GetMapping("/my")
    public Result<List<DesktopDeviceVO>> listMyDevices(
            @RequestHeader(value = SolidConstants.DEVICE_ID_HEADER_NAME, required = false) String deviceId
    ) {
        return Result.success(desktopDeviceService.listMyDevices(deviceId));
    }

    /**
     * 员工对本人名下其他遗失桌面终端发起自助远程安全擦除（严禁自擦当前发起请求的本机设备）。
     *
     * @param id       目标终端记录主键
     * @param request  可选擦除原因
     * @param deviceId 当前请求携带的 {@code X-Device-Id}
     * @return 更新后的终端视图
     */
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "自助发起遗失桌面终端远程擦除")
    @PostMapping("/my/{id:\\d+}/wipe")
    public Result<DesktopDeviceVO> wipeMyDevice(
            @PathVariable Long id,
            @RequestBody(required = false) DesktopDeviceActionRequest request,
            @RequestHeader(value = SolidConstants.DEVICE_ID_HEADER_NAME, required = false) String deviceId
    ) {
        return Result.success(desktopDeviceService.wipeMyDevice(id, request, deviceId));
    }

    /**
     * 管理端分页查询当前生效工作租户的桌面终端信任台账。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission(value = "ext:desktop:device:list", type = SolidConstants.ADMIN_LOGIN_TYPE)
    @GetMapping("/page")
    public Result<PageResult<DesktopDeviceVO>> page(@Valid DesktopDevicePageQuery query) {
        return Result.success(desktopDeviceService.pageDevices(query));
    }

    /**
     * 管理端查询单条桌面终端审计详情。
     *
     * @param id 终端记录主键
     * @return 终端详情视图
     */
    @SaCheckPermission(value = "ext:desktop:device:list", type = SolidConstants.ADMIN_LOGIN_TYPE)
    @GetMapping("/{id:\\d+}")
    public Result<DesktopDeviceVO> detail(@PathVariable Long id) {
        return Result.success(desktopDeviceService.getDeviceDetail(id));
    }

    /**
     * 管理端仅吊销终端信任（{@code ACTIVE -> REVOKED}）并立即强退该终端会话。
     *
     * @param id      终端记录主键
     * @param request 可选吊销原因
     * @return 更新后的终端视图
     */
    @SaCheckPermission(value = "ext:desktop:device:revoke", type = SolidConstants.ADMIN_LOGIN_TYPE)
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "吊销桌面终端信任")
    @PostMapping("/{id:\\d+}/revoke")
    public Result<DesktopDeviceVO> revoke(
            @PathVariable Long id,
            @RequestBody(required = false) DesktopDeviceActionRequest request
    ) {
        return Result.success(desktopDeviceService.revokeDevice(id, request));
    }

    /**
     * 管理端发起桌面终端远程安全擦除（{@code ACTIVE|REVOKED -> WIPE_PENDING}）并立即强退会话（禁自擦当前管理设备）。
     *
     * @param id       终端记录主键
     * @param request  可选擦除原因
     * @param deviceId 管理员当前请求携带的可选 {@code X-Device-Id}
     * @return 更新后的终端视图
     */
    @SaCheckPermission(value = "ext:desktop:device:wipe", type = SolidConstants.ADMIN_LOGIN_TYPE)
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "发起桌面终端远程安全擦除")
    @PostMapping("/{id:\\d+}/wipe")
    public Result<DesktopDeviceVO> wipe(
            @PathVariable Long id,
            @RequestBody(required = false) DesktopDeviceActionRequest request,
            @RequestHeader(value = SolidConstants.DEVICE_ID_HEADER_NAME, required = false) String deviceId
    ) {
        return Result.success(desktopDeviceService.wipeDevice(id, request, deviceId));
    }

    /**
     * 管理端恢复桌面终端信任（{@code REVOKED|WIPED -> ACTIVE}）并清空旧密钥强制下次心跳密钥轮换。
     *
     * @param id 终端记录主键
     * @return 恢复信任后的终端视图
     */
    @SaCheckPermission(value = "ext:desktop:device:trust", type = SolidConstants.ADMIN_LOGIN_TYPE)
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "恢复桌面终端信任并轮换密钥")
    @PutMapping("/{id:\\d+}/trust")
    public Result<DesktopDeviceVO> trust(@PathVariable Long id) {
        return Result.success(desktopDeviceService.trustDevice(id));
    }
}
