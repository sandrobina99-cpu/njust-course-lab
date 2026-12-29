package com.sol.coursetable;

import java.util.function.Consumer;

/** 表单可一直等用户输入；表单消失后有界重试，不依赖第二次 onPageFinished。 */
final class LoginWatcher {
    interface Driver {
        void probe(Consumer<NjustLogin.State> callback);
        void post(Runnable task, long delay);
        void remove(Runnable task);
    }

    private final Driver driver;
    private final boolean interactive;
    private final Consumer<NjustLogin.State> listener;
    private final long timeoutMs;
    private final Runnable timeout = () -> complete(NjustLogin.State.TIMEOUT);
    private final Runnable check = this::probe;
    private int generation, pendingCount, formChecks;
    private boolean transferred;
    private boolean armed, stopped;
    private boolean resumeOnNavigation;

    LoginWatcher(Driver driver, boolean interactive, long timeoutMs, Consumer<NjustLogin.State> listener) {
        this.driver = driver;
        this.interactive = interactive;
        this.timeoutMs = timeoutMs;
        this.listener = listener;
        arm();
    }

    private void arm() {
        if (armed) return;
        armed = true;
        driver.post(timeout, timeoutMs);
    }

    private void schedule(long delay) {
        driver.remove(check);
        driver.post(check, delay);
    }

    void started() {
        if (stopped && !resumeOnNavigation) return;
        stopped = false;
        resumeOnNavigation = false;
        generation++;
        formChecks = pendingCount = 0;
        // 部分 WebView 在框架仍加载时迟迟不发 ready 回调。
        schedule(900);
        arm();
        if (interactive) listener.accept(NjustLogin.State.LOADING);
    }

    void ready() {
        if (stopped) return;
        generation++;
        schedule(100);
    }

    void failed() {
        complete(NjustLogin.State.LOAD_ERROR);
    }

    // 同一 WebView 转到服务后可能不再触发页面加载事件，直接检查当前文档。
    void continueInBackground() {
        transferred = true;
        retry();
    }

    void retry() {
        stop();
        stopped = false;
        formChecks = pendingCount = 0;
        arm();
        schedule(0);
    }

    void stop() {
        resumeOnNavigation = false;
        stopped = true;
        generation++;
        driver.remove(check);
        driver.remove(timeout);
        armed = false;
    }

    private void complete(NjustLogin.State result) {
        if (stopped) return;
        stop();
        resumeOnNavigation = interactive;
        listener.accept(result);
    }

    private void probe() {
        if (stopped) return;
        arm(); // 脚本回调本身丢失也能超时退出
        final int id = generation;
        driver.probe(result -> {
            if (stopped || id != generation) return;
            if (result == NjustLogin.State.HOME) {
                complete(result);
            } else if (result == NjustLogin.State.PENDING) {
                formChecks = 0;
                schedule(pendingCount++ < 8 ? 230 : 600);
                if (interactive) listener.accept(result);
            } else if (interactive) {
                pendingCount = 0;
                driver.remove(timeout);
                armed = false;
                schedule(450);
                listener.accept(result);
            } else if (result == NjustLogin.State.FORM && ++formChecks < (transferred ? 12 : 2)) {
                // 正在提交的登录表单可暂时保留在原页面，等待异步验证结果。
                schedule(350);
            } else {
                complete(result);
            }
        });
    }
}
