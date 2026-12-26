package com.sol.coursetable;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ProtocolException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** 用户主动检查时读取公开发布清单。只访问 GitHub，不接触课表或学校登录状态。 */
final class UpdateClient {
    static final String REPO = "sandrobina99-cpu/njust-course-lab";
    static final String RELEASES = "https://github.com/" + REPO + "/releases/latest";
    private static final int MAX_BYTES = 512 * 1024;

    private UpdateClient() {}

    static ReleaseInfo latest() throws IOException, JSONException {
        // 首选发布附件，避免校园网等共享出口耗尽匿名 API 配额。
        try {
            return fetch(new URL(RELEASES + "/download/update.json"), true);
        } catch (IOException | JSONException unavailable) {
            return fetch(new URL("https://api.github.com/repos/" + REPO + "/releases/latest"), false);
        }
    }

    private static ReleaseInfo fetch(URL url, boolean asset) throws IOException, JSONException {
        for (int hop = 0; hop <= 3; hop++) {
            HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
            try {
                http.setInstanceFollowRedirects(false);
                http.setUseCaches(false);
                http.setConnectTimeout(5000);
                http.setReadTimeout(7000);
                http.setRequestProperty("User-Agent", "NJKYS-Android");
                if (!asset) http.setRequestProperty("Accept", "application/vnd.github+json");
                int status = http.getResponseCode();
                if (asset && (status == 301 || status == 302 || status == 303
                        || status == 307 || status == 308)) {
                    url = redirect(url, http.getHeaderField("Location"));
                    continue;
                }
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
        throw new ProtocolException("更新请求重定向次数过多。");
    }

    static URL redirect(URL from, String location) throws IOException {
        if (location == null) throw new ProtocolException("缺少下载地址。");
        URL to = new URL(from, location);
        boolean trusted = ("github.com".equals(to.getHost())
                && to.getPath().startsWith("/" + REPO + "/releases/download/"))
                || "release-assets.githubusercontent.com".equals(to.getHost());
        if (!trusted || !"https".equals(to.getProtocol()) || to.getUserInfo() != null
                || to.getPort() != -1 || to.getRef() != null) {
            throw new ProtocolException("更新地址不符合要求。");
        }
        return to;
    }
}
