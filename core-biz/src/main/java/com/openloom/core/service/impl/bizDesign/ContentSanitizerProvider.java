package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.msg.OutputChannel;
import com.openloom.core.service.bizDesign.IContentSanitizer;
import org.noear.solon.annotation.Component;

/**
 * {@link IContentSanitizer} 的默认实现：委托 {@link ContentSanitizer} 静态净化逻辑。
 */
@Component
public class ContentSanitizerProvider implements IContentSanitizer {

    @Override
    public String sanitize(ContentKind kind, String content) {
        return ContentSanitizer.sanitize(kind, content);
    }

    @Override
    public String sanitizeForChannel(OutputChannel channel, String content) {
        return ContentSanitizer.sanitizeForChannel(channel, content);
    }
}
