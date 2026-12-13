
// --- E2-P4-C: appended by make-dryrun-factory.py; everything above is the E2-P4-B factory minus the transfer ---

/** Authority, permission request and the enumeration of the very port the authority uses; no port or facade. */
internal class DryRunPhysical(val authority: PhysicalAuthority, val permissions: UsbPermissionRequester,
                              val candidates: () -> List<UsbCandidate>)

internal object DryRunPhysicalFactory {
    fun create(context: Context, stores: AndroidPhysicalStores, permissionIntent: PendingIntent): DryRunPhysical {
        val manager = context.applicationContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val host = AndroidUsbHost(manager, permissionIntent)
        val port = FacadeUsbPort(host)
        val clock = Clock { SystemClock.elapsedRealtimeNanos() }
        return DryRunPhysical(PhysicalAuthority(stores.authorityDriver, port, clock@WRITE_TIMEOUT@), UsbPermissionRequester(host), port::devices)
    }
}
