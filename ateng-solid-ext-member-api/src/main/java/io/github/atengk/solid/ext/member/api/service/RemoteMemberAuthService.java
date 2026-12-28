package io.github.atengk.solid.ext.member.api.service;

import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;

/**
 * 面向无库无密钥认证切片（{@code ext-member-auth}）的会员认证委托远程服务契约，
 * 物理隔离微信 {@code appSecret} 与瞬时 {@code session_key} 不跨服出境。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public interface RemoteMemberAuthService {

    /**
     * 根据 {@code X-Mp-App-Id} 与 {@code X-Tenant-Id} 执行路由裁决并返回 C 端启动引导公开配置。
     *
     * @param command 引导配置解析命令
     * @return 零密钥公开引导配置
     */
    MemberBootConfigDTO resolveBootConfig(ResolveMemberBootConfigCommand command);

    /**
     * 在存储切片侧调用微信 {@code code2Session}（可选 {@code getPhoneNumber}）并完成会员身份归并或建档。
     *
     * @param command 微信小程序登录命令
     * @return 会员登录结果摘要（用于签发 {@code satoken-app} 会话）
     */
    MemberLoginResultDTO loginByWechatMp(WechatMpLoginCommand command);

    /**
     * 在存储切片侧经由社交底座换取微信 App 身份，并在同租户内执行 {@code openId -> unionId -> 新建} 归并建档。
     *
     * @param command 微信 App 原生登录命令
     * @return 会员登录结果摘要（用于签发 {@code satoken-app} 会话）
     */
    MemberLoginResultDTO loginByWechatApp(WechatAppLoginCommand command);

    /**
     * 在存储切片侧校验 Sign in with Apple 原生 {@code identityToken}（可选换取 {@code refresh_token} 加密落盘），
     * 并按 {@code (APPLE, appId, sub)} 独立查找或建档会员。
     *
     * @param command Sign in with Apple 原生登录命令
     * @return 会员登录结果摘要（用于签发 {@code satoken-app} 会话）
     */
    MemberLoginResultDTO loginByApple(AppleLoginCommand command);

    /**
     * 基于认证切片已完成核销的手机号在目标租户内登录或自动建档会员。
     *
     * @param command 短信验证码登录命令
     * @return 会员登录结果摘要
     */
    MemberLoginResultDTO loginOrRegisterBySms(SmsMemberLoginCommand command);

    /**
     * 判断指定租户下某个手机号对应的会员是否处于停用状态（供发登录验证码前 Fail-Fast 拦截）。
     *
     * @param tenantId 显式定界租户ID
     * @param phone    归一化手机号
     * @return 会员存在且处于停用状态时返回 {@code true}
     */
    boolean isPhoneDisabled(Long tenantId, String phone);

    /**
     * 查询指定租户下活跃会员当前已绑定的归一化手机号（供 {@code DELETE_ACCOUNT} 注销发码核对归属，未绑定时返回 {@code null}）。
     *
     * @param tenantId 显式定界租户ID
     * @param memberId 当前登录会员主键ID
     * @return 已绑定的 11 位手机号；会员未绑定手机号时返回 {@code null}
     */
    String getMemberBoundPhone(Long tenantId, Long memberId);

    /**
     * 执行仅限非生产环境使用的 C 端演示模拟登录或建档。
     *
     * @param command 模拟登录命令
     * @return 会员登录结果摘要
     */
    MemberLoginResultDTO loginByMock(MockMemberLoginCommand command);

    /**
     * 执行 C 端原生 App 三态版本检查（独立品牌态查归属租户，聚合态或无客户端头固定查平台租户 {@code 0}）。
     *
     * @param command 版本检查命令
     * @return 三态更新引导结果
     */
    MemberAppVersionCheckDTO checkAppVersion(CheckAppVersionCommand command);
}
