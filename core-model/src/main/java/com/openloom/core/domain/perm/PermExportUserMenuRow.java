package com.openloom.core.domain.perm;

import com.openloom.core.excel.annotation.ExcelColumn;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 权限导出：用户→菜单 sheet 行
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PermExportUserMenuRow {
    @ExcelColumn(value = "账号", index = 0)
    private String account;
    @ExcelColumn(value = "姓名", index = 1)
    private String name;
    @ExcelColumn(value = "菜单名称", index = 2)
    private String menuName;
    @ExcelColumn(value = "平台", index = 3, width = 10)
    private String platform;
    @ExcelColumn(value = "菜单类型", index = 4, width = 11)//默认8.25过窄导致12号字标题换行；注解仅支持整数，取11（相当于10.25+）
    private String menuType;
    @ExcelColumn(value = "权限标识", index = 5)
    private String perms;
    @ExcelColumn(value = "是否全局", index = 6)
    private String global;
    @ExcelColumn(value = "权限来源", index = 7)
    private String sourceName;
}
