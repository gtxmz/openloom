package com.openloom.core.domain.user;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.core.excel.annotation.ExcelNotation;
import com.openloom.core.excel.annotation.ExcelColumn;
import com.openloom.core.excel.annotation.ExcelIgnore;
import com.openloom.core.excel.converter.ExcelEnumConverter;
import com.openloom.core.excel.converter.ExcelLongStringConverter;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Data
public class SimpleSysUserDTO {
    @ExcelColumn(value = "用户ID", index = 0, converter = ExcelLongStringConverter.class)
    @ExcelNotation(value = "新增用户时该列必须为空，更新用户时该列不能为空")
    protected Long id;
    /**
     * 账号
     */
    @ExcelColumn(value = "用户名", index = 1)
    @ExcelNotation(value = "必填项，单元格格式一定要是文本格式，否则工号开头的0会丢失")
    @NotBlank(message = "用户名不能为空")
    protected String account;
    /**
     * 姓名
     */
    @ExcelColumn(value = "姓名", index = 2)
    @ExcelNotation(value = "必填项")
    @NotBlank(message = "用户昵称不能为空")
    protected String name;
    /**
     * 性别
     */
    @ExcelColumn(value = "性别", index = 3, converter = ExcelEnumConverter.class)
    @ExcelNotation(value = "必填项，man或woman")
    @NotNull(message = "性别不能为空")
    protected Gender gender;
    /**
     * 岗位名称
     */
    @ExcelIgnore
    @ColumnIgnore
    private List<String> postNames;
    /**
     * 部门名称
     */
    @ExcelIgnore
    @ColumnIgnore
    private List<String> deptNames;
}
