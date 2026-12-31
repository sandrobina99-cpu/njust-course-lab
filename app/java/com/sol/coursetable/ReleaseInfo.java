package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 通过严格校验的正式发布信息；只解析 GitHub 返回的 JSON，不访问网络。 */
final class ReleaseInfo implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    private static final int MAX_NOTES_LENGTH = 1500;
    private static final Pattern REPO =
            Pattern.compile("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+");
    private static final Pattern TAG = Pattern.compile(
            "^v((?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*))$");
    private static final Pattern APK = Pattern.compile(
            "^NJKYS-((?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*))-([1-9][0-9]*)\\.apk$");

    final String versionName;
    final String notes;
    final String apkUrl;
    final int versionCode;
    final long apkSize;

    private ReleaseInfo(String versionName, String notes, String apkUrl, int versionCode, long apkSize) {
        this.apkSize = apkSize;
        this.versionName = versionName;
        this.notes = notes;
        this.apkUrl = apkUrl;
        this.versionCode = versionCode;
    }

    static ReleaseInfo parse(String json, String repo) throws JSONException {
        if (json == null) throw new JSONException("发布信息为空");
        if (repo == null || !REPO.matcher(repo).matches()) {
            throw new JSONException("仓库标识无效");
        }

        JSONObject root = new JSONObject(json);
        requireNotFlagged(root, "draft");
        requireNotFlagged(root, "prerelease");

        Object rawTag = root.get("tag_name");
        if (!(rawTag instanceof String)) throw new JSONException("版本标签格式无效");
        Matcher tag = TAG.matcher((String) rawTag);
        if (!tag.matches()) throw new JSONException("版本标签格式无效");
        String version = tag.group(1);

        JSONArray assets = root.getJSONArray("assets");
        Candidate candidate = null;
        for (int i = 0; i < assets.length(); i++) {
            Object rawAsset = assets.get(i);
            if (!(rawAsset instanceof JSONObject)) throw new JSONException("发布资产格式无效");
            JSONObject asset = (JSONObject) rawAsset;
            String name = asset.getString("name");
            if (!isApk(name)) continue;

            Matcher apk = APK.matcher(name);
            if (!apk.matches()) throw new JSONException("安装包名称格式无效");
            if (!version.equals(apk.group(1))) {
                throw new JSONException("安装包版本与发布标签不一致");
            }
            int code;
            try {
                code = Integer.parseInt(apk.group(2));
            } catch (NumberFormatException e) {
                throw new JSONException("安装包版本号超出范围");
            }
            if (code <= 0) throw new JSONException("安装包版本号无效");
            if (candidate != null) throw new JSONException("发布中存在多个匹配的安装包");
            candidate = new Candidate(asset, name, code);
        }
        if (candidate == null) throw new JSONException("发布中未找到匹配的安装包");

        String expectedUrl = "https://github.com/" + repo + "/releases/download/v"
                + version + "/" + candidate.name;
        String downloadUrl = candidate.asset.getString("browser_download_url");
        if (!expectedUrl.equals(downloadUrl)) {
            throw new JSONException("安装包下载地址不受信任");
        }
        return new ReleaseInfo(version, parseNotes(root), expectedUrl, candidate.code, candidate.asset.optLong("size", -1));
    }

    private static void requireNotFlagged(JSONObject root, String name) throws JSONException {
        if (!root.has(name)) return;
        Object value = root.get(name);
        if (!(value instanceof Boolean)) throw new JSONException(name + " 字段格式无效");
        if ((Boolean) value) throw new JSONException("仅接受正式发布");
    }

    private static boolean isApk(String name) {
        return name.length() >= 4
                && name.regionMatches(true, name.length() - 4, ".apk", 0, 4);
    }

    private static String parseNotes(JSONObject root) throws JSONException {
        if (!root.has("body") || root.isNull("body")) return "";
        Object rawBody = root.get("body");
        if (!(rawBody instanceof String)) throw new JSONException("更新说明格式无效");
        String notes = ((String) rawBody).trim();
        if (notes.length() <= MAX_NOTES_LENGTH) return notes;
        int end = MAX_NOTES_LENGTH;
        if (Character.isHighSurrogate(notes.charAt(end - 1))) end--;
        return notes.substring(0, end);
    }

    private static final class Candidate {
        final JSONObject asset;
        final String name;
        final int code;

        Candidate(JSONObject asset, String name, int code) {
            this.asset = asset;
            this.name = name;
            this.code = code;
        }
    }
}
