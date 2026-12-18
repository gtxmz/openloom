package com.openloom.core.service.impl.msg;

import com.openloom.core.domain.log.SysWorkWechatSendLogEntity;
import com.openloom.core.service.log.ILogTableProvider;
import org.noear.solon.annotation.Component;

import java.util.Collection;
import java.util.List;

@Component
public class WorkWeChatLogTableProvider implements ILogTableProvider {
    private static final List<Class<?>> TABLES = List.of(SysWorkWechatSendLogEntity.class);

    @Override
    public Collection<Class<?>> tables() {
        return TABLES;
    }
}
