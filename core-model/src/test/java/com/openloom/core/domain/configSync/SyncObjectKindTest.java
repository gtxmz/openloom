package com.openloom.core.domain.configSync;

import com.openloom.common.exception.NotAllowedException;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dict.SysDictItemEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompVersionEntity;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 同步对象类型元数据测试：从属对象（模型字段、字典项）不可作为同步入口，其身份由父对象类型与外键声明。
 */
class SyncObjectKindTest {

    @Test
    void ownedKindsAreNotSelectable() {
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned()) {
                assertFalse(kind.isSelectable(), kind.getLabel() + " 不应作为同步入口");
            } else {
                assertTrue(kind.isSelectable(), kind.getLabel() + " 应可作为同步入口");
            }
        }
    }

    @Test
    void dataModelFieldBelongsToDataModel() {
        var kind = SyncObjectKind.DATA_MODEL_FIELD;
        assertTrue(kind.isOwned(), "模型字段应是从属对象");
        assertEquals(SyncObjectKind.DATA_MODEL, kind.getOwner());
        assertEquals("modelId", kind.getOwnerForeignKey());
        assertFalse(kind.hasVersions(), "模型字段无版本管理");
        var businessKeys = kind.getBusinessKeyFields();
        assertEquals(2, businessKeys.length);
        assertEquals("modelId", businessKeys[0], "从属对象业务键应含父外键，避免不同模型下同名字段互相误判");
        assertEquals("fieldKey", businessKeys[1]);
    }

    @Test
    void dictItemBelongsToDict() {
        var kind = SyncObjectKind.DICT_ITEM;
        assertTrue(kind.isOwned(), "字典项应是从属对象");
        assertEquals(SyncObjectKind.DICT, kind.getOwner());
        assertEquals("dictId", kind.getOwnerForeignKey());
        assertFalse(kind.hasVersions(), "字典项无版本管理");
        var businessKeys = kind.getBusinessKeyFields();
        assertEquals(2, businessKeys.length);
        assertEquals("dictId", businessKeys[0], "从属对象业务键应含父外键，避免不同字典下同值互相误判");
        assertEquals("value", businessKeys[1]);
    }

    @Test
    void dictIsSelectableWithCodeBusinessKey() {
        var kind = SyncObjectKind.DICT;
        assertTrue(kind.isSelectable(), "字典应可作为同步入口");
        assertFalse(kind.isOwned(), "字典是顶层对象");
        assertEquals("sys_dict", kind.getTableName());
        var businessKeys = kind.getBusinessKeyFields();
        assertEquals(1, businessKeys.length);
        assertEquals("code", businessKeys[0], "字典身份由编码判定（编码在租户内唯一）");
    }

    @Test
    void independentKindsHaveNoOwner() {
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned()) {
                continue;
            }
            assertNull(kind.getOwner(), kind.getLabel() + " 不应有父对象");
            assertNull(kind.getOwnerForeignKey(), kind.getLabel() + " 不应有父外键");
        }
    }

    @Test
    void ofResolvesVersionEntityToMainKind() {
        assertEquals(SyncObjectKind.BIZ_VIEW, SyncObjectKind.of(SysBizViewEntity.class));
        assertEquals(SyncObjectKind.BIZ_VIEW, SyncObjectKind.of(SysBizViewVersionEntity.class), "版本实体归属主对象类型");
        assertEquals(SyncObjectKind.DATA_MODEL_FIELD, SyncObjectKind.of(SysBizDataModelFieldEntity.class));
        assertEquals(SyncObjectKind.DICT, SyncObjectKind.of(SysDictEntity.class));
        assertEquals(SyncObjectKind.DICT_ITEM, SyncObjectKind.of(SysDictItemEntity.class));
        assertNull(SyncObjectKind.of(String.class), "非同步实体应返回 null");
        assertNull(SyncObjectKind.of(null));
    }

    @Test
    void freezeGuardCoversDictWrites() {
        var original = readFrozen();
        writeFrozen(Boolean.TRUE);
        try {
            assertThrows(NotAllowedException.class, () -> ConfigFreezeGuard.check(SysDictEntity.class),
                    "冻结时字典不应允许本地写入");
            assertThrows(NotAllowedException.class, () -> ConfigFreezeGuard.check(SysDictItemEntity.class),
                    "冻结时字典项不应允许本地写入");
            assertDoesNotThrow(() -> ConfigFreezeGuard.runInSync(
                            () -> ConfigFreezeGuard.check(SysDictEntity.class)),
                    "同步落库旁路应放行字典写入");
        } finally {
            writeFrozen(original);
        }
    }

    /**
     * 读取冻结开关原值（测试结束还原，避免污染其他用例）
     *
     * @return 原值，未初始化时为 null
     */
    private static Object readFrozen() {
        try {
            Field field = ConfigFreezeGuard.class.getDeclaredField("frozen");
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 写入冻结开关（绕过部署配置，直接驱动开关两种状态）
     *
     * @param value 开关值
     */
    private static void writeFrozen(Object value) {
        try {
            Field field = ConfigFreezeGuard.class.getDeclaredField("frozen");
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void tableNamesComeFromEntityAnnotation() {
        for (var kind : SyncObjectKind.values()) {
            assertNotNull(kind.getTableName(), kind.getLabel() + " 缺表名");
            assertTrue(kind.getTableName().startsWith("sys_"), kind.getLabel() + " 表名应带 sys_ 前缀：" + kind.getTableName());
            if (kind.hasVersions()) {
                assertNotNull(kind.getVersionTableName(), kind.getLabel() + " 缺版本表名");
                assertNotNull(kind.getVersionForeignKey(), kind.getLabel() + " 缺版本外键");
            } else {
                assertNull(kind.getVersionTableName(), kind.getLabel() + " 不应有版本表名");
            }
        }
    }

    @Test
    void onlineCompIsSelectableWithVersionsAndCodeBusinessKey() {
        var kind = SyncObjectKind.ONLINE_COMP;
        assertTrue(kind.isSelectable(), "在线组件应可作为同步入口");
        assertFalse(kind.isOwned(), "在线组件是顶层对象");
        assertTrue(kind.hasVersions(), "在线组件有版本表");
        assertEquals("compId", kind.getVersionForeignKey());
        assertEquals("sys_online_comp", kind.getTableName());
        assertEquals("sys_online_comp_version", kind.getVersionTableName());
        var businessKeys = kind.getBusinessKeyFields();
        assertEquals(1, businessKeys.length);
        assertEquals("code", businessKeys[0], "组件是全局配置，身份只由编码判定");
    }

    @Test
    void onlineCompDeclaredBetweenQueryPlanAndBizView() {
        assertEquals(SyncObjectKind.QUERY_PLAN.ordinal() + 1, SyncObjectKind.ONLINE_COMP.ordinal(),
                "声明顺序决定落库顺序：组件先于引用它的视图/页面，镜像删除时反过来");
        assertEquals(SyncObjectKind.ONLINE_COMP.ordinal() + 1, SyncObjectKind.BIZ_VIEW.ordinal());
    }

    @Test
    void ofResolvesOnlineCompEntities() {
        assertEquals(SyncObjectKind.ONLINE_COMP, SyncObjectKind.of(SysOnlineCompEntity.class));
        assertEquals(SyncObjectKind.ONLINE_COMP, SyncObjectKind.of(SysOnlineCompVersionEntity.class),
                "版本实体归属主对象类型");
    }

    @Test
    void freezeGuardCoversOnlineCompWrites() {
        var original = readFrozen();
        writeFrozen(Boolean.TRUE);
        try {
            assertThrows(NotAllowedException.class, () -> ConfigFreezeGuard.check(SysOnlineCompEntity.class),
                    "冻结时在线组件不应允许本地写入");
            assertThrows(NotAllowedException.class, () -> ConfigFreezeGuard.check(SysOnlineCompVersionEntity.class),
                    "冻结时在线组件版本行不应允许本地写入");
            assertDoesNotThrow(() -> ConfigFreezeGuard.runInSync(
                            () -> ConfigFreezeGuard.check(SysOnlineCompEntity.class)),
                    "同步落库旁路应放行在线组件写入");
        } finally {
            writeFrozen(original);
        }
    }
}
