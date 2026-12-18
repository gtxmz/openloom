package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 源侧对象清单项：正式区据此判定「目标存在而源侧不存在」的对象与版本行（镜像删除依据）。
 * <p>
 * 只带判定所需的最小信息：对象类型、ID 与版本号集合；行内容由包内 bundle 承载。
 */
@Data
public class SyncSourceObject {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象 ID
     */
    private Long id;
    /**
     * 版本号集合（升序），无版本管理的对象为空
     */
    private List<Integer> versions = new ArrayList<>();
}
