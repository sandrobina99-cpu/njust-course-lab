package com.sol.coursetable;

import java.io.IOException;
import java.net.URL;

/** 验证发布附件跳转限制，不访问网络。 */
public final class UpdateClientTest {
    public static void main(String[] args) throws Exception {
        URL from = new URL(UpdateClient.RELEASES + "/download/update.json");
        String path = "/" + UpdateClient.REPO + "/releases/download/v2.1.1/update.json";
        URL asset = UpdateClient.redirect(from, path);
        if (!asset.toString().equals("https://github.com" + path)) throw new AssertionError();
        String storage = "https://release-assets.githubusercontent.com/asset?signature=example";
        if (!UpdateClient.redirect(asset, storage).toString().equals(storage)) throw new AssertionError();
        for (String invalid : new String[]{null, "https://github.com/other/repo/releases/download/1/update.json",
                "http://github.com" + path, "https://github.com.invalid" + path, "https://user@github.com" + path,
                "https://github.com:88" + path, "https://example.com/"}) {
            try {
                UpdateClient.redirect(from, invalid);
                throw new AssertionError("Unexpected redirect");
            } catch (IOException expected) {
                // 拒绝缺失、非 HTTPS 与无关域名。
            }
        }
        System.out.println("UpdateClientTest: 9 项跳转断言全部通过");
    }
}
