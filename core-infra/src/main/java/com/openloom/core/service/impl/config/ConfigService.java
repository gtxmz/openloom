package com.openloom.core.service.impl.config;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.config.ConfigControlType;
import com.openloom.core.domain.config.SimpleConfigDTO;
import com.openloom.core.domain.config.SysConfigDTO;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.config.proxy.SysConfigEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.expression.snel.SnEL;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@XSlf4j
@Valid
public class ConfigService extends BaseService<SysConfigEntity, SysConfigEntityProxy> implements IConfigService, TableSyncProvider, ISeedImportService {
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IEventBusService eventBusService;
    protected final String businessName = "参数配置";
    /**
     * 配置缺失告警限频间隔：同一键一小时内最多告警一次，避免高频读取配置时刷屏
     */
    private static final long MISSING_KEY_WARN_INTERVAL_MS = 60 * 60 * 1000L;
    /**
     * 各配置键上次输出缺失告警的时间戳（毫秒）
     */
    private final Map<String, Long> missingKeyWarnLastTime = new ConcurrentHashMap<>();

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysConfigEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Init
    public void init() {
        // 本机IP列表
        var ipList = IpUtils.getLocal();
        // 取solon.env及open-loom.server的配置信息，若发现当前环境是dev环境而solon.env不是则报错，避免在测试系统运行正式环境的配置
        String server = Solon.cfg().getProperty(ConfigKey.SERVER);
        String env = Solon.cfg().getProperty(ConfigKey.SOLON_ENV);
        if (StringUtils.isNotEmpty(server)) {
            boolean isPrd = false;
            for (String ip : server.split(",")) {
                if (ipList.contains(ip)) {
                    isPrd = true;
                    break;
                }
            }
            if (isPrd != env.equals("prd")) {
                throw new ArgumentException("根据配置的IP检测到当前环境与solon.env中配置的不一样，不允许启动，请检查");
            }
        } else {
            throw new ArgumentException("未配置生产服务器IP");
        }
    }

    @Override
    public String getString(String key) {
        if (StringUtils.isEmpty(key)) {
            return null;
        }
        return resolve(key);
    }

    @Override
    public Map<String, String> getStrings(Collection<String> keys) {
        var result = new LinkedHashMap<String, String>();
        if (keys == null || keys.isEmpty()) {
            return result;
        }
        var ordered = new ArrayList<String>();
        for (String key : keys) {
            if (StringUtils.isNotEmpty(key) && !ordered.contains(key)) {
                ordered.add(key);
            }
        }
        var cached = cacheService.getStrings(ordered.stream().map(this::getCacheKey).toList());
        var missing = new ArrayList<String>();
        for (int i = 0; i < ordered.size(); i++) {
            var value = cached.get(i);
            if (value == null) {
                missing.add(ordered.get(i));
            } else {
                result.put(ordered.get(i), value);
            }
        }
        if (!missing.isEmpty()) {
            var dbValues = new HashMap<String, String>();
            for (SysConfigEntity entity : query(config -> config.key().in(missing)).toList()) {
                if (entity.getValue() != null) {
                    dbValues.put(entity.getKey(), entity.getValue());
                }
            }
            for (String key : missing) {
                var value = dbValues.get(key);
                if (value != null) {
                    cacheService.store(getCacheKey(key), value);
                } else {
                    log.info("key:{}无数据库值", key);
                }
                if (value == null) {
                    value = Solon.cfg().getProperty(key);
                }
                if (value == null) {
                    warnMissingKey(key);
                }
                result.put(key, value);
            }
        }
        return result;
    }

    /**
     * 按单键解析配置：缓存 → 数据库（命中回填缓存） → Solon.cfg 兜底
     *
     * @param key 键名
     * @return 配置值，缺失返回 null
     */
    private String resolve(String key) {
        var result = cacheService.getString(getCacheKey(key));
        if (result == null) {
            var entity = query(config -> config.key().eq(key)).firstOrNull();
            if (entity != null) {
                result = entity.getValue();
                cacheService.store(getCacheKey(key), result);
                return result;
            } else {
                log.info("key:{}无数据库值", key);
            }
        }
        if (result == null) {
            result = Solon.cfg().getProperty(key);
        }
        if (result == null) {
            warnMissingKey(key);
        }
        return result;
    }

    /**
     * 按配置键限频输出缺失告警：同一键一小时内最多打印一次
     */
    private void warnMissingKey(String key) {
        long now = System.currentTimeMillis();
        var shouldWarn = new AtomicBoolean(false);
        missingKeyWarnLastTime.compute(key, (_, last) -> {
            if (last == null || now - last >= MISSING_KEY_WARN_INTERVAL_MS) {
                shouldWarn.set(true);
                return now;
            }
            return last;
        });
        if (shouldWarn.get()) {
            log.warn("key:{}无配置值", key);
        }
    }

    @Override
    public Integer getInteger(String key) {
        var value = getString(key);
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @Override
    public Long getLong(String key) {
        var value = getString(key);
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @Override
    public Boolean getBoolean(String key) {
        var value = getString(key);
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Boolean.parseBoolean(value);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @Override
    public Float getFloat(String key) {
        var value = getString(key);
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Float.parseFloat(value);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @Override
    public Double getDouble(String key) {
        var value = getString(key);
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Double.parseDouble(value);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @Override
    public List<String> getStringList(String key) {
        String str = getString(key);
        if (StringUtils.isEmpty(str)) {
            return new ArrayList<>();
        }
        try {
            return JsonUtils.deserialize(str, ArrayList.class);
        } catch (Throwable ignore) {
            return new ArrayList<>();
        }
    }

    @Override
    public List<SysConfigDTO> getList(@NotNull(message = "请求参数不能为null") SysConfigDTO query) {
        var result = query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, config -> config.sort().asc())
                .select(SysConfigDTO.class).toList();
        for (var config : result) {
            if (config.getValue() != null) {
                if (config.getControlType().equals(ConfigControlType.SWITCHER)) {
                    config.setValue(Boolean.valueOf(config.getValue().toString()));
                } else if (config.getControlType().equals(ConfigControlType.NUMBER)) {
                    config.setValue(new BigDecimal(config.getValue().toString()));
                } else if (config.getControlType().equals(ConfigControlType.MULTIPLE_SELECT)) {
                    config.setValue(JsonUtils.deserialize(config.getValue().toString(), ArrayList.class));
                }
            }
        }
        return result;
    }

    @Override
    public SysConfigDTO getConfig(String key) {
        if (StringUtils.isEmpty(key)) {
            return null;
        }
        return query(config -> config.key().eq(key)).select(SysConfigDTO.class).firstOrNull();
    }

    @Override
    @Lock(value = LockKey.CONFIG_EDIT, name = businessName)
    public void updateValue(String key, String val) {
        if (StringUtils.isEmpty(key) || StringUtils.isEmpty(val)) {
            return;
        }
        var cacheKey = getCacheKey(key);
        var result = cacheService.getString(cacheKey);
        if (result != null) {
            // 时序：先更新数据库，再刷新共享缓存，最后发布变更事件，避免事件先发而DB更新失败或其它节点读到旧缓存
            AssertUtils.isTrue(updatable().setColumns(config -> config.value().set(val))
                    .where(config -> config.key().eq(key)).executeRows() == 1, new UpdateException());
            cacheService.store(cacheKey, val);
            var configEvent = new ConfigEvent(BusinessType.UPDATE, key, val);
            eventBusService.publish(configEvent);
        }
    }

    @Override
    @Lock(value = LockKey.CONFIG_EDIT, name = businessName)
    public void addOrUpdate(@Validated @NotNull(message = "请求参数不能为null") SysConfigDTO dto) {
        if (dto.getId() == null) {//新增
            dto.setBuildIn(false);//新增的参数默认不是内置参数
            AssertUtils.isTrue(!query(config -> config.key().eq(dto.getKey())).any(), "参数键名[" + dto.getKey() + "]已存在");
            checkValue(dto);
            insert(dto.toEntity());
            cacheService.store(getCacheKey(dto.getKey()), dto.getValue());
            var configEvent = new ConfigEvent(BusinessType.ADD, dto.getKey(), StringUtils.toString(dto.getValue()));
            eventBusService.publish(configEvent);
        } else {
            var oldEntity = queryById(dto.getId());
            AssertUtils.notNull(oldEntity, "参数ID[" + dto.getId() + "]不存在");
            AssertUtils.isTrue(oldEntity.getBuildIn().equals(dto.getBuildIn()), "不能修改属性[内置参数]");
            AssertUtils.isTrue(oldEntity.getKey().equals(dto.getKey()), "不能修改属性[参数键名]");
            checkValue(dto);
            update(dto.toEntity());
            boolean changeValue = (oldEntity.getValue() == null && dto.getValue() != null) ||
                    (oldEntity.getValue() != null && !oldEntity.getValue().equals(dto.getValue()));
            if (changeValue) {
                cacheService.store(getCacheKey(dto.getKey()), dto.getValue());
                var configEvent = new ConfigEvent(BusinessType.UPDATE, dto.getKey(), StringUtils.toString(dto.getValue()));
                eventBusService.publish(configEvent);
            }
        }
    }

    @Override
    public void batchUpdate(@Validated @NotNull(message = "请求参数不能为null") List<SimpleConfigDTO> list) {
        var dbList = queryByIds(list.stream().map(SimpleConfigDTO::getId).toList(), SysConfigDTO.class);
        for (var dto : dbList) {
            var dbValue = dto.getValue();
            var queryDto = list.stream().filter(i -> i.getId().equals(dto.getId())).findFirst().orElse(null);
            if (queryDto != null) {
                var newValue = queryDto.getValue();
                boolean valueChanged = (dbValue == null && newValue != null) || (dbValue != null && !dbValue.equals(newValue));
                if (valueChanged) {
                    dto.setValue(newValue);
                    checkValue(dto);
                    updatable().setColumns(config -> config.value().set(newValue)).whereById(dto.getId()).executeRows();
                    cacheService.store(getCacheKey(dto.getKey()), newValue);
                    var configEvent = new ConfigEvent(BusinessType.UPDATE, dto.getKey(), newValue);
                    eventBusService.publish(configEvent);
                }
            }
        }
    }

    @Override
    @Lock(value = LockKey.CONFIG_EDIT, name = businessName)
    public void remove(String key) {
        AssertUtils.notEmpty(key, "key不能为空!");
        var configDTO = getConfig(key);
        AssertUtils.notNull(configDTO, "key不存在!");
        AssertUtils.isFalse(configDTO.getBuildIn(), new NotAllowedException("内置参数，不能删除！"));
        AssertUtils.isTrue(delete(config -> config.key().eq(key)) > 0, new DeleteException());
        deleteById(configDTO.getId());
        cacheService.remove(getCacheKey(key));
        var configEvent = new ConfigEvent(BusinessType.DELETE, key, StringUtils.toString(configDTO.getValue()));
        eventBusService.publish(configEvent);
    }

    @Override
    public void remove(Long id) {
        AssertUtils.notNull(id, "id不能为空!");
        var entity = queryById(id);
        AssertUtils.notNull(entity, "配置项ID[" + id + "]不存在!");
        AssertUtils.isTrue(!entity.getBuildIn(), new NotAllowedException("内置参数，不能删除！"));
        deleteById(id);
        cacheService.remove(getCacheKey(entity.getKey()));
        var configEvent = new ConfigEvent(BusinessType.DELETE, entity.getKey(), entity.getValue());
        eventBusService.publish(configEvent);
    }

    @Override
    public void reloadCache() {
        // 从数据库中查询配置信息
        var list = query().configure(c -> c.setPrintSQL(false))//当前任务不输出SQL日志
                .toList();
        // 先清空缓存中的配置
        cacheService.removeKeys(getCacheKey("*"));
        // 将数据库中的配置信息写入缓存
        for (SysConfigEntity config : list) {
            cacheService.store(getCacheKey(config.getKey()), config.getValue());
            var configEvent = new ConfigEvent(BusinessType.OTHER, config.getKey(), config.getValue());
            eventBusService.publish(configEvent);
        }
    }

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysConfigEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> {
            for (var row : rows) {
                if (!(row instanceof SysConfigEntity config) || StringUtils.isEmpty(config.getKey())) {
                    continue;
                }
                try {
                    cacheService.store(getCacheKey(config.getKey()), config.getValue());
                } catch (Throwable e) {
                    log.warn("种子新增配置[{}]写入缓存失败（不影响启动）", config.getKey(), e);
                }
                try {
                    eventBusService.publish(new ConfigEvent(BusinessType.ADD, config.getKey(), config.getValue()));
                } catch (Throwable e) {
                    log.warn("种子新增配置[{}]发布配置变更事件失败（不影响启动）", config.getKey(), e);
                }
            }
        });
        return inserted;
    }

    protected String getCacheKey(String configKey) {
        return Constants.SYS_CONFIG_PRE_SYMBOLS + configKey;
    }

    protected void checkValue(SysConfigDTO dto) {
        AssertUtils.notNull(dto, "参数dto不能为空");
        Map<String, Object> context = new HashMap<>();
        var strValue = StringUtils.toString(dto.getValue());
        if (dto.getRequired() && StringUtils.isEmpty(strValue)) {
            throw new ArgumentException("参数[" + dto.getName() + "]不能为空");
        }
        if (StringUtils.isEmpty(dto.getValidate())) {
            return;
        }
        switch (dto.getControlType()) {
            case NUMBER -> context.put("value", StringUtils.isEmpty(strValue) ? null :
                    (strValue.contains(".") ? Double.parseDouble(strValue) : Long.parseLong(strValue)));
            case SWITCHER ->
                    context.put("value", StringUtils.isEmpty(strValue) ? null : Boolean.parseBoolean(strValue));
            case MULTIPLE_SELECT ->
                    context.put("value", StringUtils.isEmpty(strValue) ? strValue : JsonUtils.deserialize(strValue, ArrayList.class));
            default -> context.put("value", strValue);
        }
        context.put("key", dto.getKey());
        context.put("name", dto.getName());
        String errMsg = null;
        try {
            Object result = null;
            if (StringUtils.isNotEmpty(dto.getValidate())) {
                if (dto.getValidate().contains("\n")) {
                    var identity = dto.getId() == null ? null : ScriptIdentity.of("sys_config", dto.getId(), "validate");
                    result = OpenloomScripts.eval(ScriptScene.CONFIG_VALIDATE,
                            buildValidateCodeSpec(dto.getValidate()), context, identity);
                } else {
                    result = SnEL.eval(dto.getValidate(), context);
                }
            }
            if (result instanceof Boolean) {
                if (!(Boolean) result) {
                    errMsg = "参数值不符合表达式校验规则";
                }
            } else {
                errMsg = result == null ? "参数校验结果为空" : result.toString();
            }
        } catch (Throwable e) {
            log.error("参数校验失败", e);
            throw new ArgumentException("配置项[" + dto.getName() + "]参数校验出错:" + e.getMessage());
        }
        if (StringUtils.isNotEmpty(errMsg)) {
            throw new ArgumentException("配置项[" + dto.getName() + "]参数校验失败:" + errMsg);
        }
    }

    /**
     * 构建配置项校验脚本的代码声明（校验执行与存量巡检共用同一声明）：
     * value 的运行时值类型随控件类型不定（数字/布尔/字符串/列表），固定声明为 Object
     *
     * @param validate 校验脚本内容（多行 JAVA 代码）
     * @return 带 value/key/name 参数声明、返回类型为 Object 的代码声明
     */
    public static CodeSpec buildValidateCodeSpec(String validate) {
        return new CodeSpec(validate)
                .parameters(new ParamSpec("value", Object.class))
                .parameters(new ParamSpec("key", String.class))
                .parameters(new ParamSpec("name", String.class))
                .returnType(Object.class);
    }
}
