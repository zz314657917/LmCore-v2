package cc.mcstory.lmcore.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

public interface JsonService {
    Gson gson();

    String toJson(Object value);

    <T> T fromJson(String json, Class<T> type);

    JsonObject parseObject(String json);
}
