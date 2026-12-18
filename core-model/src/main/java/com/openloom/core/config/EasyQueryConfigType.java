package com.openloom.core.config;

public enum EasyQueryConfigType {
    IGNORE_DELETED,//忽略逻辑删除字段的实体，对应的值类型为List<Class<?>>，也可为Boolean，表示对本次查询的所有实体类都生效
    IGNORE_COMP,//忽略公司/租户ID的实体，对应的值类型为List<Class<?>>，也可为Boolean，表示对本次查询的所有实体类都生效
    IGNORE_RES,//忽略资源ID的实体，对应的值类型为List<Class<?>>，也可为Boolean，表示对本次查询的所有实体类都生效
    IGNORE_AUDIT,//忽略审计列（创建人/创建人IP/创建时间）强制填充的实体，对应的值类型为List<Class<?>>，也可为Boolean；用于按实际编辑人回填审计的写入场景（编辑流程批次变更日志）
}
