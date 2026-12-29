package com.sol.coursetable;

import java.net.URI;

/** 登录探测只返回页面状态，不传回账号、正文、地址参数或 Cookie。 */
final class NjustLogin {
    static final String ORIGIN = "https://gsmis.njust.edu.cn";

    enum State { LOADING, FORM, CAPTCHA_ERROR, PENDING, HOME, TIMEOUT, LOAD_ERROR }

    private NjustLogin() {}

    static boolean official(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "gsmis.njust.edu.cn".equalsIgnoreCase(uri.getHost())
                    && uri.getRawUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static State classify(String url, String result) {
        if (!official(url)) return State.PENDING;
        if ("\"home\"".equals(result)) return State.HOME;
        if ("\"form\"".equals(result)) return State.FORM;
        if ("\"captcha\"".equals(result)) return State.CAPTCHA_ERROR;
        return State.PENDING;
    }

    // 与菜单收集、跳转使用同一组同源文档，兼容多层 frame 和 iframe。
    static final String DOCS =
            "function docs(){var ds=[document];"
            + "for(var k=0;k<ds.length&&ds.length<40;k++){"
            + "var fs=ds[k].querySelectorAll('frame,iframe');"
            + "for(var i=0;i<fs.length&&ds.length<40;i++){try{var d=fs[i].contentDocument;"
            + "if(d&&ds.indexOf(d)<0)ds.push(d);}catch(e){}}}return ds;}";

    static final String SCRIPT =
            "(function(){if(location.origin!=='" + ORIGIN + "')return 'pending';"
            + DOCS
            + "function visible(el){if(!el||el.type==='hidden')return false;"
            + "var w=el.ownerDocument.defaultView;"
            + "for(var n=el;n&&n.nodeType===1;n=n.parentElement){"
            + "var s=w.getComputedStyle(n);if(n.hidden||s.display==='none'||s.visibility==='hidden')return false;}"
            + "return true;}"
            + "var ds=docs(),menu=false,exit=false,student=false,features=0;"
            + "for(var k=0;k<ds.length;k++){var d=ds[k];"
            + "var text=(d.body?(typeof d.body.innerText==='string'?d.body.innerText:d.body.textContent||''):'').replace(/\\s+/g,'');"
            + "if(k&&d.defaultView&&d.defaultView.frameElement&&!visible(d.defaultView.frameElement))continue;"
            + "var p=d.getElementById('PassWord')||d.querySelector('input[type=password]');"
            + "if(visible(p)&&(d.getElementById('UserName')||d.getElementById('ValidateCode')"
            + "||d.getElementById('btLogin')||/登录|登陆/.test(text))){"
            + "return /验证码.{0,12}(错误|不正确|重新输入)/.test(text)?'captcha':'form';}"
            + "if(/请重新登[录陆]|登录已失效|会话已过期/.test(text))return 'pending';"
            + "if(d.getElementById('MenuFrame')||d.getElementById('PageFrame'))menu=true;"
            + "var fs=d.querySelectorAll('frame,iframe');"
            + "for(var i=0;i<fs.length;i++){var f=fs[i];"
            + "if(/^(MenuFrame|PageFrame)$/i.test(f.id)||/^(MenuFrame|PageFrame)$/i.test(f.name))menu=true;}"
            + "var links=d.querySelectorAll('a,button,input[type=button],[role=menuitem]');"
            + "for(var j=0;j<links.length;j++){var a=links[j];"
            + "var t=(a.textContent||a.title||a.getAttribute('value')||'').replace(/\\s+/g,'');"
            + "if(/^(安全退出|退出系统|退出登[录陆]|注销登[录陆]|注销|退出|登出)$/.test(t))exit=true;"
            + "if(/课表/.test(t))features|=1;if(/成绩查询|查询成绩|个人成绩/.test(t))features|=2;"
            + "if(/考试安排|考试查询/.test(t))features|=4;}"
            + "if(/课表查询|个人课表|学期课表/.test(text)&&/成绩查询|考试安排/.test(text))menu=true;"
            + "if(/安全退出|退出系统|退出登录/.test(text)&&/个人信息|修改密码|欢迎您|我的课表/.test(text))exit=true;"
            + "if(/\\/gstudent\\//i.test(d.location.pathname)&&d.querySelector('table')"
            + "&&/星期一|课程名称|课程编号/.test(text))student=true;}"
            + "return menu||exit||student||(features&(features-1))?'home':'pending';})()";
}
