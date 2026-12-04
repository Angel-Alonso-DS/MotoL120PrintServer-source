// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

/** Requires a fresh, unconsumed diagnostic package. Never clears its data. */
public final class LifecycleInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private String text(View v) {
        StringBuilder result = new StringBuilder();
        if (v instanceof TextView) result.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) result.append(text(((ViewGroup) v).getChildAt(i)));
        return result.toString();
    }
    private Button button(View v, String label) {
        if (v instanceof Button && label.contentEquals(((Button) v).getText())) return (Button) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { Button b = button(((ViewGroup) v).getChildAt(i), label); if (b != null) return b; }
        return null;
    }
    private void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ActivityMonitor monitor = addMonitor("org.motoprint.e2d1.MainActivity", null, false);
            Intent intent = new Intent().setClassName("org.motoprint.e2d1", "org.motoprint.e2d1.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity first = startActivitySync(intent); waitForIdleSync();
            String initial = text(first.getWindow().getDecorView());
            require(initial.contains("fakeRuns=0") && initial.contains("reserva=false"), "Requires unused package, fakeRuns=0 and reserva=false");
            Button grant = button(first.getWindow().getDecorView(), "Permiso simulado: conceder");
            require(grant != null, "grant button missing"); runOnMainSync(grant::performClick); waitForIdleSync();
            require(text(first.getWindow().getDecorView()).contains("Permiso simulado=true"), "fake permission not granted");
            // Drain the monitor event for initial launch, then observe a new Activity instance.
            waitForMonitorWithTimeout(monitor, 1000);
            runOnMainSync(first::recreate);
            Activity second = waitForMonitorWithTimeout(monitor, 10000); waitForIdleSync();
            require(second != null && second != first, "Activity recreation was not observed");
            SystemClock.sleep(1200); waitForIdleSync();
            String state = text(second.getWindow().getDecorView());
            require(state.contains("fakeRuns=0") && state.contains("reserva=false") && state.contains("Permiso simulado=true"), "recreation changed gate or permission");
            Button deny = button(second.getWindow().getDecorView(), "Permiso simulado: denegar");
            require(deny != null, "deny button missing"); runOnMainSync(deny::performClick); waitForIdleSync();
            require(text(second.getWindow().getDecorView()).contains("Permiso simulado=false"), "fake permission not denied");
            result.putString("result", "PASS: recreation and simulated permission, no fake run"); finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) { result.putString("error", failure.toString()); finish(Activity.RESULT_CANCELED, result); }
    }
}
