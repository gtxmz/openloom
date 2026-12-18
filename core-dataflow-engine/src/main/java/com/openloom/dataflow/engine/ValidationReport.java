package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据处理流定义校验报告：结构化问题清单 + 不阻断保存的提示。
 * <p>校验器同时提供两种模式：抛异常模式（保存/发布/试运行/运行等既有链路，收集器传 null，
 * 首个问题即按原异常类型抛出）与收集模式（AI 生成与画布校验，收集器非 null，逐条记录不中断）。</p>
 *
 * @param definition 解析后的定义（解析失败时为 null）
 * @param issues     阻断问题清单（空清单=校验通过）
 * @param warnings   不阻断提示（写入串行等）
 * @since 0.0.1
 */
public record ValidationReport(DfDefinition definition, List<Issue> issues, List<String> warnings) {

    /**
     * 问题级别：错误（必须修复）
     */
    public static final String LEVEL_ERROR = "ERROR";
    /**
     * 问题分类：定义 JSON 解析失败
     */
    public static final String CODE_PARSE = "PARSE";
    /**
     * 问题分类：结构（节点/连线/端口/入出边数/环路）
     */
    public static final String CODE_STRUCTURE = "STRUCTURE";
    /**
     * 问题分类：节点属性（必填/控件类型/字段规则/节点自身校验）
     */
    public static final String CODE_PROPERTY = "PROPERTY";
    /**
     * 问题分类：预定义变量（常量重名）
     */
    public static final String CODE_VAR = "VAR";
    /**
     * 问题分类：条件分支连线约束
     */
    public static final String CODE_EDGE_CONDITION = "EDGE_CONDITION";
    /**
     * 问题分类：内部流程（嵌套层数/解析/结构）
     */
    public static final String CODE_SUBFLOW = "SUBFLOW";
    /**
     * 问题分类：宿主场景规则（接口输出唯一/末端等）
     */
    public static final String CODE_SCENE = "SCENE";

    /**
     * 单条校验问题
     *
     * @param level   问题级别
     * @param nodeId  可定位的画布节点ID（内部流程问题填容器节点ID；与具体节点无关时为空）
     * @param field   关联属性名（属性级问题；与属性无关时为空）
     * @param code    问题分类
     * @param message 问题说明
     */
    public record Issue(String level, String nodeId, String field, String code, String message) {
    }

    /**
     * 问题收集槽（收集模式）
     */
    public interface Sink {
        /**
         * 记录一条问题
         *
         * @param code    问题分类
         * @param nodeId  节点ID
         * @param field   属性名
         * @param message 问题说明
         */
        void add(String code, String nodeId, String field, String message);
    }

    /**
     * 问题收集器（收集模式默认实现）
     */
    public static final class Collector implements Sink {
        /**
         * 已收集问题
         */
        private final List<Issue> issues = new ArrayList<>();

        @Override
        public void add(String code, String nodeId, String field, String message) {
            issues.add(new Issue(LEVEL_ERROR, nodeId, field, code, message));
        }

        /**
         * 已收集问题快照
         *
         * @return 问题清单
         */
        public List<Issue> issues() {
            return List.copyOf(issues);
        }

        /**
         * 是否无问题
         *
         * @return 无问题返回 true
         */
        public boolean isEmpty() {
            return issues.isEmpty();
        }
    }

    /**
     * 异常转可读文案（业务异常拼接标题与明细，其余取消息）
     *
     * @param e 异常
     * @return 文案
     */
    public static String describe(Throwable e) {
        if (e instanceof BusinessException business) {
            var title = business.getTitle();
            var msg = business.getMsg();
            if (msg != null && !msg.isBlank()) {
                return title != null && !title.isBlank() && !title.equals(msg) ? title + "：" + msg : msg;
            }
        }
        var message = e.getMessage();
        return message == null || message.isBlank() ? "校验失败" : message;
    }
}
