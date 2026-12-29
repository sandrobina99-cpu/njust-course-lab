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
    private int generation;
    private boolean armed, stopped;
    private boolean formSeen, resumeOnNavigation;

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
        formSeen = false;
        driver.remove(check);
        arm();
        if (interactive) listener.accept(NjustLogin.State.LOADING);
    }

    void ready() {
        if (stopped) return;
        generation++;
        schedule(400);
    }

    void failed() {
        complete(NjustLogin.State.LOAD_ERROR);
    }

    void retry() {
        stop();
        stopped = false;
        formSeen = false;
        arm();
        ready();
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
                formSeen = false;
                schedule(850);
                if (interactive) listener.accept(result);
            } else if (interactive) {
                driver.remove(timeout);
                armed = false;
                schedule(1200);
                listener.accept(result);
            } else if (!formSeen) {
                // 自动跳转期间登录表单可能一闪而过，先确认一次。
                formSeen = true;
                schedule(700);
            } else {
                complete(result);
            }
        });
    }
}
