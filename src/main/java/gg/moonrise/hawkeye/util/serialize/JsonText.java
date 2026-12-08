package gg.moonrise.hawkeye.util.serialize;

import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The plain text of a text component in its JSON form (names and lore of items from before Minecraft 1.21.5),
 * read by a small strict parser that builds no tree: an item search reads hundreds of thousands of these, and
 * a general JSON parser costs about ten times as much per line. A string is its text, an array the texts of its
 * elements in order, an object its {@code text} followed by its {@code extra}; everything else
 * ({@code translate}, styles, click events) contributes nothing. Input that is not strict JSON (an unquoted
 * word, trailing text) is refused, so the caller can fall back to taking the string as plain text.
 */
public final class JsonText {

    /** Arrays and objects are followed this deep; deeper input is refused. */
    public static final int MAX_DEPTH = 64;

    private final String json;
    private int position;

    private JsonText(@NotNull String json) {
        this.json = json;
    }

    /**
     * The plain text of a JSON component.
     *
     * @param json the JSON form
     * @return the plain text; empty when the input is not one strict JSON value
     */
    public static @NotNull Optional<String> plain(@NotNull String json) {
        JsonText parser = new JsonText(json);
        StringBuilder out = new StringBuilder();
        try {
            parser.skipWhitespace();
            parser.component(out, 0);
            parser.skipWhitespace();
            if (parser.position != json.length()) {
                return Optional.empty();
            }
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return Optional.of(out.toString());
    }

    /** A component: appends its plain text. */
    private void component(@NotNull StringBuilder out, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("too deep");
        }
        char c = peek();
        switch (c) {
            case '"' -> string(out);
            case '[' -> {
                position++;
                skipWhitespace();
                if (peek() == ']') {
                    position++;
                    return;
                }
                while (true) {
                    skipWhitespace();
                    component(out, depth + 1);
                    skipWhitespace();
                    char next = next();
                    if (next == ']') {
                        return;
                    }
                    if (next != ',') {
                        throw new IllegalArgumentException("expected , or ]");
                    }
                }
            }
            case '{' -> object(out, depth);
            default -> literal(out);
        }
    }

    private void object(@NotNull StringBuilder out, int depth) {
        position++;
        skipWhitespace();
        if (peek() == '}') {
            position++;
            return;
        }
        StringBuilder text = null;
        StringBuilder extra = null;
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw new IllegalArgumentException("expected a key");
            }
            StringBuilder key = new StringBuilder();
            string(key);
            skipWhitespace();
            if (next() != ':') {
                throw new IllegalArgumentException("expected :");
            }
            skipWhitespace();
            String name = key.toString();
            if (name.equals("text") && peek() != '{' && peek() != '[') {
                text = new StringBuilder();
                if (peek() == '"') {
                    string(text);
                } else {
                    literal(text);
                }
            } else if (name.equals("extra") && peek() == '[') {
                extra = new StringBuilder();
                component(extra, depth + 1);
            } else {
                skipValue(depth + 1);
            }
            skipWhitespace();
            char next = next();
            if (next == '}') {
                break;
            }
            if (next != ',') {
                throw new IllegalArgumentException("expected , or }");
            }
        }
        if (text != null) {
            out.append(text);
        }
        if (extra != null) {
            out.append(extra);
        }
    }

    private void skipValue(int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("too deep");
        }
        char c = peek();
        switch (c) {
            case '"' -> string(new StringBuilder());
            case '[', '{' -> {
                char close = c == '[' ? ']' : '}';
                position++;
                skipWhitespace();
                if (peek() == close) {
                    position++;
                    return;
                }
                while (true) {
                    skipWhitespace();
                    if (close == '}') {
                        if (peek() != '"') {
                            throw new IllegalArgumentException("expected a key");
                        }
                        string(new StringBuilder());
                        skipWhitespace();
                        if (next() != ':') {
                            throw new IllegalArgumentException("expected :");
                        }
                        skipWhitespace();
                    }
                    skipValue(depth + 1);
                    skipWhitespace();
                    char next = next();
                    if (next == close) {
                        return;
                    }
                    if (next != ',') {
                        throw new IllegalArgumentException("expected , or " + close);
                    }
                }
            }
            default -> literal(new StringBuilder());
        }
    }

    /** {@code true}, {@code false}, {@code null} or a number; appended as written (null as nothing). */
    private void literal(@NotNull StringBuilder into) {
        int start = position;
        while (position < json.length() && "+-.0123456789eEtrufalsn".indexOf(json.charAt(position)) >= 0) {
            position++;
        }
        String word = json.substring(start, position);
        if (word.equals("null")) {
            return;
        }
        if (word.equals("true") || word.equals("false") || isNumber(word)) {
            into.append(word);
            return;
        }
        throw new IllegalArgumentException("not a JSON value");
    }

    private static boolean isNumber(@NotNull String word) {
        if (word.isEmpty()) {
            return false;
        }
        try {
            Double.parseDouble(word);
        } catch (NumberFormatException e) {
            return false;
        }
        char first = word.charAt(0);
        return first == '-' || first >= '0' && first <= '9';
    }

    private void string(@NotNull StringBuilder into) {
        if (next() != '"') {
            throw new IllegalArgumentException("expected a string");
        }
        while (true) {
            char c = next();
            if (c == '"') {
                return;
            }
            if (c < 0x20) {
                throw new IllegalArgumentException("control character in a string");
            }
            if (c != '\\') {
                into.append(c);
                continue;
            }
            char escaped = next();
            switch (escaped) {
                case '"', '\\', '/' -> into.append(escaped);
                case 'b' -> into.append('\b');
                case 'f' -> into.append('\f');
                case 'n' -> into.append('\n');
                case 'r' -> into.append('\r');
                case 't' -> into.append('\t');
                case 'u' -> {
                    if (position + 4 > json.length()) {
                        throw new IllegalArgumentException("short escape");
                    }
                    into.append((char) Integer.parseInt(json, position, position + 4, 16));
                    position += 4;
                }
                default -> throw new IllegalArgumentException("bad escape");
            }
        }
    }

    private void skipWhitespace() {
        while (position < json.length()) {
            char c = json.charAt(position);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                return;
            }
            position++;
        }
    }

    private char peek() {
        if (position >= json.length()) {
            throw new IllegalArgumentException("unexpected end");
        }
        return json.charAt(position);
    }

    private char next() {
        char c = peek();
        position++;
        return c;
    }
}
