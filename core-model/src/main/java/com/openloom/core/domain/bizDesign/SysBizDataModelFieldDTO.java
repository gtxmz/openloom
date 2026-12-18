package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * {@link SysBizDataModelFieldEntity}
 */
@Data
public class SysBizDataModelFieldDTO {
    protected Long id;
    @NotNull(message = "所属数据模型ID不能为空")
    private Long modelId;
    @NotBlank(message = "字段名称不能为空")
    @Length(max = 50, message = "字段名称长度不能超过50个字符")
    private String name;
    @NotBlank(message = "数据库字段名不能为空")
    @Length(max = 50, message = "数据库字段名长度不能超过50个字符")
    private String fieldKey;
    @NotBlank(message = "字段类型不能为空")
    @Length(max = 20, message = "字段类型长度不能超过20个字符")
    private String type;
    private Integer length;
    /**
     * 小数位数（type=DECIMAL时使用，不能超过length）
     */
    private Integer scale;
    @NotNull(message = "是否必填不能为空")
    private Boolean required;
    private Integer sort;
    @Length(max = 500, message = "默认值长度不能超过500个字符")
    private String defaultValue;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    private Long dictId;
    @Length(max = 20, message = "数据模型来源长度不能超过20个字符")
    private String objectSource;
    private Long refModuleId;
    private Long refBusinessId;
    private Long refModelId;
    private Boolean builtIn;
    /**
     * 是否派生字段（值由前端联动脚本按其他字段算出，豁免流程节点字段权限的越权校验）
     */
    private Boolean derived;
    /**
    * 是否隐藏：仅设计态配置界面不可见，物理列与运行态照常
    */
    private Boolean hidden;

    /**
    * 加密方式（NONE/AES/TOKEN）：写入自动加密、读取自动解密；切换方式不处理存量数据（需人工处理）
    */
    private String encryptType;

    /**
     * 计算方式：FORMULA 公式 / LOOKUP 关联取值 / EXTERNAL 外部取值 / SCRIPT 脚本；空=普通字段
     */
    @Length(max = 20, message = "计算方式长度不能超过20个字符")
    private String calcType;

    /**
     * 计算配置JSON：表达式/依赖声明/失败策略/精度/试算开关等（结构见 BizCalcConfig）
     */
    private String calcConfig;

    /**
     * 是否启用计算
     */
    private Boolean calcEnabled;

    /**
     * 计算存储：MATERIALIZED 物化落库(C2) / READ_TIME 读时展示(C3)
     */
    @Length(max = 20, message = "计算存储长度不能超过20个字符")
    private String calcStorage;

    /**
     * 外部只读模型字段对应的外部列名（仅 storageType=EXTERNAL 的模型生效；空=与 fieldKey 相同，主键 id 缺省为 id）
     */
    @Length(max = 100, message = "外部列名长度不能超过100个字符")
    private String extColumn;

    /**
     * 平台加密列运行期标记（AES/TOKEN，仅响应、不落库、请求不信任）：
     * 字段行命中平台实体自带加密列（如 sys_user.totp_secret）时为该列的平台读写口径，
     * 供前端提示与加密选项收窄；服务端每次查询按白名单/视图映射重算，前端提交值一律忽略
     */
    private String platformEncryptType;

    public SysBizDataModelFieldEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizDataModelFieldEntity.class);
    }
}
