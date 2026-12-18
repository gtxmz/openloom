package com.openloom.core.domain.onlineComp;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 在线组件引用检查结果
 *
 */
@Data
public class OnlineCompRefsDTO {
    /**
     * 组件编码
     */
    private String code;
    /**
     * 引用清单（当前生效 + 草稿 + 历史版本）
     */
    private List<OnlineCompRefDTO> list = new ArrayList<>();
    /**
     * 阻断删除的引用数（当前生效 + 未发布草稿）
     */
    private Integer blockingCount = 0;
    /**
     * 仅历史版本引用数（不会阻断删除）
     */
    private Integer historyCount = 0;
}
