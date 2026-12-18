package com.openloom.core.service.impl.dataflow;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.dataflow.notify.NotifyChannelSender;
import com.openloom.core.dataflow.notify.NotifyChannelTypeRegistry;
import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelDTO;
import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelEntity;
import com.openloom.core.domain.dataflow.proxy.SysDataflowNotifyChannelEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dataflow.INotifyChannelService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据流通知渠道实例服务。
 *
 * @since 0.0.1
 */
@Slf4j
@Component
public class NotifyChannelService extends BaseService<SysDataflowNotifyChannelEntity, SysDataflowNotifyChannelEntityProxy>
        implements INotifyChannelService, TableSyncProvider {
    /**
     * 启动同步的表清单
     */
    public static final Class<?>[] SYNC_TABLES = {SysDataflowNotifyChannelEntity.class};
    /**
     * 渠道类型注册表
     */
    @Inject
    private NotifyChannelTypeRegistry typeRegistry;

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public List<SysDataflowNotifyChannelDTO> list() {
        return query().orderBy(channel -> channel.name().asc()).toList().stream()
                .map(this::toDto)
                .toList();
    }

    @Override
    @Transaction
    public Long save(SysDataflowNotifyChannelDTO dto) {
        AssertUtils.notNull(dto, "渠道配置不能为空");
        NotifyChannelSender sender = typeRegistry.get(dto.getTypeCode());
        Map<String, Object> params = dto.getParams() == null ? Map.of() : dto.getParams();
        validateParams(sender, params);
        String paramsJson = JsonUtils.serialize(params);
        boolean enabled = dto.getEnabled() == null || dto.getEnabled();
        String name = dto.getName() == null ? "" : dto.getName().trim();
        if (dto.getId() == null) {
            var entity = new SysDataflowNotifyChannelEntity();
            entity.setId(IdUtils.getId());
            entity.setName(name);
            entity.setTypeCode(sender.typeCode());
            entity.setEnabled(enabled);
            entity.setParams(paramsJson);
            entity.setRemark(dto.getRemark());
            insert(entity);
            return entity.getId();
        }
        var current = queryById(dto.getId());
        AssertUtils.notNull(current, "通知渠道ID[" + dto.getId() + "]不存在");
        updatable(channel -> channel.id().eq(dto.getId()))
                .setColumns(channel -> {
                    channel.name().set(name);
                    channel.typeCode().set(sender.typeCode());
                    channel.enabled().set(enabled);
                    channel.params().set(paramsJson);
                    channel.remark().set(dto.getRemark());
                })
                .executeRows();
        return dto.getId();
    }

    @Override
    @Transaction
    public void delete(Long id) {
        AssertUtils.notNull(id, "渠道ID不能为空");
        AssertUtils.isTrue(deleteById(id) > 0, "通知渠道ID[" + id + "]不存在");
    }

    @Override
    public SysDataflowNotifyChannelDTO getEnabled(Long id) {
        AssertUtils.notNull(id, "通知渠道ID不能为空");
        var entity = queryById(id);
        AssertUtils.notNull(entity, "通知渠道ID[" + id + "]不存在或已删除");
        AssertUtils.isTrue(Boolean.TRUE.equals(entity.getEnabled()),
                "通知渠道[" + entity.getName() + "]已停用，请先启用或改用其它渠道");
        return toDto(entity);
    }

    /**
     * 校验渠道必填参数（按类型参数表单的 required 声明）
     *
     * @param sender 发送器
     * @param params 渠道参数
     */
    private void validateParams(NotifyChannelSender sender, Map<String, Object> params) {
        for (PropertyField field : sender.paramSchema()) {
            if (!field.required()) {
                continue;
            }
            Object value = params.get(field.name());
            AssertUtils.isTrue(value != null && !String.valueOf(value).isBlank(),
                    "通知渠道缺少必填参数：" + field.label());
        }
    }

    /**
     * 实体转展示结构（params JSON 解析为对象）
     *
     * @param entity 渠道实体
     * @return 渠道配置
     */
    private SysDataflowNotifyChannelDTO toDto(SysDataflowNotifyChannelEntity entity) {
        var dto = new SysDataflowNotifyChannelDTO();
        dto.setId(entity.getId());
        dto.setName(entity.getName());
        dto.setTypeCode(entity.getTypeCode());
        dto.setEnabled(entity.getEnabled());
        dto.setParams(parseParams(entity.getParams()));
        dto.setRemark(entity.getRemark());
        return dto;
    }

    /**
     * 解析渠道参数 JSON 为对象
     *
     * @param json 参数文本
     * @return 参数映射，空或非法时为空白映射
     */
    private Map<String, Object> parseParams(String json) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        try {
            Object parsed = JsonUtils.deserialize(json);
            if (parsed instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    result.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
        } catch (RuntimeException e) {
            throw new BusinessException("通知渠道参数不是合法 JSON：" + e.getMessage());
        }
        return result;
    }
}
