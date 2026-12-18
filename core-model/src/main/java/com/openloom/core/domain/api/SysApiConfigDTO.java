package com.openloom.core.domain.api;

import com.easy.query.core.annotation.Column;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

@Data
public class SysApiConfigDTO {
    private Long id;
    /**
     * 接口编码
     */
    @NotBlank(message = "接口编码不能为空")
    @Length(max = 50, message = "接口编码长度不能超过50")//要调整为更长需要先修改数据库表结构
    private String code;
    /**
     * 接口名称
     */
    @NotBlank(message = "接口名称不能为空")
    @Length(max = 100, message = "接口名称长度不能超过100")//要调整为更长需要先修改数据库表结构
    private String name;
    /**
     * 备注
     */
    @Length(max = 1000, message = "备注长度不能超过1000")//要调整为更长需要先修改数据库表结构
    private String remarks;
    /**
     * 接口地址
     */
    @NotBlank(message = "接口地址不能为空")
    @Length(max = 2000, message = "url地址长度不能超过2000")//要调整为更长需要先修改数据库表结构
    private String url;
    /**
     * 请求方法
     */
    @NotNull(message = "请求方法不能为空")
    @Column(conversion = EasyQueryEnumStringConverter.class)
    private HttpMethodEnum method;
    /**
     * 脚本，执行请求前调用，可以增加或修改请求内容
     */
    @Length(max = 2000, message = "脚本长度不能超过2000")//要调整为更长需要先修改数据库表结构
    private String script;
    /**
     * 要额外添加的请求头
     */
    private Map<String, List<String>> headerMap;
    /**
     * 接口对应的客户端id
     */
    @NotNull(message = "接口对应的客户端id不能为空")
    private Long clientId;
    /**
     * JsonPath表达式，用于判断接口调用是否成功
     */
    @Length(max = 255, message = "JsonPath表达式长度不能超过255")//要调整为更长需要先修改数据库表结构
    private String jsonPath;
    /**
     * 结果分析器，用于判定请求的响应是否符合预期，不符合就是请求失败
     */
    @Length(max = 2000, message = "结果分析器长度不能超过2000")//要调整为更长需要先修改数据库表结构
    private String resultAnalyzer;
    /**
     * 重试间隔（秒）仅异步调用会重试
     */
    private Integer interval;
    /**
     * 最大重试次数，仅异步调用会重试
     */
    private Integer maxRetry;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @Max(value = 86400, message = "脚本执行超时不能大于86400秒（24小时）")
    @Min(value = 1, message = "脚本执行超时不能小于1秒")
    private Integer timeout;
    /**
     * 是否可删除
     */
    @NotNull(message = "是否可删除不能为空")
    private Boolean deletable;

    public SysApiConfigEntity toEntity() {
        return BeanUtils.copyProperties(this, SysApiConfigEntity.class);
    }
}
