package com.sol.coursetable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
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
        for (int length : new int[]{17000, -1}) {
            byte[] bytes = new byte[17000];
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            List<Integer> seen = new ArrayList<>();
            UpdateClient.copy(new ByteArrayInputStream(bytes), out, bytes.length, length, (n, size) -> {
                if (size != length || n != out.size() || (!seen.isEmpty() && n <= seen.get(seen.size()-1))) {
                    throw new AssertionError("Invalid progress");
                }
                seen.add(n);
            });
            if (seen.size() < 3 || seen.get(0) != 0 || seen.get(seen.size()-1) != bytes.length) {
                throw new AssertionError("Missing progress");
            }
        }
        for (int[] test : new int[][]{{0,-1,10}, {5,6,10}, {9,8,10}, {11,-1,10}, {11,11,10}}) {
            try {
                UpdateClient.copy(new ByteArrayInputStream(new byte[test[0]]), new ByteArrayOutputStream(),
                        test[2], test[1], null);
                throw new AssertionError("Invalid download accepted");
            } catch (IOException expected) {}
        }
        ByteArrayOutputStream partial = new ByteArrayOutputStream();
        try {
            UpdateClient.copy(new ByteArrayInputStream(new byte[18000]), partial, 18000, 18000, (n, size) -> {
                if (n > 0) throw new java.io.InterruptedIOException();
            });
            throw new AssertionError("Cancellation ignored");
        } catch (java.io.InterruptedIOException expected) {
            if (partial.size() >= 18000) throw new AssertionError("Cancellation too late");
        }
        System.out.println("UpdateClientTest: 跳转校验、下载进度、大小限制、截断及取消通过");
    }
}
