package com.sol.coursetable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.sol.coursetable.NjustLogin.State.*;

/** 用虚拟时钟模拟 WebView 的异步事件，不登录学校系统。 */
public final class LoginWatcherTest implements LoginWatcher.Driver {
    private long now;
    private final Map<Runnable, Long> tasks = new HashMap<>();
    private final List<NjustLogin.State> events = new ArrayList<>();
    private final LoginWatcher watcher;
    private Consumer<NjustLogin.State> response;

    private LoginWatcherTest(boolean interactive) {
        watcher = new LoginWatcher(this, interactive, 18000, events::add);
        watcher.started();
        watcher.ready();
    }

    @Override public void probe(Consumer<NjustLogin.State> callback) { response = callback; }
    @Override public void post(Runnable task, long delay) { tasks.put(task, now + delay); }
    @Override public void remove(Runnable task) { tasks.remove(task); }

    private void next() {
        Runnable task = tasks.entrySet().stream().min(Map.Entry.comparingByValue()).get().getKey();
        now = tasks.remove(task);
        task.run();
    }

    private void answer(NjustLogin.State state) {
        response = null;
        next();
        require(response != null);
        response.accept(state);
    }

    private void done(NjustLogin.State state) {
        require(tasks.isEmpty() && events.get(events.size() - 1) == state);
    }

    private static void require(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--script")) {
            System.out.print(NjustLogin.SCRIPT);
            return;
        }
        LoginWatcherTest ui = new LoginWatcherTest(true);
        for (int i = 0; i < 50; i++) ui.answer(FORM);
        ui.answer(CAPTCHA_ERROR);
        require(ui.now > 18000 && !ui.events.contains(TIMEOUT));
        // 表单消失，首页异步加入菜单，没有任何新的导航回调。
        long submitted = ui.now;
        ui.answer(PENDING);
        ui.answer(PENDING);
        ui.answer(HOME);
        require(ui.now - submitted < 1000);
        ui.watcher.ready();
        ui.response.accept(HOME);
        ui.done(HOME);
        require(ui.events.stream().filter(s -> s == HOME).count() == 1);

        LoginWatcherTest slow = new LoginWatcherTest(true);
        for (int i = 0; i < 55 && !slow.tasks.isEmpty(); i++) {
            slow.next();
            if (!slow.tasks.isEmpty()) slow.response.accept(PENDING);
        }
        slow.done(TIMEOUT);
        require(slow.now == 18000);
        slow.watcher.retry();
        slow.answer(HOME);
        slow.done(HOME);

        LoginWatcherTest nav = new LoginWatcherTest(true);
        nav.next();
        Consumer<NjustLogin.State> stale = nav.response;
        nav.watcher.started();
        stale.accept(HOME);
        require(!nav.events.contains(HOME));
        nav.watcher.ready();
        nav.next();
        nav.next(); // 脚本丢失回调
        nav.done(TIMEOUT);
        nav.response.accept(HOME);
        nav.done(TIMEOUT);
        nav.watcher.retry();
        nav.watcher.failed();
        nav.done(LOAD_ERROR);
        nav.watcher.stop();
        nav.watcher.started();
        nav.watcher.ready();
        require(nav.tasks.isEmpty());

        LoginWatcherTest noReady = new LoginWatcherTest(true);
        noReady.watcher.started();
        noReady.answer(HOME);
        noReady.done(HOME);
        require(noReady.now < 1000);

        LoginWatcherTest background = new LoginWatcherTest(false);
        background.answer(FORM);
        background.answer(PENDING);
        background.answer(HOME);
        background.done(HOME);
        require(background.events.size() == 1);
        LoginWatcherTest expired = new LoginWatcherTest(false);
        expired.answer(FORM);
        expired.answer(FORM);
        expired.done(FORM);

        LoginWatcherTest transferred = new LoginWatcherTest(false);
        transferred.watcher.continueInBackground();
        for (int i = 0; i < 6; i++) transferred.answer(FORM);
        transferred.answer(PENDING);
        transferred.answer(HOME);
        transferred.done(HOME);
        require(transferred.events.size() == 1);
        LoginWatcherTest incorrect = new LoginWatcherTest(false);
        incorrect.watcher.continueInBackground();
        incorrect.answer(CAPTCHA_ERROR);
        incorrect.done(CAPTCHA_ERROR);

        String origin = NjustLogin.ORIGIN;
        require(NjustLogin.official(origin + "/Default.aspx?section=a|b"));
        String legacy = "http://gsmis.njust.edu.cn";
        String path = "/Default.aspx?section=a|b&tab=1#menu";
        require((origin + path).equals(NjustLogin.secureRedirect(legacy + path)));
        require((origin + path).equals(NjustLogin.secureRedirect(legacy + ":80" + path)));
        require(NjustLogin.official(origin + ":443" + path));
        for (String skip : new String[]{origin, legacy + ".example/", legacy + "@example.org/",
                legacy + ":8888/", "http://example.org/", "about:blank", null}) {
            require(NjustLogin.secureRedirect(skip) == null);
        }
        require(NjustLogin.classify(origin + "/", "\"home\"") == HOME);
        require(NjustLogin.classify(origin + "/Default.aspx", null) == PENDING);
        require(NjustLogin.classify(origin + "/loging.aspx", "null") == PENDING);
        require(NjustLogin.classify(origin + "/", "\"captcha\"") == CAPTCHA_ERROR);
        require(NjustLogin.classify(origin + "/", "\"form\"") == FORM);
        for (String bad : new String[]{"http://gsmis.njust.edu.cn/", origin + ".example/",
                origin + "@example.org/", origin + ":8443/", "about:blank", null}) {
            require(NjustLogin.classify(bad, "\"home\"") == PENDING);
        }
        System.out.println("LoginWatcherTest: 异步登录、超时重试、页面跳转、关闭、会话复用及来源校验通过");
    }
}
