// 用最小文档对象运行打包进 APK 的探测脚本，无需访问学校或安装第三方依赖。
const assert = require("node:assert/strict");
const script = new (require("node:vm").Script)(require("node:fs").readFileSync(0, "utf8"));
const origin = "https://gsmis.njust.edu.cn";
const header = "首页 | 培养 | 学位 | 其他 | 研工 | 退出";
const sidebar = "培养管理 学期注册信息管理 个人基本信息管理 课务管理 必修环节 中期考核";
const blank = "没有信息数据";

function page(innerText, ...children) {
    return {
        body: { innerText },
        location: { pathname: "/" },
        querySelectorAll: selector => selector === "frame,iframe"
            ? children.map(contentDocument => ({ contentDocument })) : [],
        querySelector: () => null,
        getElementById: () => null
    };
}
function probe(document, site = origin) {
    return script.runInNewContext({ document, location: { origin: site } });
}
const portal = page(header + sidebar + blank);
assert.equal(probe(portal), "home");
assert.equal(probe(page("", page(header), page(sidebar), page(blank))), "home");
assert.equal(probe(page(header)), "home");
assert.equal(probe(page(sidebar)), "home");
for (const text of [blank, "研究生综合管理信息系统", "首页 退出", "课务管理"]) {
    assert.equal(probe(page(text)), "pending");
}
assert.equal(probe(portal, "https://example.org"), "pending");
assert.equal(probe(page(header, page("会话已过期，请重新登录"))), "pending");
const form = page("登录");
form.getElementById = id => id === "PassWord" ? { ownerDocument: form, type: "password" } : null;
assert.equal(probe(page(header, form)), "form");
form.body.innerText += " 验证码不正确";
assert.equal(probe(page(header, form)), "captcha");
console.log("LoginPageTest: 首页、分栏、空数据、过期会话及登录表单识别通过");
