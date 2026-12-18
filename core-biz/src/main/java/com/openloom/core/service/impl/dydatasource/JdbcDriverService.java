package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dydatasource.JdbcDriverDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverFileDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverOptionDTO;
import com.openloom.core.domain.dydatasource.JdbcDriverQuery;
import com.openloom.core.domain.dydatasource.JdbcDriverUpdateDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.domain.dydatasource.SysJdbcDriverEntity;
import com.openloom.core.domain.dydatasource.SysJdbcDriverFileEntity;
import com.openloom.core.domain.dydatasource.proxy.SysJdbcDriverEntityProxy;
import com.openloom.core.event.JdbcDriverEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dydatasource.IJdbcDriverService;
import com.openloom.core.service.event.IEventBusService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 自定义 JDBC 驱动管理服务。
 * <p>上传：校验文件 → 内存解析 Driver 实现类 → 写入统一存储后端并记录 storageKey → 写主表与文件表。
 * 解析期不实例化驱动类，建池时才由 {@link JdbcDriverRuntimeRegistry} 按 driverId 从统一存储懒加载。</p>
 */
@Component
@Valid
@XSlf4j
public class JdbcDriverService extends BaseService<SysJdbcDriverEntity, SysJdbcDriverEntityProxy> implements IJdbcDriverService {
    /**
     * 单次上传文件数上限
     */
    private static final int MAX_FILES = 20;
    /**
     * 单个 JAR 大小上限（与 server.request.maxFileSize=40mb 一致）
     */
    private static final long MAX_SINGLE_SIZE = 40L * 1024 * 1024;
    /**
     * 单次上传总大小上限
     */
    private static final long MAX_TOTAL_SIZE = 100L * 1024 * 1024;
    /**
     * 驱动名称长度上限
     */
    private static final int MAX_NAME_LENGTH = 100;

    @Inject
    private JdbcDriverPaths driverPaths;
    @Inject
    private JdbcDriverFileStore fileStore;
    @Inject
    private JdbcDriverRuntimeRegistry runtimeRegistry;
    @Inject
    private IEventBusService eventBusService;

    @Override
    public List<SysDynamicDataSourceConfigDTO> getTypeOptions() {
        return db.queryable(SysDynamicDataSourceConfigEntity.class)
                .orderBy(c -> c.dbTypeName().asc())
                .select(SysDynamicDataSourceConfigDTO.class)
                .toList();
    }

    @Override
    public List<JdbcDriverDTO> getList(JdbcDriverQuery query) {
        String name = query == null ? null : trimToNull(query.getName());
        Long configId = query == null ? null : query.getConfigId();
        return query()
                .where(q -> {
                    if (configId != null) {
                        q.configId().eq(configId);
                    }
                    if (name != null) {
                        q.name().like(name);
                    }
                })
                .orderBy(q -> q.createTime().desc())
                .toList()
                .stream()
                .map(this::toDTO)
                .toList();
    }

    @Override
    public JdbcDriverDTO detail(Long id) {
        SysJdbcDriverEntity entity = require(id);
        JdbcDriverDTO dto = toDTO(entity);
        dto.setFiles(db.queryable(SysJdbcDriverFileEntity.class)
                .where(f -> f.driverId().eq(id))
                .orderBy(f -> f.sort().asc())
                .select(JdbcDriverFileDTO.class)
                .toList());
        return dto;
    }

    @Override
    @Transaction
    @Lock(value = LockKey.JDBC_DRIVER_EDIT, name = "JDBC驱动")
    public JdbcDriverDTO upload(UploadedFile[] files, Long configId, String name, String remark) {
        SysDynamicDataSourceConfigEntity config = requireConfig(configId);
        String driverName = validateName(name);
        AssertUtils.isTrue(!existsName(configId, driverName, null), "同类型下已存在同名驱动[" + driverName + "]");

        List<UploadedJar> jars = readJars(files);
        List<byte[]> contents = jars.stream().map(UploadedJar::bytes).toList();
        DriverJarScanner.ScanResult scan = DriverJarScanner.scan(contents);
        String checksum = sha256OfJars(contents);
        long totalSize = contents.stream().mapToLong(bytes -> bytes.length).sum();

        List<String> fileShas = jars.stream().map(jar -> HashUtils.sha256(jar.bytes())).toList();
        String uuid = UUID.randomUUID().toString();
        List<String> storageKeys = new ArrayList<>(jars.size());
        try {
            for (int i = 0; i < jars.size(); i++) {
                String storageKey = fileStore.keyOf(uuid, i + 1, jars.get(i).fileName());
                fileStore.store(storageKey, jars.get(i).bytes(), fileShas.get(i));
                storageKeys.add(storageKey);
            }

            SysJdbcDriverEntity entity = new SysJdbcDriverEntity();
            entity.setId(IdUtils.getId());
            entity.setName(driverName);
            entity.setConfigId(config.getId());
            entity.setDbType(config.getDbType());
            entity.setDbTypeName(config.getDbTypeName());
            entity.setDriverClassName(scan.defaultClass());
            entity.setClassNames(JsonUtils.serialize(scan.classNames()));
            entity.setDriverVersion(scan.version());
            entity.setFileCount(jars.size());
            entity.setTotalSize(totalSize);
            entity.setChecksum(checksum);
            entity.setEnable(true);
            entity.setRemark(trimToNull(remark));
            insert(entity);

            for (int i = 0; i < jars.size(); i++) {
                SysJdbcDriverFileEntity fileEntity = new SysJdbcDriverFileEntity();
                fileEntity.setId(IdUtils.getId());
                fileEntity.setDriverId(entity.getId());
                fileEntity.setFileName(jars.get(i).fileName());
                fileEntity.setStorageKey(storageKeys.get(i));
                fileEntity.setSha256(fileShas.get(i));
                fileEntity.setFileSize((long) jars.get(i).bytes().length);
                fileEntity.setMainJar(i == 0);
                fileEntity.setSort(i);
                db.insertable(fileEntity).executeRows();
            }
            log.info("自定义驱动[{}]上传成功，类型[{}]，解析驱动类{}个", driverName,
                    config.getDbTypeName(), scan.classNames().size());
            return toDTO(entity);
        } catch (RuntimeException | Error e) {
            storageKeys.forEach(fileStore::deleteQuietly);
            throw e;
        }
    }

    @Override
    @Transaction
    @Lock(value = LockKey.JDBC_DRIVER_EDIT, name = "JDBC驱动")
    public void update(JdbcDriverUpdateDTO dto) {
        SysJdbcDriverEntity entity = require(dto.getId());
        String driverName = validateName(dto.getName());
        AssertUtils.isTrue(!existsName(entity.getConfigId(), driverName, entity.getId()),
                "同类型下已存在同名驱动[" + driverName + "]");
        List<String> classNames = parseClassNames(entity.getClassNames());
        AssertUtils.isTrue(classNames.contains(dto.getDriverClassName()),
                "驱动类[" + dto.getDriverClassName() + "]不在该驱动已解析的类列表中");
        entity.setName(driverName);
        entity.setRemark(trimToNull(dto.getRemark()));
        entity.setDriverClassName(dto.getDriverClassName());
        if (dto.getEnable() != null) {
            entity.setEnable(dto.getEnable());
        }
        update(entity);
    }

    @Override
    @Transaction
    @Lock(value = LockKey.JDBC_DRIVER_EDIT, name = "JDBC驱动")
    public void enable(Long id, Boolean enable) {
        AssertUtils.notNull(enable, "启用状态不能为空");
        SysJdbcDriverEntity entity = require(id);
        entity.setEnable(enable);
        update(entity);
    }

    @Override
    @Transaction
    @Lock(value = LockKey.JDBC_DRIVER_EDIT, name = "JDBC驱动")
    public void delete(Long id) {
        SysJdbcDriverEntity entity = require(id);
        List<SysDynamicDataSourceEntity> refs = db.queryable(SysDynamicDataSourceEntity.class)
                .where(d -> d.driverId().eq(id))
                .toList();
        if (!refs.isEmpty()) {
            String names = refs.stream().limit(5).map(SysDynamicDataSourceEntity::getName)
                    .collect(Collectors.joining("、"));
            throw new BusinessException("驱动[" + entity.getName() + "]已被数据源引用，不能删除："
                    + names + (refs.size() > 5 ? " 等" : ""));
        }

        List<SysJdbcDriverFileEntity> files = db.queryable(SysJdbcDriverFileEntity.class)
                .where(f -> f.driverId().eq(id))
                .toList();
        db.deletable(SysJdbcDriverFileEntity.class)
                .where(f -> f.driverId().eq(id))
                .executeRows();
        deleteById(id);

        //事务提交后再清理运行态与存储对象并广播，避免回滚后误删文件
        afterTranCommit(() -> {
            runtimeRegistry.invalidate(id);
            eventBusService.publishAsync(new JdbcDriverEvent(BusinessType.DELETE, id));
            Set<Path> legacyDirs = new LinkedHashSet<>();
            for (SysJdbcDriverFileEntity file : files) {
                if (StringUtils.isNotEmpty(file.getStorageKey())) {
                    fileStore.deleteQuietly(file.getStorageKey());
                } else if (StringUtils.isNotEmpty(file.getPath())) {
                    try {
                        legacyDirs.add(driverPaths.resolve(file.getPath()).getParent());
                    } catch (IllegalArgumentException e) {
                        log.warn("驱动文件路径非法，跳过清理: {}", file.getPath());
                    }
                }
            }
            legacyDirs.forEach(this::deleteDirectoryQuietly);
            log.info("自定义驱动[{}]已删除", entity.getName());
        });
    }

    @Override
    public SysJdbcDriverEntity getById(Long id) {
        return queryById(id);
    }

    @Override
    public Map<Long, List<JdbcDriverOptionDTO>> getEnabledOptionsByConfigIds(Collection<Long> configIds) {
        if (configIds == null || configIds.isEmpty()) {
            return Map.of();
        }
        List<SysJdbcDriverEntity> drivers = db.queryable(SysJdbcDriverEntity.class)
                .where(d -> {
                    d.configId().in(configIds);
                    d.enable().eq(true);
                })
                .orderBy(d -> d.createTime().asc())
                .toList();
        Map<Long, List<JdbcDriverOptionDTO>> result = new LinkedHashMap<>();
        for (SysJdbcDriverEntity driver : drivers) {
            result.computeIfAbsent(driver.getConfigId(), key -> new ArrayList<>()).add(toOption(driver));
        }
        return result;
    }

    @Override
    public Map<Long, String> getNamesByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return db.queryable(SysJdbcDriverEntity.class)
                .where(d -> d.id().in(ids))
                .toList()
                .stream()
                .collect(Collectors.toMap(SysJdbcDriverEntity::getId, SysJdbcDriverEntity::getName));
    }

    private SysJdbcDriverEntity require(Long id) {
        AssertUtils.notNull(id, "驱动ID不能为空");
        SysJdbcDriverEntity entity = queryById(id);
        AssertUtils.notNull(entity, "驱动[" + id + "]不存在");
        return entity;
    }

    private SysDynamicDataSourceConfigEntity requireConfig(Long configId) {
        AssertUtils.notNull(configId, "数据库类型不能为空");
        SysDynamicDataSourceConfigEntity config = db.queryable(SysDynamicDataSourceConfigEntity.class)
                .where(c -> c.id().eq(configId))
                .firstOrNull();
        AssertUtils.notNull(config, "数据库类型配置不存在，请刷新后重试");
        return config;
    }

    private boolean existsName(Long configId, String name, Long excludeId) {
        return query()
                .where(q -> {
                    q.configId().eq(configId);
                    q.name().eq(name);
                    if (excludeId != null) {
                        q.id().ne(excludeId);
                    }
                })
                .firstOrNull() != null;
    }

    private List<UploadedJar> readJars(UploadedFile[] files) {
        if (files == null || files.length == 0) {
            throw new BusinessException("请选择要上传的驱动 JAR 文件");
        }
        if (files.length > MAX_FILES) {
            throw new BusinessException("一次最多上传 " + MAX_FILES + " 个 JAR 文件");
        }
        List<UploadedJar> result = new ArrayList<>();
        long total = 0;
        for (UploadedFile file : files) {
            if (file == null || isEmptyUpload(file)) {
                continue;
            }
            String fileName = file.getName();
            if (StringUtils.isEmpty(fileName) || !fileName.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                throw new BusinessException("只允许上传 .jar 文件: " + fileName);
            }
            byte[] bytes;
            try {
                bytes = file.getContentAsBytes();
            } catch (IOException e) {
                throw new BusinessException("读取上传文件失败: " + e.getMessage(), e);
            }
            if (bytes.length > MAX_SINGLE_SIZE) {
                throw new BusinessException("单个 JAR 不能超过 " + (MAX_SINGLE_SIZE / 1024 / 1024) + "MB: " + fileName);
            }
            total += bytes.length;
            if (total > MAX_TOTAL_SIZE) {
                throw new BusinessException("上传文件合计不能超过 " + (MAX_TOTAL_SIZE / 1024 / 1024) + "MB");
            }
            result.add(new UploadedJar(safeFileName(fileName), bytes));
        }
        if (result.isEmpty()) {
            throw new BusinessException("请选择要上传的驱动 JAR 文件");
        }
        return result;
    }

    /**
     * UploadedFile.isEmpty() 在 Solon 中声明抛 IOException，统一转为业务异常
     */
    private static boolean isEmptyUpload(UploadedFile file) {
        try {
            return file.isEmpty();
        } catch (IOException e) {
            throw new BusinessException("读取上传文件失败: " + e.getMessage(), e);
        }
    }

    private static String validateName(String name) {
        String value = trimToNull(name);
        AssertUtils.notNull(value, "驱动名称不能为空");
        AssertUtils.isTrue(value.length() <= MAX_NAME_LENGTH,
                "驱动名称长度不能超过" + MAX_NAME_LENGTH);
        return value;
    }

    private JdbcDriverDTO toDTO(SysJdbcDriverEntity entity) {
        JdbcDriverDTO dto = new JdbcDriverDTO();
        dto.setId(entity.getId());
        dto.setName(entity.getName());
        dto.setConfigId(entity.getConfigId());
        dto.setDbType(entity.getDbType());
        dto.setDbTypeName(entity.getDbTypeName());
        dto.setDriverClassName(entity.getDriverClassName());
        dto.setClassNames(parseClassNames(entity.getClassNames()));
        dto.setDriverVersion(entity.getDriverVersion());
        dto.setFileCount(entity.getFileCount());
        dto.setTotalSize(entity.getTotalSize());
        dto.setChecksum(entity.getChecksum());
        dto.setEnable(entity.getEnable());
        dto.setRemark(entity.getRemark());
        dto.setCreateTime(entity.getCreateTime());
        return dto;
    }

    private JdbcDriverOptionDTO toOption(SysJdbcDriverEntity entity) {
        JdbcDriverOptionDTO option = new JdbcDriverOptionDTO();
        option.setDriverId(entity.getId());
        option.setName(entity.getName());
        option.setDriverClassName(entity.getDriverClassName());
        option.setDriverVersion(entity.getDriverVersion());
        return option;
    }

    private static List<String> parseClassNames(String json) {
        if (StringUtils.isEmpty(json)) {
            return List.of();
        }
        try {
            String[] values = JsonUtils.deserialize(json, String[].class);
            return values == null ? List.of() : List.of(values);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String sha256OfJars(List<byte[]> jars) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] jar : jars) {
                digest.update(jar);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JDK 不支持 SHA-256", e);
        }
    }

    /**
     * 文件名消毒：只保留最后一段，替换路径分隔与特殊字符，避免越出驱动目录
     */
    private static String safeFileName(String original) {
        String name = original == null ? "driver.jar" : original.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
        if (StringUtils.isEmpty(name)) {
            name = "driver.jar";
        }
        return name.length() > 200 ? name.substring(name.length() - 200) : name;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    log.warn("删除驱动文件失败: {}", path, e);
                }
            });
        } catch (IOException e) {
            log.warn("清理驱动目录失败: {}", dir, e);
        }
    }

    /**
     * 待落盘的上传 JAR
     */
    private record UploadedJar(String fileName, byte[] bytes) {
    }
}
