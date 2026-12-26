package com.sol.coursetable;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 调用 OpenAI 兼容的视觉接口，把课表图片识别成课表 JSON。
 * 图片和密钥只发送给用户自己配置的服务商。
 */
public final class AiScheduleImporter {

    public interface Callback {
        void onSuccess(String json);

        void onError(String message);
    }

    public interface ModelsCallback {
        void onSuccess(List<Model> models);

        void onError(String message);
    }

    /** 服务商返回的模型信息。vision/textOutput 只有部分服务商会明确给出。 */
    public static final class Model {
        public final String id;
        public final boolean vision;
        public final boolean textOutput;
        public final boolean hasModalities;

        public Model(String id, boolean vision, boolean textOutput, boolean hasModalities) {
            this.id = id;
            this.vision = vision;
            this.textOutput = textOutput;
            this.hasModalities = hasModalities;
        }
    }

    private static final String SYSTEM_PROMPT =
            "你是课程表识别助手。把图片中的课程表转换成严格 JSON，只输出 JSON，不要解释，不要 Markdown 代码块。\n"
                    + "输出格式：\n"
                    + "{\n"
                    + "  \"title\": \"学期名称（图片里有就填，例如 2026-2027秋学期）\",\n"
                    + "  \"studentId\": \"学号（图片里有才填，没有就省略这个字段）\",\n"
                    + "  \"start\": \"YYYY-MM-DD（只有图片明确写了开学第一周周一时才填，否则省略）\",\n"
                    + "  \"weeks\": 20,\n"
                    + "  \"courses\": [\n"
                    + "    {\"name\":\"高等数学\",\"class\":\"示例班\",\"teacher\":\"陈老师\",\"room\":\"A-101\",\n"
                    + "     \"day\":1,\"start\":1,\"end\":3,\"color\":\"#6C5CE7\",\"weeks\":[[4,6],[8,13]]}\n"
                    + "  ]\n"
                    + "}\n"
                    + "规则：\n"
                    + "1. day：1=周一，2=周二，…，7=周日。\n"
                    + "2. start/end：课程占用的节次，最小 1，最大 13；跨节课程 end 大于 start。合并单元格必须取它覆盖的第一行和最后一行：例如从第 11 行到第 13 行，写 start=11、end=13，不要写成 12-13。判断结束行要看课程格子底边，不要只看文字所在的两行；例如格子从第 8 行延伸到第 10 行，就是 8-10 三节。\n"
                    + "3. weeks：教学周次数组，每项是 [起始周, 结束周]；单周写成 [4,4]；不连续的周次拆成多项。\n"
                    + "4. 同一门课在不同星期或不同节次，必须拆成多条课程。同一格有多门课也要拆开。\n"
                    + "5. name 只写课程名，不要带班级、教师、地点；class、teacher、room 分别填写；没有留空字符串。\n"
                    + "6. 周次、星期、节次必须来自图片，不要猜测；图片缺少周次信息时统一用 [[1,20]]。\n"
                    + "7. color 从 [\"#6C5CE7\",\"#2F7A63\",\"#3B6FA8\",\"#B45F8C\",\"#C08A3E\"] 中选择。\n"
                    + "8. weeks 字段表示教学周数；不确定就填 20。\n"
                    + "9. 只输出一个 JSON 对象，不要输出任何其他文字。";

    private AiScheduleImporter() {
    }

    public static void recognize(final Bitmap bitmap, final String baseUrl,
                                 final String model, final String apiKey,
                                 final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String json = request(bitmap, baseUrl, model, apiKey);
                main.post(() -> callback.onSuccess(json));
            } catch (Throwable e) {
                final String message = friendly(e);
                main.post(() -> callback.onError(message));
            } finally {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
        }, "ai-schedule").start();
    }

    public static void listModels(final String baseUrl, final String apiKey,
                                  final ModelsCallback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                List<Model> models = requestModels(baseUrl, apiKey);
                main.post(() -> callback.onSuccess(models));
            } catch (Throwable e) {
                final String message = friendly(e);
                main.post(() -> callback.onError(message));
            }
        }, "ai-models").start();
    }

    /** Cloudflare Workers AI 使用账户下的 /ai/models/search 查询模型。 */
    public static void listCloudflareModels(final String accountId, final String apiKey,
                                            final ModelsCallback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                List<Model> models = requestCloudflareModels(accountId, apiKey);
                main.post(() -> callback.onSuccess(models));
            } catch (Throwable e) {
                final String message = friendly(e);
                main.post(() -> callback.onError(message));
            }
        }, "ai-models").start();
    }

    private static List<Model> requestModels(String baseUrl, String apiKey) throws Exception {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (url.isEmpty()) throw new ApiException("接口地址为空");
        if (url.endsWith("/chat/completions")) {
            url = url.substring(0, url.length() - "/chat/completions".length());
        }
        if (url.endsWith("/models")) {
            url = url.substring(0, url.length() - "/models".length());
        }
        url += "/models";

        PostResult result = get(url, apiKey);
        if (result.code < 200 || result.code >= 300) {
            throw new ApiException(httpMessage(result.code, result.text));
        }

        JSONObject resp;
        try {
            resp = new JSONObject(result.text);
        } catch (Exception e) {
            throw new ApiException("服务商没有返回标准模型列表（可能不支持 /models 接口），请手动填写模型名。");
        }
        if (resp.has("error")) {
            throw new ApiException(errorMessage(resp.optJSONObject("error"), result.text));
        }
        JSONArray data = resp.optJSONArray("data");
        if (data == null) data = resp.optJSONArray("models");
        if (data == null && resp.optJSONObject("data") != null) {
            data = resp.optJSONObject("data").optJSONArray("models");
        }
        if (data == null) {
            throw new ApiException("服务商没有返回模型列表，可能不支持 /models 接口，请手动填写模型名。");
        }

        List<Model> models = parseModels(data);
        if (models.isEmpty()) {
            throw new ApiException("模型列表为空，请手动填写模型名。");
        }
        return models;
    }

    private static List<Model> requestCloudflareModels(String accountId, String apiKey) throws Exception {
        String account = accountId == null ? "" : accountId.trim();
        if (account.isEmpty()) throw new ApiException("请先填写 Cloudflare Account ID");
        if (account.equals("YOUR_ACCOUNT_ID")) {
            throw new ApiException("请把 Cloudflare Account ID 换成你自己的 32 位账户 ID");
        }
        if (!account.matches("[A-Za-z0-9_-]+")) {
            throw new ApiException("Cloudflare Account ID 格式不对，应该是控制台里的 32 位字符");
        }

        List<Model> all = new ArrayList<>();
        for (int page = 1; page <= 6; page++) {
            String url = "https://api.cloudflare.com/client/v4/accounts/" + account
                    + "/ai/models/search?format=openrouter&hide_experimental=true&per_page=50&page=" + page;
            PostResult result = get(url, apiKey);
            if (result.code < 200 || result.code >= 300) {
                throw new ApiException(cloudflareMessage(result.code, result.text));
            }

            JSONObject resp;
            try {
                resp = new JSONObject(result.text);
            } catch (Exception e) {
                throw new ApiException("Cloudflare 没有返回标准模型列表，请稍后再试。");
            }
            if (!resp.optBoolean("success", true)) {
                throw new ApiException("Cloudflare 返回错误：" + resp.optString("messages", "未知错误"));
            }

            JSONArray data = resp.optJSONArray("data");
            if (data == null) data = resp.optJSONArray("result");
            if (data == null) {
                throw new ApiException("Cloudflare 没有返回模型列表，请检查 Account ID 和 Token。");
            }

            int before = all.size();
            all.addAll(parseModels(data));
            if (data.length() == 0 || all.size() == before) break;
        }

        if (all.isEmpty()) {
            throw new ApiException("Cloudflare 没有返回可用模型，请检查 Account ID 和 Token 权限。");
        }
        return all;
    }

    private static List<Model> parseModels(JSONArray data) {
        List<Model> models = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            Object item = data.opt(i);
            String id = null;
            boolean vision = false;
            boolean textOutput = true;
            boolean hasModalities = false;

            if (item instanceof String) {
                id = (String) item;
            } else if (item instanceof JSONObject) {
                JSONObject obj = (JSONObject) item;
                id = obj.optString("id", "");
                if (id.isEmpty()) id = obj.optString("name", "");
                JSONArray input = obj.optJSONArray("input_modalities");
                JSONArray output = obj.optJSONArray("output_modalities");
                JSONObject arch = obj.optJSONObject("architecture");
                if (arch != null) {
                    if (input == null) input = arch.optJSONArray("input_modalities");
                    if (output == null) output = arch.optJSONArray("output_modalities");
                }
                if (input != null) {
                    vision = contains(input, "image");
                    hasModalities = true;
                }
                if (output != null) textOutput = contains(output, "text");

                if (arch != null) {
                    String modality = arch.optString("modality", "");
                    if (!modality.isEmpty()) {
                        if (input == null) {
                            vision = modality.toLowerCase(java.util.Locale.US).contains("image");
                            hasModalities = true;
                        }
                        if (output == null) {
                            String lower = modality.toLowerCase(java.util.Locale.US);
                            int arrow = lower.indexOf("->");
                            if (arrow >= 0 && !lower.substring(arrow + 2).contains("text")) {
                                textOutput = false;
                            }
                        }
                    }
                }
            }

            if (id == null) continue;
            id = id.trim();
            if (id.startsWith("models/")) id = id.substring("models/".length());
            if (id.isEmpty()) continue;

            boolean duplicate = false;
            for (Model m : models) {
                if (m.id.equals(id)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) models.add(new Model(id, vision, textOutput, hasModalities));
        }
        return models;
    }

    private static boolean contains(JSONArray array, String value) {
        for (int i = 0; i < array.length(); i++) {
            if (value.equalsIgnoreCase(array.optString(i, ""))) return true;
        }
        return false;
    }

    private static PostResult get(String url, String apiKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Accept", "application/json");
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        try {
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            return new PostResult(code, readAll(in));
        } finally {
            conn.disconnect();
        }
    }

    private static String cloudflareMessage(int code, String text) {
        if (code == 400 && text != null && text.contains("Authorization")) {
            return "没有提供 Cloudflare API Token。\n请在 API Key 一栏填写 API Token（不是 Account ID）。\n" + text;
        }
        if (code == 400 && text != null && text.contains("Authentication failed")) {
            return "Cloudflare API Token 无效或已过期。\n请重新创建 Token，并确认复制完整。\n" + text;
        }
        if (code == 401 || code == 403) {
            return "Cloudflare API Token 无效或权限不足（HTTP " + code + "）。\n"
                    + "请创建带 Workers AI 读取权限的 API Token，并确认 Account ID 正确。\n" + text;
        }
        if (code == 404) {
            return "Cloudflare 找不到这个 Account ID（HTTP 404）。\n"
                    + "Account ID 是控制台里的 32 位字符，不是邮箱或 Token。\n" + text;
        }
        return httpMessage(code, text);
    }

    private static String request(Bitmap bitmap, String baseUrl, String model, String apiKey)
            throws Exception {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (url.isEmpty()) throw new ApiException("接口地址为空");
        if (!url.endsWith("/chat/completions")) url += "/chat/completions";

        byte[] jpeg = compress(bitmap);
        String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);

        JSONObject image = new JSONObject()
                .put("url", "data:image/jpeg;base64," + b64)
                .put("detail", "high");
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text")
                        .put("text", "请识别这张课表图片，严格按系统要求输出课表 JSON。"))
                .put(new JSONObject().put("type", "image_url").put("image_url", image));
        JSONArray messages = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                .put(new JSONObject().put("role", "user").put("content", content));
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("messages", messages);
        body.put("temperature", 0);
        body.put("max_tokens", 4096);
        if (model != null && model.startsWith("@cf/")) {
            // Cloudflare 上的 Qwen 等推理模型默认思考很久，降低思考强度避免超时
            body.put("reasoning_effort", "low");
        }

        PostResult result = post(url, apiKey, body);

        // 新一些的模型会拒收 max_tokens / temperature / reasoning_effort，按报错自动降级重试
        if (result.code >= 400 && result.code < 500) {
            String lower = result.text.toLowerCase(java.util.Locale.US);
            boolean retry = false;
            if (lower.contains("max_completion_tokens")) {
                body.remove("max_tokens");
                body.put("max_completion_tokens", 4096);
                retry = true;
            } else if (lower.contains("max_tokens") || lower.contains("max_output_tokens")) {
                body.remove("max_tokens");
                retry = true;
            }
            if (lower.contains("temperature")) {
                body.remove("temperature");
                retry = true;
            }
            if (lower.contains("reasoning")) {
                body.remove("reasoning_effort");
                retry = true;
            }
            if (retry) result = post(url, apiKey, body);
        }

        if (result.code < 200 || result.code >= 300) {
            throw new ApiException(httpMessage(result.code, result.text));
        }

        JSONObject resp;
        try {
            resp = new JSONObject(result.text);
        } catch (Exception e) {
            throw new ApiException("服务商返回的内容不是 JSON，检查接口地址是否为 OpenAI 兼容接口。");
        }
        if (resp.has("error")) {
            throw new ApiException(errorMessage(resp.optJSONObject("error"), result.text));
        }
        if (!resp.optBoolean("success", true)) {
            String detail = extractErrorDetail(result.text);
            throw new ApiException(detail.isEmpty() ? "服务商返回错误" : "服务商返回错误" + detail);
        }

        String contentText = null;
        JSONArray choices = resp.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            JSONObject message = choices.getJSONObject(0).optJSONObject("message");
            if (message != null) contentText = flatten(message.opt("content"));
        }
        if (contentText == null || contentText.isEmpty()) {
            // 兼容 Cloudflare 原生返回格式 { result: { response: "..." } }
            JSONObject nativeResult = resp.optJSONObject("result");
            if (nativeResult != null) {
                contentText = nativeResult.optString("response",
                        nativeResult.optString("text", ""));
            }
        }
        if (contentText == null || contentText.isEmpty()) {
            throw new ApiException("服务商返回内容为空");
        }
        String json = extractJson(contentText);
        if (json == null || json.isEmpty()) {
            throw new ApiException("模型没有返回课表内容，换一个视觉模型试试");
        }
        new JSONObject(json); // 提前校验 JSON 结构
        return json;
    }

    private static PostResult post(String url, String apiKey, JSONObject body) throws Exception {
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(180000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setFixedLengthStreamingMode(payload.length);
        try {
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            return new PostResult(code, readAll(in));
        } finally {
            conn.disconnect();
        }
    }

    private static final class PostResult {
        final int code;
        final String text;

        PostResult(int code, String text) {
            this.code = code;
            this.text = text;
        }
    }

    private static byte[] compress(Bitmap bitmap) {
        int max = 1600;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        float scale = Math.min(1f, max / (float) Math.max(w, h));
        Bitmap scaled = scale < 0.99f
                ? Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), true)
                : bitmap;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 84, out);
        if (scaled != bitmap) scaled.recycle();
        return out.toByteArray();
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    private static String flatten(Object content) {
        if (content == null || content == JSONObject.NULL) return "";
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) content;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                if (item instanceof String) {
                    sb.append((String) item);
                } else if (item instanceof JSONObject) {
                    JSONObject part = (JSONObject) item;
                    String t = part.optString("text", "");
                    if (!t.isEmpty()) sb.append(t);
                }
            }
            return sb.toString();
        }
        return String.valueOf(content);
    }

    private static String extractJson(String content) {
        if (content == null) return null;
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start >= 0 && end > start) return content.substring(start, end + 1).trim();
        return content.trim();
    }

    private static String httpMessage(int code, String body) {
        String detail = extractErrorDetail(body);
        if (code == 400 && body != null
                && (body.contains("required properties") || body.contains("Bad input"))) {
            return "当前模型不接受聊天/图片输入（它可能是专用模型）。\n"
                    + "请换一个视觉模型，例如 @cf/qwen/qwen3.8-27b，再试一次。" + detail;
        }
        if (code == 401 || code == 403) {
            return "API Key 无效或没有权限（HTTP " + code + "）" + detail;
        }
        if (code == 404) {
            return "接口地址或模型不存在（HTTP 404）。检查接口地址是否以 /v1 结尾，以及模型名是否正确。"
                    + detail;
        }
        if (code == 429) {
            return "请求被限流或额度不足（HTTP 429）" + detail;
        }
        if (code >= 500) {
            return "服务商暂时不可用（HTTP " + code + "）" + detail;
        }
        return "请求失败（HTTP " + code + "）" + detail;
    }

    private static String errorMessage(JSONObject error, String fallback) {
        if (error != null) {
            String msg = error.optString("message", "");
            if (!msg.isEmpty()) return "服务商返回错误：" + msg;
        }
        String detail = extractErrorDetail(fallback);
        return detail.isEmpty() ? "服务商返回错误" : "服务商返回错误：" + detail;
    }

    private static String extractErrorDetail(String body) {
        if (body == null) return "";
        try {
            JSONObject obj = new JSONObject(body);
            JSONObject error = obj.optJSONObject("error");
            if (error != null) {
                String msg = error.optString("message", "");
                if (!msg.isEmpty()) return "：" + msg;
            }
            JSONArray errors = obj.optJSONArray("errors");
            if (errors != null && errors.length() > 0) {
                JSONObject first = errors.optJSONObject(0);
                if (first != null) {
                    String msg = first.optString("message", "");
                    if (!msg.isEmpty()) return "：" + msg;
                }
            }
            String msg = obj.optString("message", "");
            if (!msg.isEmpty()) return "：" + msg;
        } catch (Exception ignored) {
        }
        String snippet = body.trim();
        if (snippet.length() > 160) snippet = snippet.substring(0, 160) + "…";
        return snippet.isEmpty() ? "" : "：" + snippet;
    }

    private static String friendly(Throwable e) {
        if (e instanceof ApiException) return e.getMessage();
        if (e instanceof SocketTimeoutException) {
            return "请求超时。检查网络，或换一个服务商/模型重试。";
        }
        if (e instanceof UnknownHostException) {
            return "无法连接服务器，检查接口地址和网络。";
        }
        if (e instanceof javax.net.ssl.SSLException) {
            return "HTTPS 连接失败，检查接口地址是否正确。";
        }
        String msg = e.getMessage();
        return "识别失败：" + (msg == null || msg.isEmpty() ? e.getClass().getSimpleName() : msg);
    }

    private static final class ApiException extends Exception {
        ApiException(String message) {
            super(message);
        }
    }
}
