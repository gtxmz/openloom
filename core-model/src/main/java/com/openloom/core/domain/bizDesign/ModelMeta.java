package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 模型元数据聚合快照（引擎数据链的运行期缓存值对象，由 BizModelMetaService 装载与缓存）。
 *
 * <p>方言安全铁律：只放原始实体行——model/fields/subModels 可安全缓存；
 * 一切经 NameConversion 现场推导的物理列名、dialect 推导的建表语句/索引等产物严禁入缓存，
 * 由使用处现场计算（多数据源下物理列名随方言变化，缓存会串味）。</p>
 *
 * <p>缓存读写两侧均走 JSON 序列化往返（Redis 与 Caffeine 两实现一致），本类须保持 JSON 可往返。</p>
 */
@Data
public final class ModelMeta {
    /**
     * 模型行（组装时必非 null；模型不存在时装载侧整体返回 null，不生成半空 Meta）
     */
    private SysBizDataModelEntity model;
    /**
     * 该模型的字段行（sort 升序，与直接查库的加载顺序一致）
     */
    private List<SysBizDataModelFieldEntity> fields;
    /**
     * 该模型的子模型行（mainModelId 匹配、id 升序；无子表时为空列表）
     */
    private List<SysBizDataModelEntity> subModels;
}
