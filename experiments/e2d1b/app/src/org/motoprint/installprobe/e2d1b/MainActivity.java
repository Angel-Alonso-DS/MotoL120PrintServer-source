// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.installprobe.e2d1b;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Isolated installation experiment. The marker is written only after a button press. */
public final class MainActivity extends Activity {
    private TextView status;
    private SharedPreferences preferences;

    @SuppressWarnings("deprecation")
    private String version() {
        try {
            int code = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            return code == 1 ? "VERSION_A" : code == 2 ? "VERSION_B" : "VERSION_DESCONOCIDA " + code;
        } catch (PackageManager.NameNotFoundException e) {
            return "VERSION_ERROR";
        }
    }

    private void refresh() {
        String marker = preferences.getString("marker", "AUSENTE");
        status.setText("E2-D1-B — SOLO PRUEBA DE INSTALACIÓN\n" + version()
                + "\nMarcador: " + marker);
    }

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences("probe", MODE_PRIVATE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 24);
        status = new TextView(this);
        status.setTextSize(20);
        layout.addView(status);
        Button write = new Button(this);
        write.setText("Guardar marcador de prueba");
        write.setOnClickListener(v -> {
            boolean ok = preferences.edit().putString("marker", "E2D1B_MARCADOR_A").commit();
            refresh();
            if (!ok) status.append("\nERROR: no se confirmó la escritura");
        });
        layout.addView(write);
        setContentView(layout);
        refresh();
    }
}
