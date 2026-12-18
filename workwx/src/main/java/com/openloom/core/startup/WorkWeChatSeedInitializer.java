package com.openloom.core.startup;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 企业微信模块自有种子的启动补齐初始化器（{@code @Init} 晚于核心种子导入）。
 * <p>按判存键仅补齐缺失行，已存在行不更新；结构性引用（菜单父级、API 配置客户端）悬空时跳过并告警；
 * 写入经各实体对应的 Service（{@link ISeedImportService}）完成，缓存失效与事件广播由 Service 负责；
 * 失败仅记录日志，不阻断启动。</p>
 */
@Component
@XSlf4j
public class WorkWeChatSeedInitializer {
    private static final String SEED_DIR = "workwx/seed/";

    @Init
    public void seed() {
        try {
            EasyEntityQuery db = DbUtils.getEasyEntityQuery();
            // 不能用 getBeansMapOfType：裸 @Component 的 bean 名为空串会被其过滤掉
            var importers = SeedImportSupport.index(Solon.context().getBeansOfType(ISeedImportService.class));
            seedMenus(db, importers);
            seedConfigs(db, importers);
            seedApiConfigs(db, importers);
        } catch (Exception e) {
            log.error("企业微信模块种子数据补齐失败（不影响启动）", e);
        }
    }

    private void seedMenus(EasyEntityQuery db, Map<Class<?>, ISeedImportService> importers) {
        var rows = readRows("sys_menu.json");
        if (rows.isEmpty()) {
            return;
        }
        Set<Object> persistedIds = new HashSet<>();
        for (var row : queryRows(db, SysMenuEntity.class, true)) {
            persistedIds.add(readProperty(row, "id"));
        }
        Set<Object> validIds = new HashSet<>();
        for (var row : queryRows(db, SysMenuEntity.class, false)) {
            validIds.add(readProperty(row, "id"));
        }
        List<Object> waiting = new ArrayList<>();
        for (var row : rows) {
            var bean = toEntity(row, SysMenuEntity.class);
            Object id = readProperty(bean, "id");
            if (id == null) {
                log.warn("企业微信模块种子：菜单行缺少主键 id，已跳过");
                continue;
            }
            if (persistedIds.contains(id)) {
                continue;
            }
            persistedIds.add(id);
            waiting.add(bean);
        }
        List<Object> pending = new ArrayList<>();
        boolean progressed = true;
        while (progressed && !waiting.isEmpty()) {
            progressed = false;
            Iterator<Object> iterator = waiting.iterator();
            while (iterator.hasNext()) {
                var bean = iterator.next();
                Object parentId = readProperty(bean, "parentId");
                if (parentId == null || validIds.contains(parentId)) {
                    pending.add(bean);
                    validIds.add(readProperty(bean, "id"));
                    iterator.remove();
                    progressed = true;
                }
            }
        }
        for (var bean : waiting) {
            log.warn("企业微信模块种子：菜单[id={}]因父菜单[parentId={}]不存在或已删除被跳过",
                    readProperty(bean, "id"), readProperty(bean, "parentId"));
        }
        if (pending.isEmpty()) {
            return;
        }
        importRows(importers, SysMenuEntity.class, pending);
        log.info("企业微信模块种子：新增菜单/按钮 {} 条", pending.size());
    }

    private void seedConfigs(EasyEntityQuery db, Map<Class<?>, ISeedImportService> importers) {
        var rows = readRows("sys_config.json");
        if (rows.isEmpty()) {
            return;
        }
        Set<Object> existingKeys = new HashSet<>();
        for (var row : queryRows(db, SysConfigEntity.class, false)) {
            existingKeys.add(readProperty(row, "key"));
        }
        List<Object> pending = new ArrayList<>();
        for (var row : rows) {
            var bean = toEntity(row, SysConfigEntity.class);
            Object key = readProperty(bean, "key");
            if (key == null || existingKeys.contains(key)) {
                continue;
            }
            existingKeys.add(key);
            pending.add(bean);
        }
        if (pending.isEmpty()) {
            return;
        }
        importRows(importers, SysConfigEntity.class, pending);
        log.info("企业微信模块种子：新增系统参数 {} 条", pending.size());
    }

    private void seedApiConfigs(EasyEntityQuery db, Map<Class<?>, ISeedImportService> importers) {
        var rows = readRows("sys_api_config.json");
        if (rows.isEmpty()) {
            return;
        }
        Set<Object> clientIds = new HashSet<>();
        for (var row : queryRows(db, SysApiClientEntity.class, false)) {
            clientIds.add(readProperty(row, "id"));
        }
        Set<List<Object>> existingKeys = new HashSet<>();
        for (var row : queryRows(db, SysApiConfigEntity.class, false)) {
            existingKeys.add(Arrays.asList(readProperty(row, "compId"), readProperty(row, "code")));
        }
        List<Object> pending = new ArrayList<>();
        for (var row : rows) {
            var bean = toEntity(row, SysApiConfigEntity.class);
            Object clientId = readProperty(bean, "clientId");
            if (clientId != null && !clientIds.contains(clientId)) {
                log.warn("企业微信模块种子：接口配置[{}]依赖的接口客户端[{}]不存在，已跳过",
                        readProperty(bean, "code"), clientId);
                continue;
            }
            List<Object> key = Arrays.asList(readProperty(bean, "compId"), readProperty(bean, "code"));
            if (existingKeys.contains(key)) {
                continue;
            }
            existingKeys.add(key);
            pending.add(bean);
        }
        if (pending.isEmpty()) {
            return;
        }
        importRows(importers, SysApiConfigEntity.class, pending);
        log.info("企业微信模块种子：新增接口配置 {} 条", pending.size());
    }

    private List<Map<String, Object>> readRows(String fileName) {
        String path = SEED_DIR + fileName;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("企业微信种子文件不存在：" + path);
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object root = JsonUtils.deserialize(json);
            if (!(root instanceof Map<?, ?> map) || !(map.get("rows") instanceof List<?> rowsRaw)) {
                throw new IllegalStateException("企业微信种子文件格式错误：" + path);
            }
            List<Map<String, Object>> rows = new ArrayList<>();
            for (var item : rowsRaw) {
                if (item instanceof Map<?, ?> row) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    for (var entry : row.entrySet()) {
                        copy.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    rows.add(copy);
                }
            }
            return rows;
        } catch (IOException e) {
            throw new IllegalStateException("企业微信种子文件读取失败：" + path, e);
        }
    }

    private <T> T toEntity(Map<String, Object> row, Class<T> entityClass) {
        Map<String, Object> copy = new LinkedHashMap<>(row);
        copy.remove("createBy");
        copy.remove("createIp");
        T bean = JsonUtils.deserialize(JsonUtils.serialize(copy), entityClass);
        if (bean instanceof Entity entity && entity.getCreateTime() == null) {
            entity.setCreateTime(LocalDateTime.now());
        }
        return bean;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<Object> queryRows(EasyEntityQuery db, Class<?> entityClass, boolean includeDeleted) {
        EntityQueryable<?, ?> queryable = db.queryable((Class) entityClass);
        var config = includeDeleted
                ? Map.of(EasyQueryConfigType.IGNORE_DELETED, true, EasyQueryConfigType.IGNORE_COMP, true)
                : Map.of(EasyQueryConfigType.IGNORE_COMP, true);
        return (List<Object>) queryable.configure(c -> c.setConfigureArgument(config)).toList();
    }

    private static Object readProperty(Object row, String property) {
        var suffix = Character.toUpperCase(property.charAt(0)) + property.substring(1);
        try {
            return row.getClass().getMethod("get" + suffix).invoke(row);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读取企业微信种子行属性[" + property + "]失败：" + e.getMessage(), e);
        }
    }

    /**
     * 经对应 Service 的种子入口写入：整表一个事务，缓存失效与事件由 Service 在提交后完成
     *
     * @param importers   实体类型 → 种子写入服务 的索引
     * @param entityClass 种子实体类型
     * @param rows        待插入行
     */
    private void importRows(Map<Class<?>, ISeedImportService> importers, Class<?> entityClass, List<Object> rows) {
        var importer = SeedImportSupport.require(importers, entityClass);
        try (var transaction = DbUtils.beginTransaction()) {
            importer.importSeed(entityClass, rows);
            transaction.commit();
        }
    }
}
