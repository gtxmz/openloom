package com.openloom.core.kernel.common;

import com.openloom.common.constant.FileContentType;
import org.jspecify.annotations.Nullable;

public record FileResult(FileContentType type,
                         @Nullable String name,//包含后缀
                         byte[] content) {
}
