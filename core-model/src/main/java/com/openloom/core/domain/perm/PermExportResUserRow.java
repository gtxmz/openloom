package com.openloom.core.domain.perm;

import com.openloom.core.excel.annotation.ExcelColumn;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 权限导出：资源→用户 sheet 行
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PermExportResUserRow {
    @ExcelColumn(value = "资源编码", index = 0)
    private String resCode;
    @ExcelColumn(value = "资源名称", index = 1)
    private String resName;
    @ExcelColumn(value = "账号", index = 2)
    private String account;
    @ExcelColumn(value = "姓名", index = 3)
    private String name;
    @ExcelColumn(value = "权限来源", index = 4)
    private String sourceName;
    @ExcelColumn(value = "状态", index = 5)
    private String enable;
}
