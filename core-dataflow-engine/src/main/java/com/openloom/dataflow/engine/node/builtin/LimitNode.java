package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.Batch;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 限行节点：跳过 offset 行后最多返回 count 行（流式，不物化）。
 *
 * @since 0.0.1
 */
@Component
public class LimitNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:limit";
    }

    @Override
    public String displayName() {
        return "限行";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public String description() {
        return "跳过前 N 行后最多返回 M 行（流式）";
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
    public List<PropertyField> propertySchema() {
        return List.of(
                PropertyField.number("offset", "跳过行数", 0),
                PropertyField.number("count", "返回行数", 100)
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        int offset = Math.max(0, ctx.intOf("offset", 0));
        int count = ctx.intOf("count", 100);
        long upstreamEstimate = upstream.estimatedRows();
        long estimated;
        if (count > 0) {
            estimated = upstreamEstimate > 0 ? Math.min(count, upstreamEstimate) : count;
        } else {
            estimated = upstreamEstimate;
        }
        Iterator<Batch> source = upstream.batches();
        Iterator<Batch> limited = new Iterator<>() {
            /**
             * 待跳过行数（行级口径）
             */
            private long skip = offset;
            /**
             * 已输出行数（行级口径）
             */
            private long emitted;
            /**
             * 是否已预取
             */
            private Batch nextBatch;
            /**
             * 是否已到末尾
             */
            private boolean finished;

            /**
             * 预取下一批（整批跳过 + 边界批截断）
             */
            private void advance() {
                if (nextBatch != null || finished) {
                    return;
                }
                if (count > 0 && emitted >= count) {
                    finished = true;
                    return;
                }
                while (true) {
                    if (!source.hasNext()) {
                        finished = true;
                        return;
                    }
                    Batch input = source.next();
                    List<Row> rows = input.rows();
                    int start = 0;
                    if (skip > 0) {
                        if (skip >= rows.size()) {
                            skip -= rows.size();
                            continue;
                        }
                        start = (int) skip;
                        skip = 0;
                    }
                    int available = rows.size() - start;
                    int take = available;
                    if (count > 0) {
                        take = (int) Math.min(available, count - emitted);
                    }
                    if (take <= 0) {
                        finished = true;
                        upstream.close();
                        return;
                    }
                    nextBatch = new Batch(input.number(), rows.subList(start, start + take));
                    emitted += take;
                    if (count > 0 && emitted >= count) {
                        finished = true;
                        upstream.close();
                    }
                    return;
                }
            }

            @Override
            public boolean hasNext() {
                advance();
                return nextBatch != null;
            }

            @Override
            public Batch next() {
                advance();
                if (nextBatch == null) {
                    throw new NoSuchElementException();
                }
                Batch batch = nextBatch;
                nextBatch = null;
                return batch;
            }
        };
        return new DataSet[]{StreamDataSet.of(upstream, upstream.columns(), limited, estimated)};
    }
}
