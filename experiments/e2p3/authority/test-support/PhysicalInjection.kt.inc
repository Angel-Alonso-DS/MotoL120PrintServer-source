// SPDX-License-Identifier: GPL-3.0-or-later
    /** Test-only physical-shaped route; callers supply USB ports, never a transport/factory. */
    @Synchronized fun runPhysicalWithPortsForTest(b: Binding, custody: Custody, port: UsbPermissionPort, cancel: Cancellation = Cancellation()): IntegratedResult {
        if (!valid(b) || b.mode != Mode.PHYSICAL) return IntegratedResult("REJECTED",0,0,0)
        val snapshot = try { custody.load(b.authorization,b.length,b.sha256) } catch (_: Exception) { return IntegratedResult("REJECTED",0,0,0) } ?: return IntegratedResult("REJECTED",0,0,0)
        val selected = try { EpsonSelector.select(port.devices()) } catch (_: Exception) { return IntegratedResult("REJECTED",0,0,0) }
        if (selected.candidate.key != b.device || !port.hasPermission(b.device)) return IntegratedResult("REJECTED",0,0,0)
        val nonce=UUID.randomUUID().toString()
        try {
            val reserved=transaction { tx -> schema(tx); tx.exec("UPDATE authorizations SET state='RESERVED',nonce=? WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED' AND NOT EXISTS (SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED'))",listOf(nonce)+args(b))==1 }
            if (!reserved) return IntegratedResult("REJECTED",0,0,0)
            val started=transaction { tx -> schema(tx); tx.exec("UPDATE authorizations SET state='STARTED' WHERE authorization=? AND job=? AND nonce=? AND state='RESERVED'",listOf(b.authorization,b.job,nonce))==1 }
            if (!started) return IntegratedResult("UNCERTAIN",0,0,0)
            val cap=Capability(b,nonce); check(cap.binding.mode==Mode.PHYSICAL && cap.consume())
            val transport=IntegratedPhysicalTransport(port,selected)
            val source=object: PrintJobSource { override val metadata=JobMetadata(snapshot.length.toLong(),snapshot.sha256); override fun open()=snapshot.open() }
            val observed=CleanupObserver(transport)
            val result=TransferController(File(".")).run(source,observed,5000,cancel)
            val state=if(result.success) "COMPLETED" else "UNCERTAIN"
            return try { val saved=transaction { tx -> persistResult(tx,b,nonce,state,result,observed.cleanup) }; IntegratedResult(if(saved) state else "UNCERTAIN",transport.opens,transport.writes,result.bytes) } catch (_:Exception) { IntegratedResult("UNCERTAIN",transport.opens,transport.writes,result.bytes) }
        } catch (_:Exception) { return IntegratedResult("BLOCKED_OR_UNCERTAIN",0,0,0) }
    }
    private class IntegratedPhysicalTransport(port: UsbPermissionPort, selected: SelectedUsb): UsbTransport {
        var opens=0; var writes=0
        private val countedPort=object: UsbPermissionPort by port {
            override fun open(key:String): UsbConnectionPort? {
                val connection=port.open(key); if(connection != null) opens++; return connection
            }
        }
        private val delegate=PhysicalUsbTransport(countedPort,selected)
        override val physical=true
        override fun connected()=delegate.connected()
        override fun open() { delegate.open() }
        override fun write(buffer:ByteArray,offset:Int,length:Int,timeoutMs:Int):Int { writes++; return delegate.write(buffer,offset,length,timeoutMs) }
        override fun close()=delegate.close()
    }
