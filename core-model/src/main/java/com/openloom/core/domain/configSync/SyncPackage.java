package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 配置同步包：测试区 → 正式区传输的完整载荷（manifest 留痕 + 按对象类型分组的对象数据）。
 */
@Data
public class SyncPackage {
    /**
     * 包清单
     */
    private SyncManifest manifest;
    /**
     * 对象数据（按依赖顺序排列，正式区按同序落库）
     */
    private List<SyncObjectBundle> bundles = new ArrayList<>();
    /**
     * 源侧全量清单（全部可同步入口对象及其版本号集合）：
     * 正式区据此判定「目标存在而源侧不存在」的对象与版本行，作为镜像删除依据
     */
    private List<SyncSourceObject> sourceInventory = new ArrayList<>();
    /**
     * 配置引用 ID 清单（源侧解析出的、指向同步对象的引用）：正式区据此做依赖存在性校验，
     * 非同步范围的对象（用户/角色/部门等）不会进入本清单，避免误判缺失
     */
    private Set<Long> configRefIds = new LinkedHashSet<>();
    /**
     * 组织引用清单（角色/岗位/部门编码与人员账号，只记录不搬运）：正式区据此判定包内工作流
     * 引用的组织数据在本环境能否解析
     */
    private SyncOrgRefs orgRefs = new SyncOrgRefs();
}
