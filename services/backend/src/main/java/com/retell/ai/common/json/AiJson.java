package com.retell.ai.common.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零外部版本锁定的轻量 RFC 8259 JSON 解析与单行序列化工具。
 * 兼容 Spring Boot 4.2（Jackson 3 tools.jackson）与 Spring Boot 3.x/4.1（Jackson 2），
 * 并确保 SSE 输出严格为单行 JSON，支持自动剥离 LLM 输出中的 Markdown 代码块围栏。
 */
public final class AiJson {

    private AiJson() {
    }

    /**
     * 剥离模型输出可能包裹的 ```json ... ``` 或 ``` ... ``` 代码块。
     */
    public static String stripMarkdownFence(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1).trim();
            } else {
                trimmed = trimmed.substring(3).trim();
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3).trim();
            }
        }
        return trimmed;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) {
        String cleaned = stripMarkdownFence(json);
        Object parsed = parse(cleaned);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected JSON object at root");
        }
        return (Map<String, Object>) map;
    }

    public static Object parse(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("JSON input is empty");
        }
        Parser parser = new Parser(json);
        Object value = parser.parseValue();
        parser.skipWhitespace();
        if (!parser.isEnd()) {
            throw new IllegalArgumentException("Unexpected trailing characters at position " + parser.pos);
        }
        return value;
    }

    /**
     * 将任意 Map/List/基础类型/Record 对象序列化为严格单行 JSON 字符串。
     */
    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder(256);
        writeValue(sb, value);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
            return;
        }
        if (value instanceof String s) {
            writeString(sb, s);
            return;
        }
        if (value instanceof Boolean b) {
            sb.append(b.booleanValue());
            return;
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else {
                sb.append(n);
            }
            return;
        }
        if (value instanceof Enum<?> e) {
            writeString(sb, e.name());
            return;
        }
        if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                writeValue(sb, entry.getValue());
            }
            sb.append('}');
            return;
        }
        if (value instanceof Collection<?> col) {
            sb.append('[');
            boolean first = true;
            for (Object item : col) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
            return;
        }
        if (value.getClass().isRecord()) {
            writeRecord(sb, value);
            return;
        }
        writeString(sb, String.valueOf(value));
    }

    private static void writeRecord(StringBuilder sb, Object record) {
        Class<?> clazz = record.getClass();
        JsonInclude classInclude = clazz.getAnnotation(JsonInclude.class);
        boolean omitNull = classInclude != null && classInclude.value() == JsonInclude.Include.NON_NULL;
        RecordComponent[] components = clazz.getRecordComponents();
        sb.append('{');
        boolean first = true;
        for (RecordComponent comp : components) {
            try {
                Object fieldVal = comp.getAccessor().invoke(record);
                JsonInclude compInclude = findAnnotation(clazz, comp, JsonInclude.class);
                boolean fieldOmitNull = omitNull
                        || (compInclude != null && compInclude.value() == JsonInclude.Include.NON_NULL);
                if (fieldVal == null && fieldOmitNull) {
                    continue;
                }
                JsonProperty prop = findAnnotation(clazz, comp, JsonProperty.class);
                String name = (prop != null && !prop.value().isBlank()) ? prop.value() : comp.getName();
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeString(sb, name);
                sb.append(':');
                writeValue(sb, fieldVal);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to serialize record component " + comp.getName(), e);
            }
        }
        sb.append('}');
    }

    private static <A extends java.lang.annotation.Annotation> A findAnnotation(
            Class<?> recordClass,
            RecordComponent comp,
            Class<A> annotationType
    ) {
        A ann = comp.getAnnotation(annotationType);
        if (ann != null) {
            return ann;
        }
        ann = comp.getAccessor().getAnnotation(annotationType);
        if (ann != null) {
            return ann;
        }
        try {
            return recordClass.getDeclaredField(comp.getName()).getAnnotation(annotationType);
        } catch (NoSuchFieldException ignored) {
            return null;
        }
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            this.src = src;
            this.pos = 0;
        }

        boolean isEnd() {
            return pos >= src.length();
        }

        void skipWhitespace() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object parseValue() {
            skipWhitespace();
            if (isEnd()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            char c = src.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw new IllegalArgumentException("Unexpected character '" + c + "' at position " + pos);
                }
            };
        }

        Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    break;
                } else {
                    throw new IllegalArgumentException("Expected ',' or '}' at position " + pos);
                }
            }
            return map;
        }

        List<Object> parseArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    break;
                } else {
                    throw new IllegalArgumentException("Expected ',' or ']' at position " + pos);
                }
            }
            return list;
        }

        String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (isEnd()) {
                        throw new IllegalArgumentException("Unterminated escape in string");
                    }
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > src.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape at position " + pos);
                            }
                            String hex = src.substring(pos, pos + 4);
                            sb.append((char) Integer.parseInt(hex, 16));
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid escape '\\" + esc + "'");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string literal");
        }

        Boolean parseBoolean() {
            if (src.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (src.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("Invalid boolean token at position " + pos);
        }

        Object parseNull() {
            if (src.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new IllegalArgumentException("Invalid null token at position " + pos);
        }

        Number parseNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (isEnd() || !Character.isDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Invalid number at position " + start);
            }
            while (!isEnd() && Character.isDigit(src.charAt(pos))) {
                pos++;
            }
            boolean isFloat = false;
            if (!isEnd() && src.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (isEnd() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid decimal number at position " + start);
                }
                while (!isEnd() && Character.isDigit(src.charAt(pos))) {
                    pos++;
                }
            }
            if (!isEnd() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (!isEnd() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
                    pos++;
                }
                if (isEnd() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid exponent at position " + start);
                }
                while (!isEnd() && Character.isDigit(src.charAt(pos))) {
                    pos++;
                }
            }
            String token = src.substring(start, pos);
            if (isFloat) {
                return Double.parseDouble(token);
            }
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException e) {
                return Double.parseDouble(token);
            }
        }

        boolean peek(char expected) {
            return pos < src.length() && src.charAt(pos) == expected;
        }

        void expect(char expected) {
            if (isEnd() || src.charAt(pos) != expected) {
                throw new IllegalArgumentException("Expected '" + expected + "' at position " + pos);
            }
            pos++;
        }
    }
}
