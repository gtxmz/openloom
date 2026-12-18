package com.openloom.common.jsonpath.filter;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPathException;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.operator.Operator;
import com.openloom.common.jsonpath.operator.OperatorRegistry;
import tools.jackson.databind.JsonNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 过滤逻辑表达式：分词 → 逆波兰式 → 求值，支持 `&&`、`||`、括号与 `!` 取反。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class FilterExpression {
    private static final Map<String, FilterExpression> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(512, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, FilterExpression> eldest) {
                    return size() > 512;
                }
            });

    public static FilterExpression of(String expressionStr) {
        return CACHE.computeIfAbsent(expressionStr, FilterExpression::new);
    }

    private final String expressionStr;
    private final List<Token> rpn;

    private FilterExpression(String expressionStr) {
        this.expressionStr = expressionStr;
        this.rpn = toRpn(tokenize(expressionStr));
    }

    @Override
    public String toString() {
        return expressionStr;
    }

    /**
     * 对节点求值。
     */
    public boolean test(JsonNode node, QueryContext ctx) {
        try {
            Deque<Boolean> stack = new ArrayDeque<>();
            for (Token token : rpn) {
                if (token.type == TokenType.ATOM) {
                    stack.push(evaluateTerm(ctx, node, token.value));
                } else if (token.type == TokenType.AND || token.type == TokenType.OR) {
                    boolean b = stack.pop();
                    boolean a = stack.pop();
                    stack.push(token.type == TokenType.AND ? a && b : a || b);
                }
            }
            return stack.pop();
        } catch (Throwable ex) {
            throw new JsonPathException(ex);
        }
    }

    private boolean evaluateTerm(QueryContext ctx, JsonNode node, String termStr) {
        Term term = Term.of(termStr);
        boolean result = doEvaluateTerm(ctx, node, term);
        return term.isNot() != result;
    }

    private boolean doEvaluateTerm(QueryContext ctx, JsonNode node, Term term) {
        if (isEmpty(term.getLeft().getValue())) {
            return false;
        }

        if (isEmpty(term.getRight().getValue())) {
            if (term.getOp() == null) {
                return confirmQuery(term.getLeftNode(ctx, node));
            }
            return false;
        }

        Operator operation = OperatorRegistry.get(term.getOp());
        if (operation == null) {
            throw new JsonPathException("Unsupported operator : " + term.getOp());
        }

        return operation.test(ctx, node, term);
    }

    private boolean confirmQuery(JsonNode leftNode) {
        if (JsonNodes.isBoolean(leftNode)) {
            return leftNode.asBoolean();
        }
        if (JsonNodes.isArray(leftNode)) {
            return !leftNode.isEmpty();
        }
        return !JsonNodes.isNull(leftNode);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static List<Token> toRpn(List<Token> tokens) {
        List<Token> output = new ArrayList<>();
        Deque<Token> stack = new ArrayDeque<>();

        for (Token token : tokens) {
            switch (token.type) {
                case ATOM:
                    output.add(token);
                    break;
                case LPAREN:
                    stack.push(token);
                    break;
                case RPAREN:
                    while (!stack.isEmpty() && stack.peek().type != TokenType.LPAREN) {
                        output.add(stack.pop());
                    }
                    if (!stack.isEmpty()) {
                        stack.pop();
                    }
                    break;
                case AND:
                case OR:
                    while (!stack.isEmpty() && stack.peek().type != TokenType.LPAREN
                            && precedence(token) <= precedence(stack.peek())) {
                        output.add(stack.pop());
                    }
                    stack.push(token);
                    break;
                default:
                    break;
            }
        }

        while (!stack.isEmpty()) {
            output.add(stack.pop());
        }
        return output;
    }

    private static int precedence(Token token) {
        return token.type == TokenType.AND ? 2 : token.type == TokenType.OR ? 1 : 0;
    }

    /**
     * 过滤表达式分词。
     */
    private static List<Token> tokenize(String filter) {
        List<Token> tokens = new ArrayList<>();
        int index = 0;
        int len = filter.length();

        while (index < len) {
            char c = filter.charAt(index);
            if (Character.isWhitespace(c)) {
                index++;
                continue;
            }

            if (c == '(') {
                tokens.add(new Token(TokenType.LPAREN, "("));
                index++;
            } else if (c == ')') {
                tokens.add(new Token(TokenType.RPAREN, ")"));
                index++;
            } else if (c == '&' && index + 1 < len && filter.charAt(index + 1) == '&') {
                tokens.add(new Token(TokenType.AND, "&&"));
                index += 2;
            } else if (c == '|' && index + 1 < len && filter.charAt(index + 1) == '|') {
                tokens.add(new Token(TokenType.OR, "||"));
                index += 2;
            } else {
                int start = index;
                char quoteChar = 0;
                int parenCount = 0;
                boolean hasContent = false;

                while (index < len) {
                    char curr = filter.charAt(index);

                    if (quoteChar != 0) {
                        if (curr == quoteChar) {
                            quoteChar = 0;
                        }
                    } else if (curr == '\'' || curr == '"') {
                        quoteChar = curr;
                    } else {
                        if (curr == '(') {
                            parenCount++;
                        } else if (curr == ')') {
                            if (parenCount > 0) {
                                parenCount--;
                            } else {
                                break;
                            }
                        }

                        if (parenCount == 0) {
                            if (curr == '&' && index + 1 < len && filter.charAt(index + 1) == '&') {
                                break;
                            }
                            if (curr == '|' && index + 1 < len && filter.charAt(index + 1) == '|') {
                                break;
                            }
                            if (curr == '(') {
                                break;
                            }
                        }
                    }

                    index++;
                    hasContent = true;
                }

                if (hasContent) {
                    String atom = filter.substring(start, index).trim();
                    if (!atom.isEmpty()) {
                        tokens.add(new Token(TokenType.ATOM, atom));
                    }
                } else if (index == start) {
                    index++;
                }
            }
        }

        return tokens;
    }

    /**
     * 记号类型。
     */
    public enum TokenType {
        ATOM, AND, OR, LPAREN, RPAREN
    }

    /**
     * 记号。
     */
    public static class Token {
        private final TokenType type;
        private final String value;

        public Token(TokenType type, String value) {
            this.type = type;
            this.value = value;
        }

        @Override
        public String toString() {
            return "Token{" + "type=" + type + ", value='" + value + '\'' + '}';
        }
    }
}