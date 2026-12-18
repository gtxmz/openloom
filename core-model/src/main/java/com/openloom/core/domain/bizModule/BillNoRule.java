package com.openloom.core.domain.bizModule;

import lombok.Data;

@Data
public class BillNoRule {
    private String id;
    private String type;
    private String content;
    private String format;
    private Integer length;
}
