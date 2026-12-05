package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    private final List<Object> list = new ArrayList<>();

    public JSONArray put(Object value) {
        this.list.add(value);
        return this;
    }

    public int length() {
        return this.list.size();
    }

    public JSONObject getJSONObject(int index) throws JSONException {
        Object v = this.list.get(index);
        if (!(v instanceof JSONObject)) {
            throw new JSONException("Not JSONObject at " + index);
        }
        return (JSONObject) v;
    }

    public JSONObject optJSONObject(int index) {
        if (index < 0 || index >= this.list.size()) {
            return null;
        }
        Object v = this.list.get(index);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < this.list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(JSONObject.JsonParser.stringify(this.list.get(i)));
        }
        return sb.append(']').toString();
    }
}
