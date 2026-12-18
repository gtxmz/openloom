package com.openloom.core.domain.onlineComp;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.Pattern;

import java.time.LocalDateTime;

/**
 * 在线组件保存 DTO
 * <p>meta / sourcePc / sourceMobile / artifact* / compilerVersion 为<b>生效内容</b>，
 * draft* 前缀字段为<b>未发布草稿</b>；hasDraft / latestVersion / platform 为只读回显。</p>
 *
 */
@Data
public class SysOnlineCompDTO {
    /**
     * 主键 ID
     */
    private Long id;
    /**
     * 组件编码，页面设计器中的类型为 x-online-{code}
     */
    @NotBlank(message = "组件编码不能为空")
    @Length(max = 50, message = "组件编码长度不能超过50")
    @Pattern(value = "^[a-z][a-z0-9-]{1,49}$", message = "组件编码只能由小写字母、数字和短横线组成，且以字母开头")
    private String code;
    /**
     * 组件名称
     */
    @NotBlank(message = "组件名称不能为空")
    @Length(max = 100, message = "组件名称长度不能超过100")
    private String name;
    /**
     * 组件图标
     */
    @Length(max = 100, message = "组件图标长度不能超过100")
    private String icon;
    /**
     * 物料分组名称
     */
    @Length(max = 50, message = "物料分组名称长度不能超过50")
    private String groupName;
    /**
     * 组件说明
     */
    @Length(max = 500, message = "组件说明长度不能超过500")
    private String description;
    /**
     * 组件元数据 JSON（props、events、methods、slots、isContainer、defaultSchema）
     */
    @NotBlank(message = "组件元数据不能为空")
    private String meta;
    /**
     * PC 端 SFC 源码
     */
    private String sourcePc;
    /**
     * 移动端 SFC 源码
     */
    private String sourceMobile;
    /**
     * PC 端编译产物 JSON
     */
    private String artifactPc;
    /**
     * 移动端编译产物 JSON
     */
    private String artifactMobile;
    /**
     * 编译产物对应的编译器版本
     */
    @Length(max = 20, message = "编译器版本长度不能超过20")
    private String compilerVersion;
    /**
     * 发布状态（只读，详情返回）
     */
    private OnlineCompStatus status;
    /**
     * 当前发布版本号（只读，详情返回）
     */
    private Integer version;
    /**
     * 草稿产物哈希（只读，详情返回）
     */
    private String artifactHash;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 排序
     */
    private Integer sort;
    /**
     * 草稿元数据 JSON（只读回显）
     */
    private String draftMeta;
    /**
     * PC 端草稿 SFC 源码（只读回显）
     */
    private String draftSourcePc;
    /**
     * 移动端草稿 SFC 源码（只读回显）
     */
    private String draftSourceMobile;
    /**
     * 草稿保存时间（只读回显）
     */
    private LocalDateTime draftUpdateTime;
    /**
     * 是否存在未发布草稿（只读回显）
     */
    private Boolean hasDraft;
    /**
     * 最新版本号（只读回显，max(当前生效版本, 版本表最大版本)）
     */
    private Integer latestVersion;
    /**
     * 适用平台（只读回显：pc / mobile / all）
     */
    private String platform;
    /**
     * 历史最大版本号（只读回显，用于计算 latestVersion）
     */
    private Integer maxVersion;
}
