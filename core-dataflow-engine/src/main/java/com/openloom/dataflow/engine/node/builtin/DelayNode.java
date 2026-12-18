package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.List;
import java.util.Map;

/**
 * 延时等待节点：流程暂停指定时长后透传上游数据（流式，不分片处理行）。
 * <p>等待按 {@value #SLICE_MILLIS} 毫秒切片轮询取消标记，取消后立即中止；
 * 试运行（dryRun）不实际等待，便于快速预览。</p>
 *
 * @since 0.0.1
 */
@Component
public class DelayNode implements NodeHandler {
    /**
     * 等待切片（毫秒）
     */
    private static final long SLICE_MILLIS = 250L;
    /**
     * 最短等待（毫秒）
     */
    private static final int MIN_DURATION_MS = 100;
    /**
     * 最长等待（毫秒）：24 小时
     */
    private static final int MAX_DURATION_MS = 86_400_000;

    @Override
    public String type() {
        return "builtin:delay";
    }

    @Override
    public String displayName() {
        return "延时等待";
    }

    @Override
    public String group() {
        return "flow";
    }

    @Override
    public String description() {
        return "流程暂停指定时长后继续（可随时取消；试运行不实际等待）";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public boolean memResident() {
        return false;
    }

    @Override
    public boolean startsBeforeHandle() {
        return true;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(PropertyField.number("durationMs", "等待时长（毫秒）", 1000)
                .withNote("范围 100 毫秒 ~ 24 小时（86400000 毫秒）；试运行时跳过实际等待"));
    }

    @Override
    public void validate(Map<String, Object> properties) {
        int duration = durationOf(properties);
        AssertUtils.isTrue(duration >= MIN_DURATION_MS && duration <= MAX_DURATION_MS,
                "延时等待时长需在 " + MIN_DURATION_MS + " ~ " + MAX_DURATION_MS + " 毫秒之间，实际 " + duration);
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        int duration = durationOf(ctx.properties());
        if (!ctx.dryRun() && duration > 0) {
            long deadline = System.currentTimeMillis() + duration;
            while (true) {
                if (ctx.isCanceled()) {
                    throw new BusinessException("节点[" + ctx.nodeName() + "]等待已取消");
                }
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    break;
                }
                try {
                    Thread.sleep(Math.min(remain, SLICE_MILLIS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new BusinessException("节点[" + ctx.nodeName() + "]等待被中断");
                }
            }
        }
        return new DataSet[]{inputs.getFirst()};
    }

    /**
     * 读取等待时长（毫秒）
     *
     * @param properties 节点配置
     * @return 等待时长
     */
    private int durationOf(Map<String, Object> properties) {
        Object value = properties == null ? null : properties.get("durationMs");
        if (value == null) {
            return 1000;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new BusinessException("延时等待时长必须是整数毫秒，实际 " + value);
        }
    }
}
