package org.json;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JSONObject {
    private final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() {}

    public JSONObject(String json) throws JSONException {
        Object parsed = JsonParser.parse(json);
        if (!(parsed instanceof JSONObject)) {
            throw new JSONException("Expected object");
        }
        this.map.putAll(((JSONObject) parsed).map);
    }

    public JSONObject put(String key, Object value) throws JSONException {
        this.map.put(key, value);
        return this;
    }

    public JSONObject put(String key, boolean value) throws JSONException {
        this.map.put(key, Boolean.valueOf(value));
        return this;
    }

    public JSONObject put(String key, int value) throws JSONException {
        this.map.put(key, Integer.valueOf(value));
        return this;
    }

    public JSONObject put(String key, long value) throws JSONException {
        this.map.put(key, Long.valueOf(value));
        return this;
    }

    public Object get(String key) throws JSONException {
        if (!this.map.containsKey(key)) {
            throw new JSONException("Missing key: " + key);
        }
        return this.map.get(key);
    }

    public boolean getBoolean(String key) throws JSONException {
        Object v = get(key);
        if (!(v instanceof Boolean)) {
            throw new JSONException("Not boolean: " + key);
        }
        return ((Boolean) v).booleanValue();
    }

    public long getLong(String key) throws JSONException {
        Object v = get(key);
        if (!(v instanceof Number)) {
            throw new JSONException("Not number: " + key);
        }
        return ((Number) v).longValue();
    }

    public JSONArray getJSONArray(String key) throws JSONException {
        Object v = get(key);
        if (!(v instanceof JSONArray)) {
            throw new JSONException("Not array: " + key);
        }
        return (JSONArray) v;
    }

    public Iterator<String> keys() {
        return this.map.keySet().iterator();
    }

    public int length() {
        return this.map.size();
    }

    public boolean has(String key) {
        return this.map.containsKey(key);
    }

    public boolean isNull(String key) {
        return !this.map.containsKey(key) || this.map.get(key) == null;
    }

    public String optString(String key) {
        return optString(key, "");
    }

    public String optString(String key, String fallback) {
        Object v = this.map.get(key);
        return v == null ? fallback : String.valueOf(v);
    }

    public int optInt(String key) {
        return optInt(key, 0);
    }

    public int optInt(String key, int fallback) {
        Object v = this.map.get(key);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    public long optLong(String key, long fallback) {
        Object v = this.map.get(key);
        return v instanceof Number ? ((Number) v).longValue() : fallback;
    }

    public JSONArray optJSONArray(String key) {
        Object v = this.map.get(key);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    public JSONObject optJSONObject(String key) {
        Object v = this.map.get(key);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public String toString(int indentFactor) {
        return toString();
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : this.map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(JsonParser.quote(e.getKey())).append(':').append(JsonParser.stringify(e.getValue()));
        }
        return sb.append('}').toString();
    }

    static final class JsonParser {
        private final String s;
        private int pos;

        private JsonParser(String s) {
            this.s = s;
        }

        static Object parse(String s) throws JSONException {
            if (s == null) throw new JSONException("null");
            JsonParser p = new JsonParser(s);
            Object v = p.readValue();
            p.skipWs();
            if (p.pos != s.length()) throw new JSONException("Trailing chars");
            return v;
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        private Object readValue() throws JSONException {
            skipWs();
            if (pos >= s.length()) throw new JSONException("Unexpected EOF");
            char c = s.charAt(pos);
            if (c == '{') return readObject();
            if (c == '[') return readArray();
            if (c == '"') return readString();
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            long val = Long.parseLong(s.substring(start, pos));
            if (val >= Integer.MIN_VALUE && val <= Integer.MAX_VALUE) {
                return Integer.valueOf((int) val);
            }
            return Long.valueOf(val);
        }

        private JSONObject readObject() throws JSONException {
            pos++; // {
            JSONObject obj = new JSONObject();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return obj; }
            while (true) {
                skipWs();
                String k = readString();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') throw new JSONException("Expected :");
                pos++;
                obj.put(k, readValue());
                skipWs();
                if (pos >= s.length()) throw new JSONException("Expected } or ,");
                char ch = s.charAt(pos++);
                if (ch == '}') return obj;
                if (ch != ',') throw new JSONException("Expected ,");
            }
        }

        private JSONArray readArray() throws JSONException {
            pos++; // [
            JSONArray arr = new JSONArray();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return arr; }
            while (true) {
                arr.put(readValue());
                skipWs();
                if (pos >= s.length()) throw new JSONException("Expected ] or ,");
                char ch = s.charAt(pos++);
                if (ch == ']') return arr;
                if (ch != ',') throw new JSONException("Expected ,");
            }
        }

        private String readString() throws JSONException {
            if (s.charAt(pos) != '"') throw new JSONException("Expected \"");
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"': case '\\': case '/': sb.append(esc); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: throw new JSONException("Bad escape");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new JSONException("Unterminated string");
        }

        static String quote(String str) {
            StringBuilder sb = new StringBuilder("\"");
            for (int i = 0; i < str.length(); i++) {
                char c = str.charAt(i);
                if (c == '"' || c == '\\') sb.append('\\').append(c);
                else if (c == '\n') sb.append("\\n");
                else if (c == '\r') sb.append("\\r");
                else if (c == '\t') sb.append("\\t");
                else sb.append(c);
            }
            return sb.append('"').toString();
        }

        static String stringify(Object v) {
            if (v == null) return "null";
            if (v instanceof String) return quote((String) v);
            return v.toString();
        }
    }
}
