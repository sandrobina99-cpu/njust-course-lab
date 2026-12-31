package com.sol.coursetable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Objects;

/** ReleaseInfo 离线单测：只依赖 org.json，不访问网络。 */
public final class ReleaseInfoTest {
    private static final String REPO = "example/repo";
    private static final String TAG = "v2.1.0";
    private static final String APK = "NJKYS-2.1.0-28.apk";
    private static final String URL =
            "https://github.com/" + REPO + "/releases/download/" + TAG + "/" + APK;

    private static int passed;

    public static void main(String[] args) throws Exception {
        parsesOfficialReleaseAndIgnoresNonApkAssets();
        acceptsMissingFlagsAndEmptyBody();
        trimsAndLimitsNotes();
        rejectsMalformedTags();
        rejectsVersionMismatchAndMalformedApkNames();
        rejectsInvalidVersionCodes();
        acceptsLargestVersionCode();
        rejectsUntrustedOrMismatchedUrls();
        rejectsDraftAndPrerelease();
        rejectsNoAssetsOrNoMatch();
        rejectsAmbiguousApkAssets();
        rejectsMalformedBody();
        rejectsMalformedJsonAndFields();
        rejectsInvalidRepo();
        System.out.println("ReleaseInfoTest: " + passed + " 项断言全部通过");
    }

    private static void parsesOfficialReleaseAndIgnoresNonApkAssets() throws Exception {
        String assets = array(
                asset("checksums.txt", "https://example.invalid/checksums.txt"),
                asset("NJKYS-2.1.0-28.apk.sha256", "https://example.invalid/NJKYS-2.1.0-28.apk.sha256"),
                asset("source.zip", "https://example.invalid/source.zip"),
                asset(APK, URL),
                asset("notes.txt", "https://example.invalid/notes.txt"));
        ReleaseInfo info = ReleaseInfo.parse(release(TAG, false, false,
                JSONObject.quote("  \n 修复同步问题\n新增提醒  \n"), assets), REPO);
        assertEquals("2.1.0", info.versionName, "versionName 去掉 v 前缀");
        assertEquals(28, info.versionCode, "versionCode 取文件名末段");
        assertEquals("修复同步问题\n新增提醒", info.notes, "body 两端空白被 trim");
        assertEquals(URL, info.apkUrl, "apkUrl 严格等于官方下载地址");
        assertEquals(-1L, info.apkSize, "兼容没有文件大小的旧清单");
        JSONObject withSize = new JSONObject(release(TAG, false, false, "null", array(asset(APK, URL))));
        withSize.getJSONArray("assets").getJSONObject(0).put("size", 170000);
        assertEquals(170000L, ReleaseInfo.parse(withSize.toString(), REPO).apkSize, "下载进度使用清单大小");
    }

    private static void acceptsMissingFlagsAndEmptyBody() throws Exception {
        String validAssets = array(asset(APK, URL));
        String noFlags = "{\"tag_name\":" + JSONObject.quote(TAG)
                + ",\"body\":null,\"assets\":" + validAssets + "}";
        ReleaseInfo info = ReleaseInfo.parse(noFlags, REPO);
        assertEquals("", info.notes, "body 为 null 时变空");
        assertEquals(URL, info.apkUrl, "缺少 draft/prerelease 字段不视为预发布");

        String noBody = "{\"tag_name\":" + JSONObject.quote(TAG)
                + ",\"draft\":false,\"prerelease\":false,\"assets\":" + validAssets + "}";
        assertEquals("", ReleaseInfo.parse(noBody, REPO).notes, "缺少 body 字段时为空");

        String nullBody = release(TAG, false, false, "null", validAssets);
        assertEquals("", ReleaseInfo.parse(nullBody, REPO).notes, "显式 null body 为空");

        String blankBody = release(TAG, false, false, JSONObject.quote(" \t\r\n "), validAssets);
        assertEquals("", ReleaseInfo.parse(blankBody, REPO).notes, "全空白 body 为空");
    }

    private static void trimsAndLimitsNotes() throws Exception {
        String validAssets = array(asset(APK, URL));
        String exact = repeat('a', 1500);
        assertEquals(1500, ReleaseInfo.parse(release(TAG, false, false,
                JSONObject.quote(exact), validAssets), REPO).notes.length(), "恰好 1500 字不截断");

        String longBody = "  " + repeat('a', 1600) + "  ";
        ReleaseInfo capped = ReleaseInfo.parse(release(TAG, false, false,
                JSONObject.quote(longBody), validAssets), REPO);
        assertEquals(1500, capped.notes.length(), "超过 1500 字被截断");
        assertEquals(repeat('a', 1500), capped.notes, "截断保留前 1500 字");

        String emojiAtBoundary = repeat('a', 1499) + "\uD83D\uDE00" + "tail";
        String safe = ReleaseInfo.parse(release(TAG, false, false,
                JSONObject.quote(emojiAtBoundary), validAssets), REPO).notes;
        assertEquals(repeat('a', 1499), safe, "截断不拆开代理对");
    }

    private static void rejectsMalformedTags() {
        String validAssets = array(officialAsset(TAG, APK));
        for (String tag : new String[]{
                "2.1.0", "V2.1.0", "v2.1", "v2.1.0.1", "v2.1.0-beta", "v2.01.0",
                "v2.1.00", "v2.1.0 ", "v2.1.0\n", "v2.1.-1", "v2.1.0+1", ""}) {
            expectReject("错误 tag: " + tag.replace("\n", "\\n"),
                    () -> ReleaseInfo.parse(release(tag, false, false, "\"\"", validAssets), REPO));
        }
        expectReject("缺少 tag_name", () -> ReleaseInfo.parse(
                "{\"draft\":false,\"prerelease\":false,\"assets\":" + validAssets + "}", REPO));
        expectReject("tag_name 非字符串", () -> ReleaseInfo.parse(
                "{\"tag_name\":210,\"draft\":false,\"prerelease\":false,\"assets\":"
                        + validAssets + "}", REPO));
        expectReject("tag_name 为 null", () -> ReleaseInfo.parse(
                "{\"tag_name\":null,\"draft\":false,\"prerelease\":false,\"assets\":"
                        + validAssets + "}", REPO));
    }

    private static void rejectsVersionMismatchAndMalformedApkNames() {
        String[] names = {
                "NJKYS-2.0.0-28.apk",
                "NJKYS-2.1.1-28.apk",
                "NJKYS-2.1.00-28.apk",
                "NJKYS-2.1.0-28.APK",
                "other-2.1.0-28.apk",
                "NJKYS-2.1.0-28.apk.exe"
        };
        for (String name : names) {
            String assets = array(officialAsset(TAG, name));
            expectReject("版本不一致或格式错误的 APK: " + name,
                    () -> ReleaseInfo.parse(release(TAG, false, false, "\"\"", assets), REPO));
        }
        String trailingSpace = array(officialAsset(TAG, APK + " "));
        expectReject("文件名带尾随空格", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", trailingSpace), REPO));
    }

    private static void rejectsInvalidVersionCodes() {
        String[] names = {
                "NJKYS-2.1.0-2147483648.apk",
                "NJKYS-2.1.0-999999999999999999999.apk",
                "NJKYS-2.1.0-0.apk",
                "NJKYS-2.1.0-028.apk",
                "NJKYS-2.1.0--1.apk",
                "NJKYS-2.1.0-+28.apk",
                "NJKYS-2.1.0-abc.apk",
                "NJKYS-2.1.0-28a.apk",
                "NJKYS-2.1.0- 28.apk"
        };
        for (String name : names) {
            String assets = array(officialAsset(TAG, name));
            expectReject("非法 versionCode: " + name,
                    () -> ReleaseInfo.parse(release(TAG, false, false, "\"\"", assets), REPO));
        }
    }

    private static void acceptsLargestVersionCode() throws Exception {
        String name = "NJKYS-2.1.0-2147483647.apk";
        ReleaseInfo info = ReleaseInfo.parse(release(TAG, false, false, "\"\"",
                array(officialAsset(TAG, name))), REPO);
        assertEquals(Integer.MAX_VALUE, info.versionCode, "int 上界 versionCode 可接受");
        assertEquals("https://github.com/" + REPO + "/releases/download/" + TAG + "/" + name,
                info.apkUrl, "int 上界安装包 URL");
    }

    private static void rejectsUntrustedOrMismatchedUrls() {
        String root = "https://github.com/" + REPO + "/releases/download/" + TAG + "/";
        String[] urls = {
                "https://evil.example/" + APK,
                "http://github.com/" + REPO + "/releases/download/" + TAG + "/" + APK,
                "https://github.com/other/repo/releases/download/" + TAG + "/" + APK,
                "https://github.com/" + REPO + "/releases/download/v2.0.0/" + APK,
                "https://GitHub.com/" + REPO + "/releases/download/" + TAG + "/" + APK,
                root + APK + "?download=1",
                root + APK + "#fragment",
                root + APK + "/",
                root + APK + " ",
                root + APK + "/..",
                root + "NJKYS-2.1.0-28%2Eapk"
        };
        for (String badUrl : urls) {
            String assets = array(asset(APK, badUrl));
            expectReject("非严格官方 URL: " + badUrl,
                    () -> ReleaseInfo.parse(release(TAG, false, false, "\"\"", assets), REPO));
        }
        String missingUrl = "[{\"name\":" + JSONObject.quote(APK) + "}]";
        expectReject("安装包缺少下载地址", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", missingUrl), REPO));
        String numericUrl = "[{\"name\":" + JSONObject.quote(APK)
                + ",\"browser_download_url\":123}]";
        expectReject("下载地址非字符串", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", numericUrl), REPO));
    }

    private static void rejectsDraftAndPrerelease() {
        String validAssets = array(asset(APK, URL));
        expectReject("draft=true", () -> ReleaseInfo.parse(
                release(TAG, true, false, "\"\"", validAssets), REPO));
        expectReject("prerelease=true", () -> ReleaseInfo.parse(
                release(TAG, false, true, "\"\"", validAssets), REPO));
        expectReject("draft 与 prerelease 均为 true", () -> ReleaseInfo.parse(
                release(TAG, true, true, "\"\"", validAssets), REPO));
        expectReject("draft 非布尔值", () -> ReleaseInfo.parse(
                rawRelease(JSONObject.quote(TAG), "\"false\"", "false", "\"\"", validAssets), REPO));
        expectReject("prerelease 非布尔值", () -> ReleaseInfo.parse(
                rawRelease(JSONObject.quote(TAG), "false", "0", "\"\"", validAssets), REPO));
        expectReject("prerelease 为 null", () -> ReleaseInfo.parse(
                rawRelease(JSONObject.quote(TAG), "false", "null", "\"\"", validAssets), REPO));
    }

    private static void rejectsNoAssetsOrNoMatch() {
        expectReject("assets 为空数组", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", "[]"), REPO));
        String onlyNonApk = array(
                asset("checksums.txt", "https://example.invalid/checksums.txt"),
                asset("source.zip", "https://example.invalid/source.zip"),
                asset("NJKYS-2.1.0-28.apk.sha256", "https://example.invalid/x.sha256"),
                asset("NJKYS-2.1.0-28.apk.bak", "https://example.invalid/x.bak"));
        expectReject("只有非 APK 资产", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", onlyNonApk), REPO));
        expectReject("缺少 assets 字段", () -> ReleaseInfo.parse(
                "{\"tag_name\":\"v2.1.0\",\"draft\":false,\"prerelease\":false}", REPO));
        expectReject("assets 为 null", () -> ReleaseInfo.parse(
                "{\"tag_name\":\"v2.1.0\",\"draft\":false,\"prerelease\":false,\"assets\":null}", REPO));
        expectReject("assets 为对象", () -> ReleaseInfo.parse(
                "{\"tag_name\":\"v2.1.0\",\"draft\":false,\"prerelease\":false,\"assets\":{}}", REPO));
        expectReject("assets 元素非对象", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", "[\"not-an-object\"]"), REPO));
        expectReject("assets 元素为 null", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", "[null]"), REPO));
        expectReject("资产缺少 name", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", "[{\"browser_download_url\":"
                        + JSONObject.quote(URL) + "}]"), REPO));
        expectReject("资产 name 非字符串", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", "[{\"name\":28}]"), REPO));
    }

    private static void rejectsAmbiguousApkAssets() {
        expectReject("重复的官方 APK", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"", array(asset(APK, URL), asset(APK, URL))), REPO));
        expectReject("同名 APK 但其中一个 URL 非官方", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"",
                        array(asset(APK, URL), asset(APK, "https://evil.example/" + APK))), REPO));
        expectReject("两个不同 versionCode 的匹配 APK", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"",
                        array(officialAsset(TAG, APK), officialAsset(TAG, "NJKYS-2.1.0-29.apk"))), REPO));
        expectReject("官方 APK 夹带旧版本 APK", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"",
                        array(officialAsset(TAG, APK), officialAsset(TAG, "NJKYS-2.0.0-27.apk"))), REPO));
        expectReject("官方 APK 夹带其他 APK", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"",
                        array(officialAsset(TAG, APK), asset("helper.apk", "https://example.invalid/helper.apk"))),
                REPO));
        expectReject("官方 APK 夹带格式错误的 APK", () -> ReleaseInfo.parse(
                release(TAG, false, false, "\"\"",
                        array(officialAsset(TAG, APK), asset("NJKYS-2.1.0-x.apk", "https://example.invalid/x.apk"))),
                REPO));
    }

    private static void rejectsMalformedBody() {
        String validAssets = array(asset(APK, URL));
        for (String body : new String[]{"123", "true", "{}", "[]"}) {
            expectReject("body 非字符串: " + body, () -> ReleaseInfo.parse(
                    release(TAG, false, false, body, validAssets), REPO));
        }
    }

    private static void rejectsMalformedJsonAndFields() {
        String[] invalidJson = {
                null, "", "null", "[]", "{}", "not json",
                "{\"tag_name\":\"v2.1.0\",\"assets\":[",
                "{\"tag_name\":\"v2.1.0\",\"draft\":false,\"prerelease\":false,\"assets\":[]} trailing"
        };
        for (String json : invalidJson) {
            expectReject("非法 JSON: " + json,
                    () -> ReleaseInfo.parse(json, REPO));
        }
    }

    private static void rejectsInvalidRepo() {
        String validAssets = array(asset(APK, URL));
        String[] repos = {null, "", "owner", "owner/repo/extra", "owner/repo?x=1", "owner /repo", "owner/repo\n"};
        for (String repo : repos) {
            expectReject("非法 repo: " + repo, () -> ReleaseInfo.parse(
                    release(TAG, false, false, "\"\"", validAssets), repo));
        }
    }

    private static String release(String tag, boolean draft, boolean prerelease,
                                  String bodyJson, String assetsJson) {
        return rawRelease(JSONObject.quote(tag), String.valueOf(draft), String.valueOf(prerelease),
                bodyJson, assetsJson);
    }

    private static String rawRelease(String tagJson, String draftJson, String prereleaseJson,
                                     String bodyJson, String assetsJson) {
        return "{\"tag_name\":" + tagJson
                + ",\"draft\":" + draftJson
                + ",\"prerelease\":" + prereleaseJson
                + ",\"body\":" + bodyJson
                + ",\"assets\":" + assetsJson + "}";
    }

    private static String officialAsset(String tag, String name) {
        return asset(name, "https://github.com/" + REPO + "/releases/download/" + tag + "/" + name);
    }

    private static String asset(String name, String url) {
        return "{\"name\":" + JSONObject.quote(name)
                + ",\"browser_download_url\":" + JSONObject.quote(url) + "}";
    }

    private static String array(String... items) {
        return "[" + String.join(",", items) + "]";
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static void assertEquals(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(label + ": 期望 <" + expected + ">，实际 <" + actual + ">");
        }
        passed++;
    }

    private static void expectReject(String label, Action action) {
        try {
            action.run();
        } catch (JSONException expected) {
            passed++;
            return;
        } catch (Exception e) {
            throw new AssertionError("应抛出 JSONException: " + label + "，实际抛出 " + e, e);
        }
        throw new AssertionError("应拒绝但被接受: " + label);
    }

    private interface Action {
        void run() throws Exception;
    }
}
