package site.zefx.jianghu;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/** 和网页 Worker 通信 */
final class Api {
    private static final Gson GSON = new Gson();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String base;
    private final String key;

    Api(String base, String key) {
        this.base = base.replaceAll("/+$", "");
        this.key = key;
    }

    String base() {
        return base;
    }

    String key() {
        return key;
    }

    CompletableFuture<JsonObject> post(String path, Object body) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(15))
                .header("content-type", "application/json")
                .header("user-agent", "JiangHu-Bridge/1.0")
                .header("x-server-key", key)
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                .build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(Api::parse).exceptionally(Api::failed);
    }

    CompletableFuture<JsonObject> get(String path) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(15))
                .header("user-agent", "JiangHu-Bridge/1.0")
                .GET().build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(Api::parse).exceptionally(Api::failed);
    }

    private static JsonObject parse(HttpResponse<String> r) {
        JsonObject o;
        try {
            o = GSON.fromJson(r.body(), JsonObject.class);
        } catch (Exception e) {
            o = null;
        }
        if (o == null) {
            o = new JsonObject();
            o.addProperty("error", "网页返回 " + r.statusCode());
        }
        o.addProperty("_status", r.statusCode());
        if (r.statusCode() >= 400 && (!o.has("error") || o.get("error").isJsonNull()))
            o.addProperty("error", "网页返回 " + r.statusCode());
        return o;
    }

    private static JsonObject failed(Throwable e) {
        JsonObject o = new JsonObject();
        o.addProperty("error", "网页连不上，稍后再试");
        o.addProperty("_status", 0);
        return o;
    }
}
