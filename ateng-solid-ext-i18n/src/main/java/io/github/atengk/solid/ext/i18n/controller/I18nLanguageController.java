package io.github.atengk.solid.ext.i18n.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageCreateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageStatusRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageUpdateRequest;
import io.github.atengk.solid.ext.i18n.service.I18nLanguageService;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nLanguageVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 平台全局语种管理控制器（路由前缀：{@code /admin/ext/i18n/languages}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/i18n/languages")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
public class I18nLanguageController {

    private final I18nLanguageService languageService;
    private final I18nWebOperatorResolver operatorResolver;

    /**
     * 查询全部平台语种列表（含启停状态与默认标记）。
     *
     * @return 语种列表
     */
    @SaCheckPermission("ext:i18n:lang-list")
    @GetMapping
    public Result<List<I18nLanguageVO>> list() {
        return Result.success(languageService.listAllLanguages());
    }

    /**
     * 查询单个语种详情。
     *
     * @param id 语种主键
     * @return 语种详情
     */
    @SaCheckPermission("ext:i18n:lang-list")
    @GetMapping("/{id}")
    public Result<I18nLanguageVO> detail(@PathVariable("id") Long id) {
        return Result.success(languageService.getLanguageDetail(id));
    }

    /**
     * 新增平台全局语种（仅平台默认租户非观察态可操作）。
     *
     * @param request 新增语种载荷
     * @return 新建语种主键
     */
    @SaCheckPermission("ext:i18n:lang-manage")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.INSERT, description = "新增平台语种")
    @PostMapping
    public Result<Long> create(@Valid @RequestBody I18nLanguageCreateRequest request) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(languageService.createLanguage(request, operator));
    }

    /**
     * 修改语种展示名称、排序与备注（{@code localeCode} 创建后不可修改）。
     *
     * @param id      语种主键
     * @param request 修改载荷
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:lang-manage")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.UPDATE, description = "修改平台语种")
    @PutMapping("/{id}")
    public Result<Void> update(
            @PathVariable("id") Long id,
            @Valid @RequestBody I18nLanguageUpdateRequest request
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        languageService.updateLanguage(id, request, operator);
        return Result.success();
    }

    /**
     * 切换语种启停状态（保护默认语种与最后一条启用语种）。
     *
     * @param id      语种主键
     * @param request 状态载荷
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:lang-manage")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.UPDATE, description = "切换语种启停状态")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(
            @PathVariable("id") Long id,
            @Valid @RequestBody I18nLanguageStatusRequest request
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        languageService.updateStatus(id, request, operator);
        return Result.success();
    }

    /**
     * 切换系统默认语种（仅启用态语种可设为默认）。
     *
     * @param id 目标语种主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:lang-manage")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.UPDATE, description = "切换默认语种")
    @PutMapping("/{id}/default")
    public Result<Void> setDefault(@PathVariable("id") Long id) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        languageService.setDefaultLanguage(id, operator);
        return Result.success();
    }

    /**
     * 物理删除无词条引用的非默认语种。
     *
     * @param id 语种主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:lang-manage")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.DELETE, description = "删除平台语种")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        languageService.deleteLanguage(id, operator);
        return Result.success();
    }
}
