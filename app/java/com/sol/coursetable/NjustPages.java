package com.sol.coursetable;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 研究生系统页面的公共部分：WebView 配置、注入脚本、菜单链接收集和入口打分。
 * 登录页（NjustImporter）和后台读取（NjustSyncService）共用。
 */
final class NjustPages {

    static final String LOGIN_URL = NjustLogin.ORIGIN + "/";
    static final String WEEK_URL =
            "https://gsmis.njust.edu.cn/Gstudent/Course/StuCourseWeekQuery.aspx";
    static final String LIST_URL =
            "https://gsmis.njust.edu.cn/Gstudent/Course/StuCourseQuery.aspx";

    static final int TASK_SCHEDULE = 0;
    static final int TASK_EXAM = 1;
    static final int TASK_GRADE = 2;
    static final String[] TASK_LABEL = {"课表", "考试安排", "成绩"};

    static final class Link {
        final String text;
        final String href;

        Link(String text, String href) {
            this.text = text;
            this.href = href;
        }
    }

    interface NavListener {
        void onNavigated(String how);
    }

    private NjustPages() {
    }

    static void configure(WebView view) {
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        // 用普通移动版 Chrome UA，避免被站点的 WAF 当成 WebView 拦截
        s.setUserAgentString("Mozilla/5.0 (Linux; Android 13; Pixel 7) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(view, true);
    }

    static LoginWatcher watchLogin(WebView web, boolean interactive, long timeoutMs,
                                   Consumer<NjustLogin.State> listener) {
        Handler timer = new Handler(Looper.getMainLooper());
        LoginWatcher watcher = new LoginWatcher(new LoginWatcher.Driver() {
            @Override public void probe(Consumer<NjustLogin.State> callback) {
                String url = web.getUrl();
                if (!NjustLogin.official(url)) {
                    callback.accept(NjustLogin.State.PENDING);
                    return;
                }
                web.evaluateJavascript(NjustLogin.SCRIPT,
                        result -> callback.accept(NjustLogin.classify(url, result)));
            }
            @Override public void post(Runnable task, long delay) { timer.postDelayed(task, delay); }
            @Override public void remove(Runnable task) { timer.removeCallbacks(task); }
        }, interactive, timeoutMs, listener);
        web.setWebViewClient(new WebViewClient() {
            private int upgrades;

            private boolean upgrade(WebView view, String url) {
                String secure = NjustLogin.secureRedirect(url);
                if (secure == null) return false;
                if (++upgrades > 2) {
                    watcher.failed();
                    return true;
                }
                view.loadUrl(secure);
                return true;
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && "GET".equalsIgnoreCase(request.getMethod())
                        && upgrade(view, request.getUrl().toString());
            }

            @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
                watcher.started();
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (url != null && url.equals(view.getUrl())) watcher.ready();
            }
            @Override public void onPageFinished(WebView view, String url) {
                // 单页登录可能已用 replaceState 改写地址，探测时再核对当前来源。
                if (NjustLogin.official(view.getUrl())) {
                    if (view.getUrl().equals(url)) upgrades = 0;
                    watcher.ready();
                } else if (url != null && url.equals(view.getUrl())) {
                    // 部分 WebView 只对最终地址发出完成回调。
                    upgrade(view, url);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request,
                                                  WebResourceError error) {
                if (request != null && request.isForMainFrame()) watcher.failed();
            }
        });
        return watcher;
    }

    static void collectLinks(WebView web, final List<Link> out, final Runnable after) {
        if (web == null) return;
        web.evaluateJavascript(LINKS_JS, value -> {
            out.clear();
            try {
                if (value != null && !value.equals("null") && !value.isEmpty()) {
                    JSONArray arr = new JSONArray(value);
                    Set<String> seen = new LinkedHashSet<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String text = squeeze(o.optString("t", ""));
                        if (text.isEmpty() || text.length() > 30) continue;
                        if (!seen.add(text)) continue;
                        out.add(new Link(text, o.optString("h", "").trim()));
                    }
                }
            } catch (Exception ignored) {
            }
            if (after != null) after.run();
        });
    }

    /** 菜单里最像目标页面的几个入口，按得分从高到低，最多 4 个。 */
    static List<Link> candidatesFor(int task, List<Link> links) {
        List<Link> out = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (Link link : links) {
            int score = score(task, link);
            if (score <= 0) continue;
            out.add(link);
            scores.add(score);
        }
        // 按得分从高到低排，保留菜单原有顺序作为次级依据
        for (int i = 1; i < out.size(); i++) {
            Link link = out.get(i);
            int score = scores.get(i);
            int j = i - 1;
            while (j >= 0 && scores.get(j) < score) {
                out.set(j + 1, out.get(j));
                scores.set(j + 1, scores.get(j));
                j--;
            }
            out.set(j + 1, link);
            scores.set(j + 1, score);
        }
        if (out.size() > 4) out.subList(4, out.size()).clear();

        if (task == TASK_SCHEDULE) {
            out.add(new Link("", WEEK_URL));
            out.add(new Link("", LIST_URL));
        }
        return out;
    }

    private static int score(int t, Link link) {
        String text = link.text;
        String href = link.href == null ? "" : link.href;
        if (HtmlTables.containsAny(text, "退出", "注销", "登录", "首页", "密码", "帮助",
                "注册", "报名", "申请", "录入", "修改", "复核", "异议", "公告", "通知", "须知",
                "违纪", "补考", "选课", "删除", "提交")) return 0;

        // 不能只凭“查询”或“信息”命中。侧栏的注册、培养计划等栏目也有这些字。
        if (t == TASK_SCHEDULE) {
            if (text.contains("学期课表")) return 10;
            if (href.contains("StuCourseWeekQuery")) return 8;
            if (href.contains("StuCourseQuery")) return 7;
            return text.contains("课表") ? 5 : 0;
        }
        if (t == TASK_EXAM) {
            if (text.contains("学期考试") || href.contains("CourseTestInfo")) return 10;
            return text.contains("考试") && HtmlTables.containsAny(text, "安排", "查询", "信息", "时间") ? 5 : 0;
        }
        if (text.contains("课程成绩") || href.contains("StudentScoreQuery")) return 10;
        return text.contains("成绩") && HtmlTables.containsAny(text, "查询", "信息", "单", "个人") ? 5 : 0;
    }

    static void navigate(WebView web, final Link link, final NavListener listener) {
        if (web == null) return;
        String js = "(function(){var T=" + JSONObject.quote(squeeze(link.text))
                + ",H=" + JSONObject.quote(link.href == null ? "" : link.href) + ";"
                + NAV_BODY
                + "})()";
        web.evaluateJavascript(js, value -> {
            String how = value == null ? "none" : value.replace("\"", "");
            listener.onNavigated(how);
        });
    }

    static String displayOf(Link link) {
        if (link.text != null && !link.text.isEmpty()) return link.text;
        String href = link.href == null ? "" : link.href;
        int slash = href.lastIndexOf('/');
        return slash >= 0 ? href.substring(slash + 1) : href;
    }

    static String squeeze(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }

    /** 优先读内容框架，没有表格时再扫一遍所有同源框架。 */
    static final String EXTRACT_JS =
            "(function(){"
                    + "function txt(el){return (el.innerText||el.textContent||'')"
                    + ".replace(/\\u00a0/g,' ').trim();}"
                    + "function tableData(t){"
                    + "var rows=[];"
                    + "for(var r=0;r<t.rows.length;r++){"
                    + "var cells=[];var row=t.rows[r];"
                    + "for(var c=0;c<row.cells.length;c++){"
                    + "var cell=row.cells[c],value=txt(cell);"
                    // 成绩单有时把排名放在分数的提示文字中。只取明确标为班级排名的提示。
                    + "if(target===2&&/^[0-9]{1,3}(?:[.][0-9]+)?$/.test(value)){"
                    + "var child=cell.querySelector('[title]'),hint=cell.title||(child&&child.title)||'';"
                    + "if(/^(班级|教学班|班内)(排名|名次|排位)[:：]/.test(hint)&&hint.length<48)value+=' '+hint;}"
                    + "cells.push({t:value,rs:cell.rowSpan||1,cs:cell.colSpan||1});}"
                    + "rows.push(cells);}"
                    + "return {text:txt(t),caption:t.caption?txt(t.caption):'',rows:rows};}"
                    + "function collect(doc){"
                    + "var out=[];if(!doc)return out;"
                    + "var ts=doc.querySelectorAll('table');"
                    + "for(var i=0;i<ts.length;i++){var d=tableData(ts[i]);"
                    + "if(d.text&&d.text.length>10)out.push(d);}"
                    + "return out;}"
                    + NjustLogin.DOCS
                    + "var ds=docs(),doc=document,tables=[],target=-1;"
                    + "for(var i=0;i<ds.length;i++){try{var f=ds[i].defaultView.frameElement;"
                    + "if(/\\/(StuCourse(Week)?Query|CourseTestInfo|StudentScoreQuery)[.]aspx$/i.test(ds[i].location.pathname)){"
                    + "doc=ds[i];target=/StuCourse/i.test(doc.location.pathname)?0:/CourseTestInfo/i.test(doc.location.pathname)?1:2;break;}"
                    + "if(f&&(/^PageFrame$/i.test(f.id)||/^PageFrame$/i.test(f.name)))doc=ds[i];"
                    + "}catch(e){}}"
                    + "tables=collect(doc);"
                    + "for(var k=0;k<ds.length&&target<0&&!tables.length;k++){if(ds[k]===doc)continue;"
                    + "var found=collect(ds[k]);if(found.length){tables=found;doc=ds[k];}}"
                    + "return {url:location.href,title:doc.title,target:target,loading:doc.readyState==='loading',"
                    + "text:(doc.body?txt(doc.body):'').substring(0,30000),"
                    + "tables:tables};})()";

    /** 收集主文档和所有同源框架里的链接，供自动定位入口和手动选择页面用。 */
    static final String LINKS_JS =
            "(function(){"
                    + "var seen={},out=[];"
                    + "function scan(doc){"
                    + "if(!doc||out.length>=200)return;"
                    + "var as=doc.querySelectorAll('a');"
                    + "for(var i=0;i<as.length&&out.length<200;i++){"
                    + "var a=as[i];"
                    + "var t=(a.innerText||a.textContent||'').replace(/\\s+/g,'');"
                    + "var h=a.getAttribute('href')||'';"
                    + "if(!t||t.length>30)continue;"
                    + "var key=t;if(seen[key])continue;seen[key]=1;"
                    + "out.push({t:t,h:h});}}"
                    + NjustLogin.DOCS
                    + "var ds=docs();for(var i=0;i<ds.length;i++)scan(ds[i]);"
                    + "return out;})()";

    /** 先按文字点菜单（兼容 __doPostBack），再退回到直接改框架地址。 */
    static final String NAV_BODY =
            NjustLogin.DOCS
                    + "if(T){var ds=docs();"
                    + "for(var k=0;k<ds.length;k++){"
                    + "var as=ds[k].querySelectorAll('a');"
                    + "for(var i=0;i<as.length;i++){"
                    + "var t=(as[i].innerText||as[i].textContent||'').replace(/\\s+/g,'');"
                    + "if(t===T){as[i].click();return 'click';}}}}"
                    + "if(H&&H.indexOf('javascript:')!==0){"
                    + "try{var f=document.querySelector('#PageFrame,frame[name=PageFrame],iframe[name=PageFrame]');"
                    + "if(f){f.src=H;return 'frame';}}catch(e){}"
                    + "location.href=H;return 'nav';}"
                    + "return 'none';";
}
