// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1.test;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Diagnostic test only. Does not import a job, confirm, or access USB. */
public final class LifecycleInstrumentation extends Instrumentation {
    private static final String ACTIVITY = "org.motoprint.e2d1.MainActivity";
    private final StringBuilder events = new StringBuilder();
    private final AtomicReference<Activity> first = new AtomicReference<>();
    private final AtomicReference<Activity> recreated = new AtomicReference<>();
    private final CountDownLatch resumedNew = new CountDownLatch(1);

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private void event(String phase, Activity a) {
        if (!ACTIVITY.equals(a.getClass().getName())) return;
        synchronized (events) {
            events.append(SystemClock.elapsedRealtime()).append("ms ").append(phase)
                .append(" id=").append(Integer.toHexString(System.identityHashCode(a)))
                .append(" first=").append(a == first.get()).append('\n');
        }
    }
    private String events() { synchronized (events) { return events.toString(); } }
    private final Application.ActivityLifecycleCallbacks callbacks = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(Activity a, Bundle b) { event("created saved=" + (b != null), a); if (ACTIVITY.equals(a.getClass().getName()) && first.get() != null && a != first.get()) recreated.compareAndSet(null, a); }
        @Override public void onActivityStarted(Activity a) { event("started", a); }
        @Override public void onActivityResumed(Activity a) { event("resumed", a); if (a == recreated.get() && a != null) resumedNew.countDown(); }
        @Override public void onActivityPaused(Activity a) { event("paused", a); }
        @Override public void onActivityStopped(Activity a) { event("stopped", a); }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { event("save", a); }
        @Override public void onActivityDestroyed(Activity a) { event("destroyed", a); }
    };
    private String text(View v) {
        StringBuilder out = new StringBuilder();
        if (v instanceof TextView) out.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) out.append(text(((ViewGroup) v).getChildAt(i)));
        return out.toString();
    }
    private String screen(Activity a) {
        AtomicReference<String> value = new AtomicReference<>();
        runOnMainSync(() -> value.set(text(a.getWindow().getDecorView())));
        return value.get();
    }
    private Button button(View v, String label) {
        if (v instanceof Button && label.contentEquals(((Button) v).getText())) return (Button) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { Button b = button(((ViewGroup) v).getChildAt(i), label); if (b != null) return b; }
        return null;
    }
    private void click(Activity activity, String label) {
        runOnMainSync(() -> { Button b = button(activity.getWindow().getDecorView(), label); require(b != null, "button missing: " + label); require(b.performClick(), "click failed: " + label); });
    }
    private void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        Application app = (Application) getTargetContext().getApplicationContext();
        boolean registered = false;
        try {
            runOnMainSync(() -> app.registerActivityLifecycleCallbacks(callbacks)); registered = true;
            Intent intent = new Intent().setClassName("org.motoprint.e2d1", ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity original = startActivitySync(intent); first.set(original); waitForIdleSync();
            event("initial_reference", original);
            String initial = screen(original);
            require(initial.contains("fakeRuns=0") && initial.contains("reserva=false"), "Requires unconsumed package");
            click(original, "Permiso simulado: conceder"); waitForIdleSync();
            require(screen(original).contains("Permiso simulado=true"), "fake permission not granted");
            event("recreate_request", original);
            runOnMainSync(original::recreate);
            require(resumedNew.await(15, TimeUnit.SECONDS), "New instance did not reach onResume within 15 seconds");
            Activity next = recreated.get();
            require(next != null && next != original, "New activity reference was not observed");
            String state = screen(next);
            require(state.contains("fakeRuns=0") && state.contains("reserva=false") && state.contains("Permiso simulado=true"), "gate/permission changed after recreation");
            click(next, "Permiso simulado: denegar"); waitForIdleSync();
            require(screen(next).contains("Permiso simulado=false"), "fake permission not denied");
            result.putString("result", "PASS: new resumed instance, simulated permission, no fake run");
        } catch (Throwable failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            result.putString("error", failure.toString());
        } finally {
            if (registered) try { runOnMainSync(() -> app.unregisterActivityLifecycleCallbacks(callbacks)); } catch (Throwable e) { result.putString("cleanup_error", e.toString()); }
            result.putString("lifecycle_events", events());
            finish(result.containsKey("error") || result.containsKey("cleanup_error") ? Activity.RESULT_CANCELED : Activity.RESULT_OK, result);
        }
    }
}
