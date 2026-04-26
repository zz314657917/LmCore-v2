package cc.mcstory.lmcore.internal.json;

import cc.mcstory.lmcore.api.JsonService;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public final class DefaultJsonService implements JsonService {
    private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();

    @Override
    public Gson gson() {
        return gson;
    }

    @Override
    public String toJson(Object value) {
        return gson.toJson(value);
    }

    @Override
    public <T> T fromJson(String json, Class<T> type) {
        return gson.fromJson(json, type);
    }

    @Override
    public JsonObject parseObject(String json) {
        JsonElement element = new JsonParser().parse(json);
        if (!element.isJsonObject()) {
            throw new IllegalArgumentException("JSON root is not an object.");
        }
        return element.getAsJsonObject();
    }
}
