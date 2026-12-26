package com.sol.coursetable;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ProtocolException;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

/** 仅在用户点检查更新时读取公开的稳定版，不接触用户数据或学校登录状态。 */
final class UpdateClient {
    static final String REPO = "sandrobina99-cpu/njust-course-lab";
    static final String RELEASES = "https://github.com/" + REPO + "/releases/latest";
    private static final int MAX_BYTES = 512 * 1024;

    private UpdateClient() {}

    static ReleaseInfo latest() throws IOException, JSONException {
        URL url = new URL("https://api.github.com/repos/" + REPO + "/releases/latest");
        HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(8000);
            http.setReadTimeout(10000);
            http.setRequestProperty("User-Agent", "NJKYS-Android");
            http.setRequestProperty("Accept", "application/vnd.github+json");
            int status = http.getResponseCode();
            if (status == 403 || status == 429) {
                throw new ProtocolException("GitHub 暂时限制了访问，请稍后重试。");
            }
            if (status != 200) throw new ProtocolException("GitHub 暂时无法提供更新信息。");
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > MAX_BYTES) throw new JSONException("Response too large");
                    out.write(buf, 0, n);
                }
                return ReleaseInfo.parse(new String(out.toByteArray(), StandardCharsets.UTF_8), REPO);
            }
        } finally {
            http.disconnect();
        }
    }
}
