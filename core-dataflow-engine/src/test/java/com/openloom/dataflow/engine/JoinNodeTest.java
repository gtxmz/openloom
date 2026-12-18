package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.JoinNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 关联节点回归：四种关联语义、右列重名后缀、左侧流式迭代与输出预算约束
 *
 * @since 0.0.1
 */
class JoinNodeTest {

    private static final List<ColumnSchema> LEFT_COLUMNS =
            List.of(ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("tag"));
    private static final List<ColumnSchema> RIGHT_COLUMNS =
            List.of(ColumnSchema.of("id"), ColumnSchema.of("tag"));

    private final JoinNode join = new JoinNode();

    @Test
    void innerJoinMatchesKeysAndSuffixesDuplicateNames() {
        var left = List.of(new Row(new Object[]{1, "a", "x"}), new Row(new Object[]{2, "b", "y"}));
        var right = List.of(new Row(new Object[]{10, "x"}), new Row(new Object[]{11, "y"}), new Row(new Object[]{12, "z"}));

        var out = joinOnce("INNER", MaterializeBudget.DEFAULT, left, right);

        assertEquals(2, out.size());
        var columns = join.handle(context("INNER", MaterializeBudget.DEFAULT),
                List.of(DataSet.of(LEFT_COLUMNS, left), DataSet.of(RIGHT_COLUMNS, right)))[0].columns();
        assertEquals(List.of("id", "name", "tag", "id_r", "tag_r"),
                columns.stream().map(ColumnSchema::name).toList());
        assertEquals(10, out.get(0).get(3));
        assertEquals("x", out.get(0).get(4));
        assertEquals(11, out.get(1).get(3));
    }

    @Test
    void leftJoinKeepsUnmatchedLeftRows() {
        var left = List.of(new Row(new Object[]{1, "a", "x"}), new Row(new Object[]{2, "b", "none"}));
        var right = List.of(new Row(new Object[]{10, "x"}));

        var out = joinOnce("LEFT", MaterializeBudget.DEFAULT, left, right);

        assertEquals(2, out.size());
        assertEquals("x", out.get(0).get(4));
        assertEquals(2, out.get(1).get(0));
        assertNull(out.get(1).get(3), "未匹配左侧行右列为空");
    }

    @Test
    void rightJoinKeepsUnmatchedRightRows() {
        var left = List.of(new Row(new Object[]{1, "a", "x"}));
        var right = List.of(new Row(new Object[]{10, "x"}), new Row(new Object[]{11, "none"}));

        var out = joinOnce("RIGHT", MaterializeBudget.DEFAULT, left, right);

        assertEquals(2, out.size());
        assertEquals(10, out.get(0).get(3));
        assertEquals(11, out.get(1).get(3));
        assertNull(out.get(1).get(0), "未匹配右侧行左列为空");
    }

    @Test
    void fullJoinKeepsBothSides() {
        var left = List.of(new Row(new Object[]{1, "a", "x"}), new Row(new Object[]{2, "b", "left-only"}));
        var right = List.of(new Row(new Object[]{10, "x"}), new Row(new Object[]{11, "right-only"}));

        var out = joinOnce("FULL", MaterializeBudget.DEFAULT, left, right);

        assertEquals(3, out.size());
        assertEquals("x", out.get(0).get(4));
        assertEquals(2, out.get(1).get(0));
        assertNull(out.get(1).get(3));
        assertEquals(11, out.get(2).get(3));
        assertNull(out.get(2).get(0));
    }

    @Test
    void manyToManyOutputStopsAtBudget() {
        var left = new ArrayList<Row>();
        var right = new ArrayList<Row>();
        for (int i = 0; i < 10; i++) {
            left.add(new Row(new Object[]{i, "l" + i, "k"}));
            right.add(new Row(new Object[]{100 + i, "k"}));
        }
        var budget = new MaterializeBudget(50, 32L * 1024 * 1024);

        var error = assertThrows(BusinessException.class, () -> joinOnce("INNER", budget, left, right));

        assertTrue(error.getMessage().contains("关联结果行数超过平台上限"), error.getMessage());
    }

    private List<Row> joinOnce(String joinType, MaterializeBudget budget, List<Row> left, List<Row> right) {
        var dataSet = join.handle(context(joinType, budget),
                List.of(DataSet.of(LEFT_COLUMNS, left), DataSet.of(RIGHT_COLUMNS, right)))[0];
        var rows = new ArrayList<Row>();
        var iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            rows.add(iterator.next());
        }
        return rows;
    }

    private static NodeContext context(String joinType, MaterializeBudget budget) {
        var props = new LinkedHashMap<String, Object>();
        props.put("joinType", joinType);
        props.put("leftKeys", List.of("tag"));
        props.put("rightKeys", List.of("tag"));
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, budget, null);
        return new NodeContext(flow, "node", "测试", "builtin:join", props, false);
    }
}
