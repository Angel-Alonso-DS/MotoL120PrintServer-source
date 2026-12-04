// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p2;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Host-side diagnostic contract: no transfer or command capability. */
public final class Diagnostic {
    public static final class Endpoint {
        public final int address, type, maxPacket;
        public Endpoint(int address, int type, int maxPacket) { this.address=address; this.type=type; this.maxPacket=maxPacket; }
    }
    public static final class Interface {
        public final int id, alternate, cls, sub, protocol;
        public final List<Endpoint> endpoints;
        public Interface(int id, int alternate, int cls, int sub, int protocol, List<Endpoint> endpoints) {
            this.id=id; this.alternate=alternate; this.cls=cls; this.sub=sub; this.protocol=protocol; this.endpoints=endpoints;
        }
    }
    public static final class Device {
        public final int vid, pid, cls;
        public final List<Interface> interfaces;
        public Device(int vid, int pid, int cls, List<Interface> interfaces) { this.vid=vid; this.pid=pid; this.cls=cls; this.interfaces=interfaces; }
    }
    public static final class Selection {
        public final int device, intf, endpoint;
        Selection(int device, int intf, int endpoint) { this.device=device; this.intf=intf; this.endpoint=endpoint; }
    }
    public interface Session { boolean claim() throws Exception; boolean release() throws Exception; void close() throws Exception; }
    public interface Host { boolean connected() throws Exception; boolean permitted() throws Exception; Session open() throws Exception; }
    public interface Log { void event(String name, String value); }
    public static Selection select(List<Device> devices) {
        int found=-1;
        for (int i=0;i<devices.size();i++) if (devices.get(i).vid==0x04b8 && devices.get(i).pid==0x005e) {
            if (found!=-1) throw new IllegalArgumentException("DISPOSITIVO_AMBIGUO"); found=i;
        }
        if (found<0) throw new IllegalArgumentException("DISPOSITIVO_AUSENTE");
        Device d=devices.get(found);
        if (d.cls!=0 && d.cls!=7) throw new IllegalArgumentException("CLASE_INCOMPATIBLE");
        int candidate=-1, endpoint=-1;
        for (int i=0;i<d.interfaces.size();i++) {
            Interface f=d.interfaces.get(i);
            if (f.id==0 && f.alternate==0) {
                if (candidate!=-1) throw new IllegalArgumentException("INTERFAZ_AMBIGUA");
                candidate=i;
                if (f.cls!=7 || f.sub!=1 || f.protocol!=2) throw new IllegalArgumentException("INTERFAZ_INCOMPATIBLE");
                for (int j=0;j<f.endpoints.size();j++) {
                    Endpoint e=f.endpoints.get(j);
                    if ((e.address & 0x80)==0 && e.type==2) {
                        if (endpoint!=-1) throw new IllegalArgumentException("ENDPOINT_AMBIGUO");
                        if (e.address!=4 || e.maxPacket!=64) throw new IllegalArgumentException("ENDPOINT_INCOMPATIBLE");
                        endpoint=j;
                    }
                }
            }
        }
        if (candidate<0 || endpoint<0) throw new IllegalArgumentException("DESCRIPTOR_INCOMPATIBLE");
        return new Selection(found,candidate,endpoint);
    }
    private final AtomicBoolean active = new AtomicBoolean(false);
    public void run(Host host, Log log) {
        if (!active.compareAndSet(false,true)) { log.event("estado","SESION_OCUPADA"); return; }
        Session session=null; boolean claimed=false; String outcome="ERROR";
        try {
            if (!host.connected()) { outcome="DESCONECTADO"; return; }
            if (!host.permitted()) { outcome="PERMISO_DENEGADO"; return; }
            session=host.open(); log.event("open",session==null?"FALLO":"OK");
            if (session==null) { outcome="APERTURA_FALLIDA"; return; }
            if (!host.connected() || !host.permitted()) { outcome="DESCONECTADO_O_PERMISO_PERDIDO"; return; }
            claimed=session.claim(); log.event("claim",claimed?"OK":"FALLO");
            outcome=claimed ? (host.connected()?"DIAGNOSTICO_COMPLETADO":"DESCONECTADO") : "CLAIM_FALLIDO";
        } catch (Exception e) { log.event("excepcion",e.getClass().getSimpleName()); outcome="ERROR"; }
        finally {
            if (session!=null) {
                if (claimed) try { boolean ok=session.release(); log.event("release",ok?"OK":"FALLO"); if (!ok) outcome="LIMPIEZA_INCIERTA"; } catch (Exception e) { log.event("release","EXCEPCION:"+e.getClass().getSimpleName()); outcome="LIMPIEZA_INCIERTA"; }
                try { session.close(); log.event("close","OK"); } catch (Exception e) { log.event("close","EXCEPCION:"+e.getClass().getSimpleName()); outcome="LIMPIEZA_INCIERTA"; }
            }
            log.event("estado",outcome); active.set(false);
        }
    }
}
