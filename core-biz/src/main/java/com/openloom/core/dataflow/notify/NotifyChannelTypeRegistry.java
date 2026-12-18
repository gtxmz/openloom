package com.openloom.core.dataflow.notify;

import com.openloom.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 通知渠道类型注册表：启动期收集容器内全部 {@link NotifyChannelSender} 实现，做唯一性与非空校验。
 * <p>业务扩展新渠道只需新增实现并声明类型编码；类型编码撞名或为空直接阻断启动。</p>
 *
 * @since 0.0.1
 */
@Component
@Slf4j
public class NotifyChannelTypeRegistry {
    /**
     * 类型编码 → 发送器
     */
    private final Map<String, NotifyChannelSender> senders = new LinkedHashMap<>();

    /**
     * 启动期收集并校验全部发送器（bean 扫描完成后执行）
     */
    @Init
    public void init() {
        collect(Solon.context());
    }

    /**
     * 收集指定容器内的全部发送器
     *
     * @param context 应用上下文
     */
    public synchronized void collect(AppContext context) {
        collect(context.getBeansOfType(NotifyChannelSender.class));
    }

    /**
     * 收集全部发送器（供启动期与单测直接调用）
     *
     * @param list 发送器清单
     */
    public synchronized void collect(Collection<NotifyChannelSender> list) {
        Map<String, NotifyChannelSender> collected = new LinkedHashMap<>();
        for (NotifyChannelSender sender : list) {
            String code = normalize(sender.typeCode());
            if (code == null) {
                throw new IllegalStateException("通知渠道发送器未声明类型编码: " + sender.getClass().getName());
            }
            NotifyChannelSender existing = collected.putIfAbsent(code, sender);
            if (existing != null) {
                throw new IllegalStateException("通知渠道类型[" + code + "]重复注册: "
                        + existing.getClass().getName() + " 与 " + sender.getClass().getName());
            }
        }
        senders.clear();
        senders.putAll(collected);
        log.info("通知渠道类型注册完成：{}", senders.keySet());
    }

    /**
     * 按类型编码取发送器
     *
     * @param typeCode 类型编码
     * @return 发送器
     * @throws BusinessException 类型未注册时
     */
    public NotifyChannelSender get(String typeCode) {
        String code = normalize(typeCode);
        NotifyChannelSender sender = code == null ? null : senders.get(code);
        if (sender == null) {
            throw new BusinessException("通知渠道类型[" + typeCode + "]未注册，可用类型：" + senders.keySet());
        }
        return sender;
    }

    /**
     * 类型是否已注册
     *
     * @param typeCode 类型编码
     * @return 已注册返回 true
     */
    public boolean contains(String typeCode) {
        String code = normalize(typeCode);
        return code != null && senders.containsKey(code);
    }

    /**
     * 全部渠道类型元数据（渠道管理弹窗渲染参数表单）
     *
     * @return 元数据清单
     */
    public List<NotifyChannelTypeMeta> metas() {
        List<NotifyChannelTypeMeta> list = new ArrayList<>();
        for (NotifyChannelSender sender : senders.values()) {
            list.add(new NotifyChannelTypeMeta(sender.typeCode(), sender.displayName(), sender.paramSchema()));
        }
        return List.copyOf(list);
    }

    /**
     * 规范化类型编码：去空白、转大写；空值返回 null
     *
     * @param typeCode 类型编码
     * @return 规范化后的编码
     */
    private static String normalize(String typeCode) {
        return typeCode == null || typeCode.isBlank() ? null : typeCode.trim().toUpperCase(Locale.ROOT);
    }
}
