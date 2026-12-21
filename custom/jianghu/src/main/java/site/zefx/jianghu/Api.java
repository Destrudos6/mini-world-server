package site.zefx.jianghu;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.PortUnreachableException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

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
            // 2xx 但响应不是 JSON（比如网关错误页）：调用方分不清网页有没有处理，要按「结果不确定」处理
            o.addProperty("_not_json", true);
        }
        o.addProperty("_status", r.statusCode());
        if (r.statusCode() >= 400 && (!o.has("error") || !o.get("error").isJsonPrimitive()
                || o.get("error").getAsString().isBlank()))
            o.addProperty("error", "网页返回 " + r.statusCode());
        return o;
    }

    private static JsonObject failed(Throwable e) {
        Throwable cause = unwrap(e);
        JsonObject o = new JsonObject();
        o.addProperty("error", "网页连不上，稍后再试");
        o.addProperty("_status", 0);
        // 给金币队列/收费等调用方保留失败阶段：请求发出前的失败可安全重试；超时等不确定情况用同一请求编号重试或保守处理
        o.addProperty("_not_sent", notSent(cause));
        o.addProperty("_why", failureReason(cause));
        return o;
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cause = t;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null)
            cause = cause.getCause();
        return cause;
    }

    /** 肯定没发到网页的失败才自动重试；连不上/域名/TLS 握手（含 HTTPS 连到明文端口）/连接超时都在发请求之前 */
    static boolean notSent(Throwable t) {
        Throwable e = unwrap(t);
        if (e instanceof HttpConnectTimeoutException || e instanceof ConnectException || e instanceof UnknownHostException
                || e instanceof NoRouteToHostException || e instanceof PortUnreachableException
                || e instanceof SSLHandshakeException) return true;
        if (e instanceof SSLException) { // 例如 HTTPS 连到明文端口抛 SSLException: Unrecognized SSL message
            String m = e.getMessage();
            return m != null && (m.contains("SSL message") || m.contains("handshake") || m.contains("plaintext"));
        }
        return false;
    }

    static String failureReason(Throwable t) {
        Throwable e = unwrap(t);
        if (e instanceof HttpConnectTimeoutException) return "连接超时";
        if (e instanceof ConnectException) return "无法连接";
        if (e instanceof UnknownHostException) return "域名解析失败";
        if (e instanceof NoRouteToHostException || e instanceof PortUnreachableException) return "网络不可达";
        if (e instanceof SSLException) return "TLS 握手失败";
        if (e instanceof HttpTimeoutException) return "请求超时";
        return "网络中断";
    }
}
