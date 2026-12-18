package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.security.SysArDTO;
import org.jspecify.annotations.NonNull;

import java.util.List;

public record AREvent(
        @NonNull BusinessType type,
        SysArDTO dto,
        List<SysArDTO> list
) {
    public AREvent(BusinessType type, List<SysArDTO> list) {
        this(type, null, list);
    }

    public AREvent(BusinessType type, SysArDTO dto) {
        this(type, dto, null);
    }
}
