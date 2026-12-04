// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p2;
import java.util.*;
import java.util.concurrent.*;

public final class DiagnosticTests {
    static int count;
    static void check(boolean value,String msg) { count++; if (!value) throw new AssertionError(msg); }
    static Diagnostic.Device device(int vid,int address,int cls) {
        return new Diagnostic.Device(vid,0x5e,0,Collections.singletonList(new Diagnostic.Interface(0,0,cls,1,2,Collections.singletonList(new Diagnostic.Endpoint(address,2,64)))));
    }
    static void reject(List<Diagnostic.Device> d,String expected) { try { Diagnostic.select(d); throw new AssertionError("expected "+expected); } catch(IllegalArgumentException e) { check(e.getMessage().equals(expected),expected); } }
    static class Fake implements Diagnostic.Host,Diagnostic.Session {
        boolean connected=true, permitted=true, opens=true, claims=true, releases=true, throwOpen=false, throwClaim=false, throwRelease=false, throwClose=false; int open,claim,release,close;
        public boolean connected() { return connected; } public boolean permitted() { return permitted; }
        public Diagnostic.Session open() { open++; if(throwOpen) throw new IllegalStateException(); return opens?this:null; }
        public boolean claim() { claim++; if(throwClaim) throw new IllegalStateException(); return claims; }
        public boolean release() { release++; if(throwRelease) throw new IllegalStateException(); return releases; }
        public void close() { close++; if(throwClose) throw new IllegalStateException(); }
    }
    static String run(Diagnostic d,Fake f) { StringBuilder b=new StringBuilder(); d.run(f,(k,v)->b.append(k).append('=').append(v).append('\n')); return b.toString(); }
    public static void main(String[] args) throws Exception {
        Diagnostic.Device correct=device(0x4b8,4,7);
        check(Diagnostic.select(Collections.singletonList(correct)).endpoint==0,"select");
        reject(Collections.emptyList(),"DISPOSITIVO_AUSENTE"); reject(Arrays.asList(correct,correct),"DISPOSITIVO_AMBIGUO");
        reject(Collections.singletonList(device(0x4b8,5,7)),"ENDPOINT_INCOMPATIBLE");
        reject(Collections.singletonList(device(0x4b8,4,8)),"INTERFAZ_INCOMPATIBLE");
        Diagnostic.Interface intf=correct.interfaces.get(0);
        reject(Collections.singletonList(new Diagnostic.Device(0x4b8,0x5e,0,Arrays.asList(intf,intf))),"INTERFAZ_AMBIGUA");
        Diagnostic.Interface doubled=new Diagnostic.Interface(0,0,7,1,2,Arrays.asList(new Diagnostic.Endpoint(4,2,64),new Diagnostic.Endpoint(4,2,64)));
        reject(Collections.singletonList(new Diagnostic.Device(0x4b8,0x5e,0,Collections.singletonList(doubled))),"ENDPOINT_AMBIGUO");
        Diagnostic d=new Diagnostic(); Fake f=new Fake(); String x=run(d,f);
        check(x.contains("estado=DIAGNOSTICO_COMPLETADO") && f.open==1 && f.claim==1 && f.release==1 && f.close==1,"success and cleanup");
        f=new Fake(); f.permitted=false; x=run(d,f); check(x.contains("PERMISO_DENEGADO") && f.open==0,"denied");
        f=new Fake(); f.opens=false; x=run(d,f); check(x.contains("APERTURA_FALLIDA") && f.close==0,"open fail");
        f=new Fake(); f.claims=false; x=run(d,f); check(x.contains("CLAIM_FALLIDO") && f.release==0 && f.close==1,"claim fail");
        f=new Fake(); f.connected=false; x=run(d,f); check(x.contains("DESCONECTADO") && f.open==0,"disconnect");
        f=new Fake() { int reads; public boolean connected() { return ++reads<3; } }; x=run(d,f); check(x.contains("estado=DESCONECTADO") && f.release==1 && f.close==1,"disconnect after claim");
        f=new Fake() { int reads; public boolean permitted() { return ++reads<2; } }; x=run(d,f); check(x.contains("DESCONECTADO_O_PERMISO_PERDIDO") && f.claim==0 && f.close==1,"permission lost after open");
        f=new Fake(); f.throwOpen=true; x=run(d,f); check(x.contains("estado=ERROR"),"open exception");
        f=new Fake(); f.throwClaim=true; x=run(d,f); check(x.contains("estado=ERROR") && f.close==1,"claim exception");
        f=new Fake(); f.throwRelease=true; x=run(d,f); check(x.contains("LIMPIEZA_INCIERTA") && f.close==1,"release exception");
        f=new Fake(); f.throwClose=true; x=run(d,f); check(x.contains("LIMPIEZA_INCIERTA") && f.release==1,"close exception");
        f=new Fake(); f.releases=false; x=run(d,f); check(x.contains("LIMPIEZA_INCIERTA") && f.close==1,"release false");
        CountDownLatch entered=new CountDownLatch(1), leave=new CountDownLatch(1); Fake shared=new Fake() { public Diagnostic.Session open() { entered.countDown(); try { leave.await(); } catch(InterruptedException e) { throw new RuntimeException(e); } return this; } };
        Thread t=new Thread(()->run(d,shared)); t.start(); check(entered.await(5,TimeUnit.SECONDS),"thread start");
        x=run(d,shared); check(x.contains("SESION_OCUPADA") && shared.claim==0,"concurrent blocked"); leave.countDown(); t.join(); check(shared.close==1,"concurrent cleanup");
        Set<String> methods=new HashSet<>(); for(java.lang.reflect.Method m:Diagnostic.Session.class.getDeclaredMethods()) methods.add(m.getName());
        check(methods.equals(new HashSet<>(Arrays.asList("claim","release","close"))),"capability boundary");
        System.out.println("PASS "+count+" checks");
    }
}
