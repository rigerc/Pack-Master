package com.packmaster.questgen.format.snbt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Dependency-free reader/writer for the SNBT dialect emitted by FTB Quests.
 *
 * <p>Accepts conventional comma-separated SNBT and FTB's whitespace-separated
 * compounds/lists. Compound order and numeric suffix types are retained.
 * Typed NBT arrays use byte[], int[] and long[] respectively.</p>
 */
public final class Snbt {
    private Snbt() {}

    public static Object parse(String input) {
        Objects.requireNonNull(input, "input");
        Parser parser = new Parser(input);
        Object value = parser.value();
        parser.whitespace();
        if (!parser.done()) throw parser.error("Trailing content");
        return value;
    }

    /** Writes valid comma-separated SNBT; FTB accepts this representation. */
    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        append(value, out);
        return out.toString();
    }

    private static void append(Object value, StringBuilder out) {
        if (value == null) throw new IllegalArgumentException("SNBT has no null value");
        if (value instanceof String string) {
            quote(string, out);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    throw new IllegalArgumentException("Compound keys must be strings");
                }
                if (!first) out.append(',');
                first = false;
                key(name, out);
                out.append(": ");
                append(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                append(list.get(i), out);
            }
            out.append(']');
        } else if (value instanceof byte[] array) {
            out.append("[B;");
            for (int i = 0; i < array.length; i++) {
                if (i > 0) out.append(',');
                out.append(array[i]).append('b');
            }
            out.append(']');
        } else if (value instanceof int[] array) {
            out.append("[I;");
            for (int i = 0; i < array.length; i++) {
                if (i > 0) out.append(',');
                out.append(array[i]);
            }
            out.append(']');
        } else if (value instanceof long[] array) {
            out.append("[L;");
            for (int i = 0; i < array.length; i++) {
                if (i > 0) out.append(',');
                out.append(array[i]).append('L');
            }
            out.append(']');
        } else if (value instanceof Byte number) {
            out.append(number).append('b');
        } else if (value instanceof Short number) {
            out.append(number).append('s');
        } else if (value instanceof Long number) {
            out.append(number).append('L');
        } else if (value instanceof Float number) {
            out.append(number).append('f');
        } else if (value instanceof Double number) {
            out.append(number).append('d');
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else {
            throw new IllegalArgumentException("Unsupported SNBT value: " + value.getClass());
        }
    }

    private static void key(String value, StringBuilder out) {
        if (!value.isEmpty() && value.matches("[A-Za-z0-9._+:-]+")) out.append(value);
        else quote(value, out);
    }

    private static void quote(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\');
            if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else out.append(c);
        }
        out.append('"');
    }

    private static final class Parser {
        private final String input;
        private int at;

        private Parser(String input) { this.input = input; }
        private boolean done() { return at >= input.length(); }
        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at SNBT offset " + at);
        }
        private void whitespace() {
            while (!done() && Character.isWhitespace(input.charAt(at))) at++;
        }
        private boolean take(char c) {
            whitespace();
            if (!done() && input.charAt(at) == c) {
                at++;
                return true;
            }
            return false;
        }
        private void optionalComma() { take(','); }
        private void expect(char c) {
            if (!take(c)) throw error("Expected '" + c + "'");
        }

        private Object value() {
            whitespace();
            if (done()) throw error("Expected a value");
            return switch (input.charAt(at)) {
                case '{' -> compound();
                case '[' -> listOrArray();
                case '"', '\'' -> string();
                default -> scalar(token(",]}"));
            };
        }

        private Map<String, Object> compound() {
            expect('{');
            Map<String, Object> result = new LinkedHashMap<>();
            while (true) {
                whitespace();
                optionalComma();
                whitespace();
                if (take('}')) return result;
                if (done()) throw error("Unterminated compound");
                String name = keyToken();
                expect(':');
                Object value = value();
                if (result.containsKey(name)) throw error("Duplicate compound key '" + name + "'");
                result.put(name, value);
            }
        }

        private String keyToken() {
            whitespace();
            if (done()) throw error("Expected a compound key");
            if (input.charAt(at) == '"' || input.charAt(at) == '\'') return string();

            // Namespace colons may be part of a bare key. Prefer a colon
            // followed by whitespace or a recognizable value start; this
            // also handles compact standard SNBT such as id:"minecraft:book".
            int start = at;
            int lastColon = -1;
            int separator = -1;
            while (!done()) {
                char c = input.charAt(at);
                if (c == ':') {
                    lastColon = at;
                    int next = at + 1;
                    while (next < input.length() && Character.isWhitespace(input.charAt(next))) next++;
                    if (next >= input.length() || next != at + 1
                            || input.charAt(next) == '"' || input.charAt(next) == '\''
                            || input.charAt(next) == '{' || input.charAt(next) == '['
                            || Character.isDigit(input.charAt(next))
                            || input.charAt(next) == '+' || input.charAt(next) == '-'
                            || input.charAt(next) == '.'
                            || input.startsWith("true", next) || input.startsWith("false", next)) {
                        separator = at;
                        break;
                    }
                }
                if (Character.isWhitespace(c) || c == ',' || c == '}' || c == '{') break;
                at++;
            }
            if (separator < start) separator = lastColon;
            if (separator < start) throw error("Expected ':' after compound key");
            String name = input.substring(start, separator);
            at = separator;
            if (name.isEmpty()) throw error("Expected a compound key");
            return name;
        }

        private Object listOrArray() {
            expect('[');
            whitespace();
            if (at + 1 < input.length()
                    && "BbIiLl".indexOf(input.charAt(at)) >= 0
                    && input.charAt(at + 1) == ';') {
                char type = Character.toUpperCase(input.charAt(at));
                at += 2;
                List<Number> values = new ArrayList<>();
                while (true) {
                    whitespace();
                    optionalComma();
                    whitespace();
                    if (take(']')) break;
                    Object item = value();
                    if (!(item instanceof Number number)) {
                        throw error("Typed array values must be numeric");
                    }
                    values.add(number);
                }
                if (type == 'B') {
                    byte[] array = new byte[values.size()];
                    for (int i = 0; i < array.length; i++) {
                        long n = values.get(i).longValue();
                        if (n < Byte.MIN_VALUE || n > Byte.MAX_VALUE) throw error("Byte array value out of range");
                        array[i] = (byte) n;
                    }
                    return array;
                }
                if (type == 'I') {
                    int[] array = new int[values.size()];
                    for (int i = 0; i < array.length; i++) {
                        long n = values.get(i).longValue();
                        if (n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) throw error("Int array value out of range");
                        array[i] = (int) n;
                    }
                    return array;
                }
                long[] array = new long[values.size()];
                for (int i = 0; i < array.length; i++) array[i] = values.get(i).longValue();
                return array;
            }

            List<Object> result = new ArrayList<>();
            while (true) {
                whitespace();
                optionalComma();
                whitespace();
                if (take(']')) return result;
                if (done()) throw error("Unterminated list");
                result.add(value());
            }
        }

        private String string() {
            char quote = input.charAt(at++);
            StringBuilder result = new StringBuilder();
            while (!done()) {
                char c = input.charAt(at++);
                if (c == quote) return result.toString();
                if (c == '\\') {
                    if (done()) throw error("Unterminated escape");
                    char escaped = input.charAt(at++);
                    result.append(switch (escaped) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        default -> escaped;
                    });
                } else result.append(c);
            }
            throw error("Unterminated string");
        }

        private String token(String delimiters) {
            whitespace();
            int start = at;
            while (!done() && !Character.isWhitespace(input.charAt(at))
                    && delimiters.indexOf(input.charAt(at)) < 0) at++;
            if (start == at) throw error("Expected a scalar");
            return input.substring(start, at);
        }

        private Object scalar(String token) {
            if (token.equals("true")) return Boolean.TRUE;
            if (token.equals("false")) return Boolean.FALSE;
            try {
                char suffix = Character.toLowerCase(token.charAt(token.length() - 1));
                boolean suffixed = "bslfd".indexOf(suffix) >= 0;
                String number = suffixed ? token.substring(0, token.length() - 1) : token;
                if (!suffixed) {
                    if (number.matches("[-+]?\\d+")) return Integer.valueOf(number);
                    if (number.matches("[-+]?(?:\\d+\\.\\d*|\\d*\\.\\d+)(?:[eE][-+]?\\d+)?")
                            || number.matches("[-+]?\\d+[eE][-+]?\\d+")) return Double.valueOf(number);
                    return token;
                }
                return switch (suffix) {
                    case 'b' -> Byte.valueOf(number);
                    case 's' -> Short.valueOf(number);
                    case 'l' -> Long.valueOf(number);
                    case 'f' -> Float.valueOf(number);
                    case 'd' -> Double.valueOf(number);
                    default -> token;
                };
            } catch (NumberFormatException ignored) {
                return token;
            }
        }
    }
}
