package com.openloom.core.domain.api;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.api.proxy.SysApiConfigEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;
import java.util.Map;

@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_api_config", comment = "接口配置信息")
@TableIndex(name = "api_client", fields = {"clientId"}, comment = "（client_id 外键）：按客户端检索接口配置")
@TableIndex(name = "comp_api_config", fields = {"compId"}, comment = "按公司/租户检索接口配置")
@TableIndex(name = "idx_apicfg_comp_code", fields = {"compId", "code"}, comment = "按公司+编码定位接口配置的主查询路径")
@EasyAlias("apiConfig")
@EntityFileProxy
@FieldNameConstants
public class SysApiConfigEntity extends CompEntity implements ProxyEntityAvailable<SysApiConfigEntity, SysApiConfigEntityProxy> {
    /**
     * 接口编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "接口编码")
    private String code;
    /**
     * 接口名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "接口名称")
    private String name;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "备注")
    private String remarks;
    /**
     * 接口地址
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "接口地址")
    private String url;
    /**
     * 请求方法
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "http请求方式")
    private HttpMethodEnum method;
    /**
     * 要额外添加的请求头
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "要额外添加的请求头")
    private Map<String,List<String>> headerMap;
    /**
     * 接口对应的客户端id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "接口对应的客户端id")
    private Long clientId;
    /**
     * JsonPath表达式，用于判断接口调用是否成功
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "JsonPath表达式，用于判断接口调用是否成功")
    private String jsonPath;
    /**
     * 结果分析器，用于判定请求的响应是否符合预期，不符合就是请求失败
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000,
            comment = "结果分析器，用于判定请求的响应是否符合预期，不符合就是请求失败")
    private String resultAnalyzer;
    /**
     *重试间隔（秒）仅异步调用会重试
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "重试间隔（秒）仅异步调用会重试")
    private Integer interval;
    /**
     * 最大重试次数，仅异步调用会重试
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "最大重试次数，仅异步调用会重试")
    private Integer maxRetry;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本执行超时（秒），空=按场景默认")
    private Integer timeout;
    /**
     * 脚本，执行请求前调用，可以增加或修改请求内容
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "脚本，执行请求前调用，可以增加或修改请求内容")
    private String script;
    /**
     * 是否可删除
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否可删除")
    private Boolean deletable;
    /**
     * okhttp请求客户端配置
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.clientId)
    private SysApiClientEntity client;
    public SysApiConfigDTO toDTO() {
        return BeanUtils.copyProperties(this, SysApiConfigDTO.class);
    }
}
