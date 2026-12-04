// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p2;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** UI entry point; only explicit user actions can request permission or acquire a connection. */
public final class MainActivity extends Activity {
    private static final String PERMISSION="org.motoprint.e2p2.USB_PERMISSION";
    private UsbManager usb;
    private TextView text;
    private final StringBuilder report=new StringBuilder();
    private final Diagnostic diagnostic=new Diagnostic();
    private String awaitingName;
    private final BroadcastReceiver receiver=new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                awaitingName=null; event("usb", "DESCONEXION; vuelva a enumerar");
            } else if (PERMISSION.equals(intent.getAction())) {
                UsbDevice d=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                boolean match=d!=null && awaitingName!=null && awaitingName.equals(d.getDeviceName()) && connected(d);
                boolean granted=match && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false) && usb.hasPermission(d);
                awaitingName=null;
                event("permiso_resultado",granted?"CONCEDIDO_VERIFICADO":"DENEGADO_O_NO_VERIFICADO");
                event("accion", "El permiso no abre la conexión; pulse Diagnosticar explícitamente.");
            }
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        usb=(UsbManager)getSystemService(Context.USB_SERVICE);
        text=new TextView(this); text.setTextIsSelectable(true); text.setPadding(16,16,16,16);
        LinearLayout layout=new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL);
        addButton(layout,"1. Enumerar e identificar",this::enumerate);
        addButton(layout,"2. Solicitar permiso USB",this::requestPermission);
        addButton(layout,"3. Diagnosticar apertura y cierre",this::runDiagnostic);
        layout.addView(text); ScrollView scroll=new ScrollView(this); scroll.addView(layout); setContentView(scroll);
        event("usb_host",getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST)?"DISPONIBLE":"NO_DECLARADO");
        event("alcance","Solo diagnóstico; ningún dato ni comando se envía a USB.");
    }
    private void addButton(LinearLayout layout,String label,Runnable task) {
        Button b=new Button(this); b.setText(label); b.setOnClickListener(v -> task.run()); layout.addView(b);
    }
    private void event(String key,String value) {
        report.append(key).append('=').append(value).append('\n');
        text.setText("DIAGNÓSTICO USB — SIN TRANSFERENCIA NI IMPRESIÓN\n\n"+report);
    }
    @Override protected void onStart() {
        super.onStart(); IntentFilter filter=new IntentFilter(); filter.addAction(PERMISSION); filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED); else registerReceiver(receiver,filter);
    }
    @Override protected void onStop() { unregisterReceiver(receiver); awaitingName=null; super.onStop(); }
    private boolean connected(UsbDevice d) {
        for (UsbDevice x:usb.getDeviceList().values()) if (x.getDeviceName().equals(d.getDeviceName()) && x.getDeviceId()==d.getDeviceId() && x.getVendorId()==d.getVendorId() && x.getProductId()==d.getProductId()) return true;
        return false;
    }
    private static final class Snapshot {
        final List<UsbDevice> devices=new ArrayList<>(); final List<Diagnostic.Device> descriptors=new ArrayList<>();
    }
    private Snapshot snapshot(boolean show) {
        Snapshot s=new Snapshot(); s.devices.addAll(usb.getDeviceList().values());
        if (show) event("dispositivos",Integer.toString(s.devices.size()));
        for (UsbDevice d:s.devices) {
            if (show) event("dispositivo",String.format(Locale.ROOT,"VID=%04X PID=%04X clase=%d",d.getVendorId(),d.getProductId(),d.getDeviceClass()));
            List<Diagnostic.Interface> interfaces=new ArrayList<>();
            for(int i=0;i<d.getInterfaceCount();i++) {
                UsbInterface f=d.getInterface(i); List<Diagnostic.Endpoint> endpoints=new ArrayList<>();
                if(show) event("interfaz",String.format(Locale.ROOT,"id=%d alterna=%d clase=%d subclase=%d protocolo=%d",f.getId(),f.getAlternateSetting(),f.getInterfaceClass(),f.getInterfaceSubclass(),f.getInterfaceProtocol()));
                for(int j=0;j<f.getEndpointCount();j++) {
                    UsbEndpoint e=f.getEndpoint(j); endpoints.add(new Diagnostic.Endpoint(e.getAddress(),e.getType(),e.getMaxPacketSize()));
                    if(show) event("endpoint",String.format(Locale.ROOT,"direccion=0x%02X tipo=%d paquete=%d",e.getAddress(),e.getType(),e.getMaxPacketSize()));
                }
                interfaces.add(new Diagnostic.Interface(f.getId(),f.getAlternateSetting(),f.getInterfaceClass(),f.getInterfaceSubclass(),f.getInterfaceProtocol(),endpoints));
            }
            s.descriptors.add(new Diagnostic.Device(d.getVendorId(),d.getProductId(),d.getDeviceClass(),interfaces));
        }
        return s;
    }
    private Diagnostic.Selection selected(Snapshot s) {
        Diagnostic.Selection v=Diagnostic.select(s.descriptors);
        UsbInterface f=s.devices.get(v.device).getInterface(v.intf); UsbEndpoint e=f.getEndpoint(v.endpoint);
        event("seleccion",String.format(Locale.ROOT,"interfaz=%d alterna=%d endpoint=0x%02X",f.getId(),f.getAlternateSetting(),e.getAddress()));
        event("permiso_actual",usb.hasPermission(s.devices.get(v.device))?"CONCEDIDO":"NO_CONCEDIDO"); return v;
    }
    private void enumerate() { try { Snapshot s=snapshot(true); selected(s); } catch(Exception e) { event("error",e.getClass().getSimpleName()+":"+e.getMessage()); } }
    private void requestPermission() {
        try {
            Snapshot s=snapshot(false); UsbDevice d=s.devices.get(selected(s).device);
            if(!connected(d)) { event("estado","DESCONECTADO"); return; }
            if(usb.hasPermission(d)) { event("permiso_resultado","YA_CONCEDIDO"); return; }
            if(awaitingName!=null) { event("permiso_resultado","SOLICITUD_PENDIENTE"); return; }
            awaitingName=d.getDeviceName();
            int flags=PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT>=31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent p=PendingIntent.getBroadcast(this,0,new Intent(PERMISSION).setPackage(getPackageName()),flags);
            usb.requestPermission(d,p); event("permiso_resultado","SOLICITADO");
        } catch(Exception e) { awaitingName=null; event("error",e.getClass().getSimpleName()+":"+e.getMessage()); }
    }
    private void runDiagnostic() {
        try {
            Snapshot s=snapshot(false); Diagnostic.Selection selection=selected(s);
            final UsbDevice d=s.devices.get(selection.device); final UsbInterface f=d.getInterface(selection.intf);
            diagnostic.run(new Diagnostic.Host() {
                public boolean connected() { return MainActivity.this.connected(d); }
                public boolean permitted() { return usb.hasPermission(d); }
                public Diagnostic.Session open() {
                    UsbDeviceConnection c=usb.openDevice(d); if(c==null) return null;
                    return new Diagnostic.Session() {
                        public boolean claim() { return c.claimInterface(f,false); }
                        public boolean release() { return c.releaseInterface(f); }
                        public void close() { c.close(); }
                    };
                }
            },this::event);
        } catch(Exception e) { event("error",e.getClass().getSimpleName()+":"+e.getMessage()); }
    }
}
