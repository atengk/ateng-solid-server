package io.github.atengk.solid.ext.portal.excel;

import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.boot.excel.annotation.ExcelSensitive;
import io.github.atengk.solid.ext.portal.entity.ExtPortalLead;
import io.github.atengk.solid.ext.portal.enums.PortalLeadStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadTypeEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.fesod.sheet.annotation.write.style.ColumnWidth;

import java.time.format.DateTimeFormatter;

/**
 * 门户商机留资线索 Fesod 流式导出视图对象（联系电话与企业邮箱强制经 {@link ExcelSensitive} 透明脱敏）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalLeadExportVO {

    private static final DateTimeFormatter EXPORT_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 线索主键（字符串格式防 Excel 数值精度丢失）
     */
    @ExcelProperty("线索ID")
    @ColumnWidth(22)
    private String id;

    /**
     * 咨询类型展示名
     */
    @ExcelProperty("咨询类型")
    @ColumnWidth(14)
    private String leadTypeLabel;

    /**
     * 意向产品编码
     */
    @ExcelProperty("意向产品")
    @ColumnWidth(22)
    private String productSlug;

    /**
     * 联系人姓名
     */
    @ExcelProperty("联系人")
    @ColumnWidth(16)
    private String contactName;

    /**
     * 企业或组织名称
     */
    @ExcelProperty("企业名称")
    @ColumnWidth(26)
    private String companyName;

    /**
     * 联系电话（导出自动脱敏）
     */
    @ExcelProperty("联系电话")
    @ExcelSensitive(SensitiveType.MOBILE_PHONE)
    @ColumnWidth(18)
    private String phone;

    /**
     * 企业邮箱（导出自动脱敏）
     */
    @ExcelProperty("企业邮箱")
    @ExcelSensitive(SensitiveType.EMAIL)
    @ColumnWidth(28)
    private String email;

    /**
     * 业务需求简述
     */
    @ExcelProperty("需求简述")
    @ColumnWidth(36)
    private String requirement;

    /**
     * 跟进状态展示名
     */
    @ExcelProperty("跟进状态")
    @ColumnWidth(14)
    private String statusLabel;

    /**
     * 指派跟进人姓名
     */
    @ExcelProperty("跟进人")
    @ColumnWidth(16)
    private String assigneeName;

    /**
     * 提交时间
     */
    @ExcelProperty("提交时间")
    @ColumnWidth(22)
    private String createTime;

    /**
     * 将持久层留资实体转换为带脱敏注解的 Fesod 导出视图对象。
     *
     * @param lead 留资主表实体
     * @return 导出行视图对象
     */
    public static PortalLeadExportVO from(ExtPortalLead lead) {
        return PortalLeadExportVO.builder()
                .id(lead.getId() != null ? String.valueOf(lead.getId()) : "")
                .leadTypeLabel(PortalLeadTypeEnum.labelOf(lead.getLeadType()))
                .productSlug(lead.getProductSlug() != null ? lead.getProductSlug() : "")
                .contactName(lead.getContactName() != null ? lead.getContactName() : "")
                .companyName(lead.getCompanyName() != null ? lead.getCompanyName() : "")
                .phone(lead.getPhone())
                .email(lead.getEmail())
                .requirement(lead.getRequirement() != null ? lead.getRequirement() : "")
                .statusLabel(PortalLeadStatusEnum.labelOf(lead.getStatus()))
                .assigneeName(lead.getAssigneeName() != null ? lead.getAssigneeName() : "")
                .createTime(lead.getCreateTime() != null ? EXPORT_TIME_FORMATTER.format(lead.getCreateTime()) : "")
                .build();
    }
}
