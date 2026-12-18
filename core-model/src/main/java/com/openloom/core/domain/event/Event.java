package com.openloom.core.domain.event;

import com.openloom.common.domain.common.BusinessType;
import lombok.Data;

@Data
public class Event {
    private String name;
    private String value;
    private BusinessType type;
}
