package com.openloom.common.exception;

public class DeptNotFoundException extends BusinessException {
    public DeptNotFoundException() {
        super("未找到部门");
    }

    public DeptNotFoundException(Long deptId) {
        super("未找到部门", "部门ID[" + deptId + "]");
    }
}
