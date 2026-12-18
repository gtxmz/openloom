package com.openloom.common.jsonpath.util;

import java.util.ArrayList;
import java.util.List;

/**
 * 表达式切分工具：顶层逗号切分选择器、表达式项分解为 [左, 运算符, 右]。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class ExprUtil {
    /**
     * 符号运算符，按长度倒序以保证最大匹配。
     */
    private static final String[] SYMBOL_OPS = {"==", "=~", "!=", "<=", ">=", "=", "<", ">"};

    private ExprUtil() {
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    /**
     * 按顶层逗号切分，忽略括号、方括号、花括号与引号内的逗号。
     */
    public static List<String> splitSelectors(String segmentStr) {
        List<String> result = new ArrayList<>();
        StringBuilder currentChunk = new StringBuilder();
        int parenLevel = 0;
        int bracketLevel = 0;
        int curlyBraceLevel = 0;

        boolean inQuote = false;
        char quoteChar = 0;

        for (int i = 0, len = segmentStr.length(); i < len; i++) {
            char ch = segmentStr.charAt(i);

            if (ch == '\'' || ch == '"') {
                if (inQuote) {
                    if (ch == quoteChar) {
                        inQuote = false;
                        quoteChar = 0;
                    }
                } else {
                    inQuote = true;
                    quoteChar = ch;
                }
            }

            if (inQuote) {
                currentChunk.append(ch);
                continue;
            }

            if (ch == ',' && parenLevel == 0 && bracketLevel == 0 && curlyBraceLevel == 0) {
                result.add(currentChunk.toString().trim());
                currentChunk.setLength(0);
                continue;
            }

            if (ch == '(') {
                parenLevel++;
            } else if (ch == ')') {
                parenLevel--;
            } else if (ch == '[') {
                bracketLevel++;
            } else if (ch == ']') {
                bracketLevel--;
            } else if (ch == '{') {
                curlyBraceLevel++;
            } else if (ch == '}') {
                curlyBraceLevel--;
            }

            currentChunk.append(ch);
        }

        String lastChunk = currentChunk.toString().trim();
        if (!lastChunk.isEmpty() || result.isEmpty()) {
            result.add(lastChunk);
        }

        result.removeIf(String::isEmpty);

        return result;
    }

    /**
     * 表达式项分解：返回 [leftStr, opStr, rightStr]，op/right 可能为 null。
     */
    public static String[] resolveTerm(String expr) {
        expr = expr.trim();
        int inputLength = expr.length();

        String leftStr;
        String opStr = null;
        String rightStr = null;

        int parenLevel = 0;
        int bracketLevel = 0;
        int braceLevel = 0;
        char quoteChar = 0;

        int endOfLeft = -1;
        String foundSymbolOp = null;

        for (int i = 0; i < inputLength; i++) {
            char c = expr.charAt(i);

            if (quoteChar != 0) {
                if (c == quoteChar) {
                    quoteChar = 0;
                }
                continue;
            }

            if (parenLevel == 0 && bracketLevel == 0 && braceLevel == 0) {
                String matchedOp = null;
                for (String sOp : SYMBOL_OPS) {
                    if (expr.startsWith(sOp, i)) {
                        matchedOp = sOp;
                        break;
                    }
                }

                if (matchedOp != null) {
                    endOfLeft = i;
                    foundSymbolOp = matchedOp;
                    break;
                }

                if (isWhitespace(c)) {
                    endOfLeft = i;
                    break;
                }
            }

            switch (c) {
                case '\'':
                case '"':
                    quoteChar = c;
                    break;
                case '(':
                    parenLevel++;
                    break;
                case ')':
                    if (parenLevel > 0) {
                        parenLevel--;
                    }
                    break;
                case '[':
                    bracketLevel++;
                    break;
                case ']':
                    if (bracketLevel > 0) {
                        bracketLevel--;
                    }
                    break;
                case '{':
                    braceLevel++;
                    break;
                case '}':
                    if (braceLevel > 0) {
                        braceLevel--;
                    }
                    break;
                default:
                    break;
            }
        }

        if (endOfLeft == -1) {
            leftStr = expr;
        } else {
            leftStr = expr.substring(0, endOfLeft).trim();

            int startOfOp = endOfLeft;
            while (startOfOp < inputLength && isWhitespace(expr.charAt(startOfOp))) {
                startOfOp++;
            }

            if (startOfOp == inputLength) {
                return new String[]{leftStr, null, null};
            }

            String finalSymbolOp = foundSymbolOp;
            if (finalSymbolOp == null) {
                for (String sOp : SYMBOL_OPS) {
                    if (expr.startsWith(sOp, startOfOp)) {
                        finalSymbolOp = sOp;
                        break;
                    }
                }
            }

            if (finalSymbolOp != null) {
                opStr = finalSymbolOp;
                int opOffset = (foundSymbolOp != null) ? endOfLeft : startOfOp;
                rightStr = expr.substring(opOffset + finalSymbolOp.length()).trim();
            } else {
                int separatorIndex = -1;
                for (int i = inputLength - 1; i >= startOfOp; i--) {
                    char c = expr.charAt(i);
                    if (quoteChar != 0) {
                        if (c == quoteChar) {
                            quoteChar = 0;
                        }
                        continue;
                    }
                    switch (c) {
                        case '\'':
                        case '"':
                            quoteChar = c;
                            break;
                        case ')':
                            parenLevel++;
                            break;
                        case '(':
                            if (parenLevel > 0) {
                                parenLevel--;
                            }
                            break;
                        case ']':
                            bracketLevel++;
                            break;
                        case '[':
                            if (bracketLevel > 0) {
                                bracketLevel--;
                            }
                            break;
                        case '}':
                            braceLevel++;
                            break;
                        case '{':
                            if (braceLevel > 0) {
                                braceLevel--;
                            }
                            break;
                        default:
                            if (isWhitespace(c) && parenLevel == 0 && bracketLevel == 0 && braceLevel == 0) {
                                separatorIndex = i;
                                i = startOfOp - 1;
                            }
                            break;
                    }
                }

                if (separatorIndex == -1) {
                    opStr = expr.substring(startOfOp);
                } else {
                    int endOfOp = separatorIndex - 1;
                    while (endOfOp >= startOfOp && isWhitespace(expr.charAt(endOfOp))) {
                        endOfOp--;
                    }

                    int startOfRight = separatorIndex + 1;
                    while (startOfRight < inputLength && isWhitespace(expr.charAt(startOfRight))) {
                        startOfRight++;
                    }

                    if (endOfOp >= startOfOp) {
                        opStr = expr.substring(startOfOp, endOfOp + 1);
                    }
                    if (startOfRight < inputLength) {
                        rightStr = expr.substring(startOfRight).trim();
                    }

                    if (opStr != null && (rightStr == null || rightStr.isEmpty())) {
                        opStr = expr.substring(startOfOp).trim();
                        rightStr = null;
                    }
                }
            }
        }

        return new String[]{leftStr, opStr, rightStr};
    }
}