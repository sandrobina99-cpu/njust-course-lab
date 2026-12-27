package com.sol.coursetable;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;

public class Prefs {
    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences("coursetable", Context.MODE_PRIVATE);
    }

    public long lastSync() {
        return sp.getLong("syncRevision", 0);
    }

    void markSynced() {
        sp.edit().putLong("syncRevision", lastSync() + 1).apply();
    }

    public String title() {
        return sp.getString("title", "2026-2027秋学期");
    }

    public void setTitle(String v) {
        sp.edit().putString("title", v).apply();
    }

    public String studentId() {
        return sp.getString("sid", "");
    }

    public void setStudentId(String v) {
        sp.edit().putString("sid", v).apply();
    }

    public int startEpochDay() {
        return sp.getInt("start", (int) LocalDate.of(2026, 8, 24).toEpochDay());
    }

    public void setStartEpochDay(int v) {
        sp.edit().putInt("start", v).apply();
    }

    public int totalWeeks() {
        return sp.getInt("weeks", 20);
    }

    public void setTotalWeeks(int v) {
        sp.edit().putInt("weeks", v).apply();
    }

    /** 旧版直接保存的图片 URI，仅用于兼容已选过背景的旧数据 */
    public String bgUri() {
        return sp.getString("bg", null);
    }

    public void setBgUri(String v) {
        if (v == null) {
            sp.edit().remove("bg").apply();
        } else {
            sp.edit().putString("bg", v).apply();
        }
    }

    /** 裁剪后、用于显示的背景图路径 */
    public String bgPath() {
        return sp.getString("bgPath", null);
    }

    public void setBgPath(String v) {
        if (v == null) {
            sp.edit().remove("bgPath").apply();
        } else {
            sp.edit().putString("bgPath", v).apply();
        }
    }

    /** 用户选择的原始图片（已解码、转正）路径，用于再次调整区域 */
    public String bgSourcePath() {
        return sp.getString("bgSource", null);
    }

    public void setBgSourcePath(String v) {
        if (v == null) {
            sp.edit().remove("bgSource").apply();
        } else {
            sp.edit().putString("bgSource", v).apply();
        }
    }

    /** 背景图不透明度，10 - 100 */
    public int bgAlpha() {
        return sp.getInt("bgAlpha", hasCustomBackground() ? 75 : 100);
    }

    public void setBgAlpha(int v) {
        sp.edit().putInt("bgAlpha", v).apply();
    }

    public boolean blur() {
        return sp.getBoolean("blur", true);
    }

    public void setBlur(boolean v) {
        sp.edit().putBoolean("blur", v).apply();
    }

    /** 模糊程度 0 - 100，默认比较克制 */
    public int blurAmount() {
        return sp.getInt("blurAmount", 32);
    }

    public void setBlurAmount(int v) {
        sp.edit().putInt("blurAmount", v).apply();
    }

    /** 课表 JSON 数据 */
    public String schedule() {
        return sp.getString("schedule", null);
    }

    public void setSchedule(String v) {
        if (v == null) {
            sp.edit().remove("schedule").apply();
        } else {
            sp.edit().putString("schedule", v).apply();
        }
    }

    public String aiBaseUrl() {
        return sp.getString("aiBaseUrl", "https://api.openai.com/v1");
    }

    public void setAiBaseUrl(String v) {
        sp.edit().putString("aiBaseUrl", v).apply();
    }

    public String aiModel() {
        return sp.getString("aiModel", "gpt-4.1-mini");
    }

    public void setAiModel(String v) {
        sp.edit().putString("aiModel", v).apply();
    }

    public String aiKey() {
        return sp.getString("aiKey", "");
    }

    public void setAiKey(String v) {
        sp.edit().putString("aiKey", v).apply();
    }

    /** Cloudflare Workers AI 的 Account ID，仅 Cloudflare 需要 */
    public String aiCfAccount() {
        return sp.getString("aiCfAccount", "");
    }

    public void setAiCfAccount(String v) {
        if (v == null || v.isEmpty()) {
            sp.edit().remove("aiCfAccount").apply();
        } else {
            sp.edit().putString("aiCfAccount", v).apply();
        }
    }

    /** 登录账号独立于课表 JSON，避免把导入的学号填入登录页 */
    public String njustId() {
        return sp.getString("njustId", "");
    }

    public boolean njustRemember() {
        return sp.contains("schoolPassword");
    }

    public String njustPass() {
        if (!njustRemember()) return "";
        try {
            return LocalPassword.read(njustId(), sp.getString("schoolPassword", ""));
        } catch (Exception unavailable) {
            return "";
        }
    }

    /** 账号和密码一起更新，密钥不可用时只保存账号。 */
    public boolean saveLogin(String id, String password) {
        SharedPreferences.Editor edit = sp.edit().remove("njustPass").remove("njustRemember")
                .remove("schoolPassword");
        if (!id.equals(njustId()) || id.isEmpty()) edit.putBoolean("gradesForLogin", false);
        if (id.isEmpty()) edit.remove("njustId");
        else edit.putString("njustId", id);
        boolean saved = true;
        if (!id.isEmpty() && password != null && !password.isEmpty()) {
            try {
                edit.putString("schoolPassword", LocalPassword.save(id, password));
            } catch (Exception unavailable) {
                saved = false;
            }
        }
        edit.apply();
        return saved;
    }

    void migrateLogin() {
        if (sp.contains("njustPass") || sp.contains("njustRemember")) {
            saveLogin(njustId(), sp.getBoolean("njustRemember", false) ? sp.getString("njustPass", "") : "");
        }
    }

    /** 考试安排 JSON 数组 */
    public String exams() {
        return sp.getString("exams", null);
    }

    public void setExams(String v) {
        if (v == null || v.isEmpty()) {
            sp.edit().remove("exams").apply();
        } else {
            sp.edit().putString("exams", v).apply();
        }
    }

    /** 成绩 JSON 数组 */
    java.util.List<Grade> loadGrades() {
        java.util.List<Grade> saved = Grade.parse(grades());
        java.util.List<Grade> resolved = GradeBook.resolveTerms(saved, java.util.Collections.emptyList(), LocalDate.now());
        if (resolved != saved) {
            // 仅补学年，沿用已有账号关联状态。
            sp.edit().putString("grades", Grade.toJson(resolved)).apply();
        }
        return resolved;
    }

    public String grades() {
        return sp.getString("grades", null);
    }

    // 只关联当前登录，清除登录或切换账号即解除关联，不另外保存学号。
    boolean gradesFor(String account) {
        return !account.isEmpty() && account.equals(njustId())
                && sp.getBoolean("gradesForLogin", account.equals(studentId()));
    }

    void setGrades(String json, String account) {
        SharedPreferences.Editor edit = sp.edit();
        if (json == null || json.isEmpty()) {
            edit.remove("grades").remove("gradesForLogin");
        } else {
            edit.putString("grades", json).putBoolean("gradesForLogin",
                    !account.isEmpty() && account.equals(njustId()));
        }
        edit.apply();
    }

    /** 上次同步时抓到的页面文本，排查解析问题时用 */
    public String lastSyncText() {
        return sp.getString("lastSyncText", "");
    }

    public void setLastSyncText(String v) {
        if (v == null || v.isEmpty()) {
            sp.edit().remove("lastSyncText").apply();
        } else {
            sp.edit().putString("lastSyncText", v).apply();
        }
    }

    public boolean hasCustomBackground() {
        return bgPath() != null || bgUri() != null;
    }

    /** 是否把非本周的课程也用灰色块显示出来 */
    public boolean showNonCurrent() {
        return sp.getBoolean("showNonCurrent", false);
    }

    public void setShowNonCurrent(boolean v) {
        sp.edit().putBoolean("showNonCurrent", v).apply();
    }

    /** 上课提醒总开关 */
    public boolean remindEnabled() {
        return sp.getBoolean("remindEnabled", false);
    }

    public void setRemindEnabled(boolean v) {
        sp.edit().putBoolean("remindEnabled", v).apply();
    }

    /** 提前多少分钟提醒 */
    public int remindLead() {
        return sp.getInt("remindLead", 20);
    }

    public void setRemindLead(int v) {
        sp.edit().putInt("remindLead", v).apply();
    }

    /** 已登记的提醒 requestCode，逗号分隔，取消旧闹钟时用 */
    public String remindCodes() {
        return sp.getString("remindCodes", "");
    }

    public void setRemindCodes(String v) {
        if (v == null || v.isEmpty()) {
            sp.edit().remove("remindCodes").apply();
        } else {
            sp.edit().putString("remindCodes", v).apply();
        }
    }
}
