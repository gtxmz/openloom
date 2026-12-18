package com.openloom.core.script.analysis;

import org.noear.liquor.eval.CodeSpec;

/**
 * 脚本分析场景档案：声明集与返回类型由现有运行期 CodeSpec 构建方法提供，分析器不复制任何业务参数
 */
@FunctionalInterface
public interface ScriptAnalysisProfile {
    /**
     * 按脚本内容构建代码声明
     *
     * @param content 脚本源码
     * @return 代码声明（声明集单一事实源）
     */
    CodeSpec buildCodeSpec(String content);
}
