package com.openloom.core.domain.file;

import org.jspecify.annotations.Nullable;

/**
 * 文件上传/下载时携带的业务上下文
 */
public record FileContext(FileContextType type, Long id, @Nullable Long modelId) {
}
