package io.cloudsoft.winrm4j.powershell.bridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.cloudsoft.winrm4j.powershell.PowerShellProtocolException;

/**
 * Small strict JSON reader/writer used to avoid coupling the bridge module to a JSON library.
 */
final class Json {

    private Json() {
    }

    static Object parse(String input) {
        return new Parser(input).parse();
    }

    static String write(Object value) {
        StringBuilder output = new StringBuilder();
        append(value, output);
        return output.toString();
    }

    private static void append(Object value, StringBuilder output) {
        if (value == null) {
            output.append("null");
        } else if (value instanceof String text) {
            quote(text, output);
        } else if (value instanceof Boolean || value instanceof Long || value instanceof Integer) {
            output.append(value);
        } else if (value instanceof Map<?, ?> map) {
            output.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object key must be a string");
                }
                if (!first) {
                    output.append(',');
                }
                quote(key, output);
                output.append(':');
                append(entry.getValue(), output);
                first = false;
            }
            output.append('}');
        } else if (value instanceof List<?> values) {
            output.append('[');
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    output.append(',');
                }
                append(values.get(i), output);
            }
            output.append(']');
        } else {
            throw new IllegalArgumentException("unsupported JSON value type: " + value.getClass().getName());
        }
    }

    private static void quote(String value, StringBuilder output) {
        output.append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> output.append("\\\"");
                case '\\' -> output.append("\\\\");
                case '\b' -> output.append("\\b");
                case '\f' -> output.append("\\f");
                case '\n' -> output.append("\\n");
                case '\r' -> output.append("\\r");
                case '\t' -> output.append("\\t");
                default -> {
                    if (character < 0x20) {
                        output.append(String.format("\\u%04x", (int) character));
                    } else {
                        output.append(character);
                    }
                }
            }
        }
        output.append('"');
    }

    private static final class Parser {
        private final String input;
        private int position;

        private Parser(String input) {
            this.input = input;
        }

        private Object parse() {
            if (input == null) {
                throw new PowerShellProtocolException("bridge JSON payload is null");
            }
            skipWhitespace();
            Object result = value();
            skipWhitespace();
            if (position != input.length()) {
                throw error("unexpected trailing data");
            }
            return result;
        }

        private Object value() {
            if (position >= input.length()) {
                throw error("unexpected end of JSON");
            }
            return switch (input.charAt(position)) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Map<String, Object> object() {
            expect('{');
            skipWhitespace();
            Map<String, Object> result = new LinkedHashMap<>();
            if (consume('}')) {
                return result;
            }
            while (true) {
                if (position >= input.length() || input.charAt(position) != '"') {
                    throw error("object key must be a string");
                }
                String key = string();
                if (result.containsKey(key)) {
                    throw error("duplicate JSON object key: " + key);
                }
                skipWhitespace();
                expect(':');
                skipWhitespace();
                result.put(key, value());
                skipWhitespace();
                if (consume('}')) {
                    return result;
                }
                expect(',');
                skipWhitespace();
            }
        }

        private List<Object> array() {
            expect('[');
            skipWhitespace();
            List<Object> result = new ArrayList<>();
            if (consume(']')) {
                return result;
            }
            while (true) {
                result.add(value());
                skipWhitespace();
                if (consume(']')) {
                    return result;
                }
                expect(',');
                skipWhitespace();
            }
        }

        private String string() {
            expect('"');
            StringBuilder result = new StringBuilder();
            while (position < input.length()) {
                char character = input.charAt(position++);
                if (character == '"') {
                    return result.toString();
                }
                if (character < 0x20) {
                    throw error("unescaped control character in JSON string");
                }
                if (character != '\\') {
                    result.append(character);
                    continue;
                }
                if (position >= input.length()) {
                    throw error("unterminated JSON escape");
                }
                char escape = input.charAt(position++);
                switch (escape) {
                    case '"', '\\', '/' -> result.append(escape);
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> result.append(unicodeEscape());
                    default -> throw error("unsupported JSON escape");
                }
            }
            throw error("unterminated JSON string");
        }

        private char unicodeEscape() {
            if (position + 4 > input.length()) {
                throw error("incomplete JSON unicode escape");
            }
            String hexadecimal = input.substring(position, position + 4);
            position += 4;
            try {
                return (char) Integer.parseInt(hexadecimal, 16);
            } catch (NumberFormatException e) {
                throw error("invalid JSON unicode escape");
            }
        }

        private Object literal(String literal, Object value) {
            if (!input.startsWith(literal, position)) {
                throw error("invalid JSON literal");
            }
            position += literal.length();
            return value;
        }

        private Long number() {
            int start = position;
            consume('-');
            if (position >= input.length()) {
                throw error("invalid JSON number");
            }
            if (input.charAt(position) == '0') {
                position++;
                if (position < input.length() && Character.isDigit(input.charAt(position))) {
                    throw error("leading zero in JSON number");
                }
            } else {
                requireDigit();
                while (position < input.length() && Character.isDigit(input.charAt(position))) {
                    position++;
                }
            }
            if (position < input.length() && (input.charAt(position) == '.' || input.charAt(position) == 'e'
                    || input.charAt(position) == 'E')) {
                throw error("bridge JSON accepts integer numbers only");
            }
            try {
                return Long.parseLong(input.substring(start, position));
            } catch (NumberFormatException e) {
                throw error("JSON number is out of range");
            }
        }

        private void requireDigit() {
            if (position >= input.length() || !Character.isDigit(input.charAt(position))) {
                throw error("invalid JSON number");
            }
            position++;
        }

        private boolean consume(char expected) {
            if (position < input.length() && input.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void expect(char expected) {
            if (!consume(expected)) {
                throw error("expected '" + expected + "'");
            }
        }

        private void skipWhitespace() {
            while (position < input.length()) {
                char character = input.charAt(position);
                if (character != ' ' && character != '\n' && character != '\r' && character != '\t') {
                    return;
                }
                position++;
            }
        }

        private PowerShellProtocolException error(String message) {
            return new PowerShellProtocolException(message + " at JSON offset " + position);
        }
    }
}
