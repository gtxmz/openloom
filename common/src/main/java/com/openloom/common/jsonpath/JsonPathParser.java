package com.openloom.common.jsonpath;

import com.openloom.common.jsonpath.segment.DescendantSegment;
import com.openloom.common.jsonpath.segment.FunctionSegment;
import com.openloom.common.jsonpath.segment.Segment;
import com.openloom.common.jsonpath.segment.SelectSegment;

import java.util.ArrayList;
import java.util.List;

/**
 * JSONPath 解析器：词法扫描 `$`、`@`、`.`、`..`、`[...]`、函数调用，
 * 支持引号、正则、Unicode 转义与括号平衡。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class JsonPathParser {
    public static JsonPath parse(String path) {
        return new JsonPathParser(path).doParse();
    }

    private final String path;
    private int position;
    private final List<Segment> segments = new ArrayList<>();
    private Segment lastSegment;

    private JsonPathParser(String path) {
        this.path = path;
    }

    private void addSegment(Segment segment) {
        if (segment instanceof com.openloom.common.jsonpath.segment.AbstractSegment abstractSegment) {
            abstractSegment.before(lastSegment);
        }
        lastSegment = segment;
        segments.add(segment);
    }

    private void addSegment(Segment segment, String originalText) {
        if (segment instanceof com.openloom.common.jsonpath.segment.AbstractSegment abstractSegment) {
            abstractSegment.setOriginalText(originalText);
            abstractSegment.before(lastSegment);
        }
        lastSegment = segment;
        segments.add(segment);
    }

    private JsonPath doParse() {
        position = 1;

        while (position < path.length()) {
            skipWhitespace();
            if (position >= path.length()) {
                break;
            }

            char ch = path.charAt(position);
            if (ch == '.') {
                resolveDot();
            } else if (ch == '[') {
                resolveBracket();
            } else {
                throw new JsonPathException("Unexpected character '" + ch + "' at index " + position);
            }
        }

        return new JsonPath(path, segments);
    }

    /**
     * 分析 `.` 或 `..`。
     */
    private void resolveDot() {
        position++;
        if (position < path.length() && path.charAt(position) == '.') {
            addSegment(DescendantSegment.getInstance(), "..");

            while (position < path.length()) {
                skipWhitespace();
                if (position >= path.length()) {
                    break;
                }
                char ch = path.charAt(position);
                if (ch == '.' || ch == '[') {
                    if (ch == '.') {
                        resolveDot();
                    } else {
                        resolveBracket();
                    }
                } else {
                    break;
                }
            }

            if (position < path.length() && path.charAt(position) != '.' && path.charAt(position) != '[') {
                resolveKey();
            }
        } else {
            if (position >= path.length()) {
                throw new JsonPathException("Expected a segment, wildcard or function at index " + position);
            }

            char ch = path.charAt(position);
            if (ch == '[') {
                resolveBracket();
            } else {
                resolveKey();
            }
        }
    }

    /**
     * 分析 `[...]`。
     */
    private void resolveBracket() {
        int start = position;
        position++;
        String segment = parseSegment(']');
        while (position < path.length() && path.charAt(position) == ']') {
            position++;
        }

        addSegment(new SelectSegment(segment), path.substring(start, position));
    }

    /**
     * 分析键名或函数调用。
     */
    private void resolveKey() {
        int start = position;
        String segment = parseSegment('.', '[');

        if (segment.isEmpty()) {
            throw new JsonPathException("Expected a segment, wildcard or function at index " + position);
        }

        String originalText = "." + path.substring(start, position);

        int openParenIndex = segment.indexOf('(');
        int closeParenIndex = segment.lastIndexOf(')');

        if (openParenIndex > 0 && closeParenIndex == segment.length() - 1) {
            addSegment(new FunctionSegment(segment), originalText);
        } else if ("*".equals(segment)) {
            addSegment(new SelectSegment(segment), originalText);
        } else {
            addSegment(new SelectSegment("'" + segment + "'"), originalText);
        }
    }

    /**
     * 解析路径段，处理引号、正则、Unicode 转义与括号平衡。
     */
    private String parseSegment(char... terminators) {
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        char quoteChar = 0;
        boolean inRegex = false;

        boolean inUnicodeEscape = false;
        int unicodeEscapeCount = 0;
        StringBuilder unicodeBuffer = new StringBuilder();

        boolean parsingBracketContent = isTerminator(']', terminators);
        int bracketLevel = parsingBracketContent ? 1 : 0;
        int parenthesesLevel = 0;
        int curlyBraceLevel = 0;

        while (position < path.length()) {
            char ch = path.charAt(position);

            if (inUnicodeEscape) {
                unicodeBuffer.append(ch);
                unicodeEscapeCount++;

                if (unicodeEscapeCount == 4) {
                    try {
                        int codePoint = Integer.parseInt(unicodeBuffer.toString(), 16);
                        sb.append((char) codePoint);
                    } catch (NumberFormatException e) {
                        sb.append("\\u").append(unicodeBuffer);
                    }
                    inUnicodeEscape = false;
                    unicodeEscapeCount = 0;
                    unicodeBuffer.setLength(0);
                }
                position++;
                continue;
            }

            if (ch == '\\' && position + 1 < path.length() && path.charAt(position + 1) == 'u') {
                inUnicodeEscape = true;
                position += 2;
                continue;
            }

            if (ch == '\\' && position + 1 < path.length()) {
                char nextChar = path.charAt(position + 1);
                if (inQuote || inRegex) {
                    sb.append(ch);
                    sb.append(nextChar);
                    position += 2;
                    continue;
                }
            }

            if ((ch == '\'' || ch == '"') && !inRegex) {
                if (inQuote && ch == quoteChar) {
                    inQuote = false;
                    quoteChar = 0;
                } else if (!inQuote) {
                    inQuote = true;
                    quoteChar = ch;
                }
                sb.append(ch);
                position++;
                continue;
            }

            if (inQuote) {
                sb.append(ch);
                position++;
                continue;
            }

            if (ch == '/' && parsingBracketContent) {
                inRegex = !inRegex;
                sb.append(ch);
                position++;
                continue;
            }

            if (inRegex) {
                sb.append(ch);
                position++;
                continue;
            }

            if (ch == '(') {
                parenthesesLevel++;
            } else if (ch == ')') {
                if (parenthesesLevel > 0) {
                    parenthesesLevel--;
                }
            }

            if (ch == '{') {
                curlyBraceLevel++;
            } else if (ch == '}') {
                if (curlyBraceLevel > 0) {
                    curlyBraceLevel--;
                }
            }

            if (parsingBracketContent) {
                if (ch == '[') {
                    bracketLevel++;
                } else if (ch == ']') {
                    bracketLevel--;
                    if (bracketLevel == 0) {
                        position++;
                        break;
                    }
                }
            }

            boolean isBalanced = (parenthesesLevel == 0 && curlyBraceLevel == 0);

            if (isBalanced) {
                if (!parsingBracketContent && isTerminator(ch, terminators)) {
                    break;
                }
                if (parsingBracketContent && bracketLevel == 1 && isTerminator(ch, terminators)) {
                    if (ch != ']') {
                        break;
                    }
                }
            }

            if (ch == '\\' && position + 1 < path.length()) {
                sb.append(ch);
                sb.append(path.charAt(position + 1));
                position += 2;
                continue;
            }

            sb.append(ch);
            position++;
        }

        if (inUnicodeEscape) {
            sb.append("\\u").append(unicodeBuffer);
        }

        return sb.toString().trim();
    }

    private boolean isTerminator(char ch, char[] terminators) {
        for (char t : terminators) {
            if (ch == t) {
                return true;
            }
        }
        return false;
    }

    private void skipWhitespace() {
        while (position < path.length() && Character.isWhitespace(path.charAt(position))) {
            position++;
        }
    }
}