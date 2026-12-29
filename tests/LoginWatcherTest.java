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
        LoginWatcherTest ui = new LoginWatcherTest(true);
        for (int i = 0; i < 25; i++) ui.answer(FORM);
        ui.answer(CAPTCHA_ERROR);
        require(ui.now > 18000 && !ui.events.contains(TIMEOUT));
        // 表单消失，首页异步加入菜单，没有任何新的导航回调。
        ui.answer(PENDING);
        ui.answer(PENDING);
        ui.answer(HOME);
        ui.watcher.ready();
        ui.response.accept(HOME);
        ui.done(HOME);
        require(ui.events.stream().filter(s -> s == HOME).count() == 1);

        LoginWatcherTest slow = new LoginWatcherTest(true);
        for (int i = 0; i < 30 && !slow.tasks.isEmpty(); i++) {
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

        String origin = NjustLogin.ORIGIN;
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
