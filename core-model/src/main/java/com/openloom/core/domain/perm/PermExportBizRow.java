package com.openloom.core.domain.perm;

import com.openloom.core.excel.annotation.ExcelColumn;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 权限导出：用户→业务/业务→用户两个 sheet 共用行（业务数据权限主体仅角色，权限为page/get/start逗号串）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PermExportBizRow {
    @ExcelColumn(value = "账号", index = 0)
    private String account;
    @ExcelColumn(value = "姓名", index = 1)
    private String name;
    @ExcelColumn(value = "角色", index = 2)
    private String roleName;
    @ExcelColumn(value = "业务", index = 3)
    private String businessName;
    @ExcelColumn(value = "权限", index = 4)
    private String perms;
    @ExcelColumn(value = "来源链路", index = 5)
    private String sourceName;
}
