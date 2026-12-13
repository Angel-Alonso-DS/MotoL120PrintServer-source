// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4

import org.motoprint.e2c1.*
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.security.MessageDigest

private const val NAME = "/dev/bus/usb/001/002"
private const val BACKEND_KEY = "$NAME#1002"
private val payload = ByteArray(40_000) { (it % 241).toByte() }
private val payloadHash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it.toInt() and 255) }

private val printer = UsbDeviceView(NAME, 1002, 0x04b8, 0x005e, 0,
    listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(4, 2, 64)))))

private class FakeHost(var views: List<UsbDeviceView> = listOf(printer)) : UsbHostFacade {
    var permissionChecks = 0; var requests = 0; var opens = 0; var claims = 0; var bulkOuts = 0; var releases = 0; var closes = 0
    /** Operation that throws SecurityException. */
    var deny: String? = null
    val requested = mutableListOf<UsbDeviceView>()
    private fun maybeDeny(operation: String) { if (deny == operation) throw SecurityException("fake $operation") }
    override fun devices() = views
    override fun hasPermission(device: UsbDeviceView): Boolean { permissionChecks++; maybeDeny("hasPermission"); return true }
    override fun requestPermission(device: UsbDeviceView) { requests++; requested.add(device) }
    override fun open(device: UsbDeviceView): UsbConnectionFacade {
        opens++; maybeDeny("open")
        return object : UsbConnectionFacade {
            override fun claim(interfaceIndex: Int): Boolean { claims++; maybeDeny("claim"); return true }
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                bulkOuts++; maybeDeny("bulkOut"); return length
            }
            override fun release(interfaceIndex: Int): Boolean { releases++; return true }
            override fun close() { closes++ }
        }
    }
    fun assertNoTransfer() = check(opens == 0 && claims == 0 && bulkOuts == 0) { "opens=$opens claims=$claims bulkOut=$bulkOuts" }
}

private var cases = 0
private fun case(name: String, body: () -> Unit) { body(); cases++; println("$name PASS") }
private fun expect(code: ErrorCode, block: () -> Unit) {
    val failure = runCatching(block).exceptionOrNull()
    check(failure is TransportException && failure.code == code) { "expected $code, got $failure" }
}

/** A prepared authority over the facade port, with in-memory databases. */
private fun withAuthority(host: FakeHost, body: (PhysicalAuthority, PhysicalAuthority.Binding, Custody) -> Unit) {
    val snapshot = JdbcTestDriver().use { d ->
        val r = Repository(d); r.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        r.importGeneration("generation", ByteArrayInputStream(payload), payload.size, payloadHash)
        r.snapshot("generation")
    }
    JdbcTestDriver().use { ad -> JdbcTestDriver().use { cd ->
        val authority = PhysicalAuthority(ad, FacadeUsbPort(host)); authority.initializeEmpty()
        val custody = Custody(cd); custody.initializeEmpty()
        val binding = PhysicalAuthority.Binding("auth", "job", payload.size, payloadHash, "profile", BACKEND_KEY, PhysicalAuthority.Mode.PHYSICAL)
        check(authority.issue(binding, snapshot))
        check(custody.store("auth", ByteArrayInputStream(payload), payload.size, payloadHash))
        body(authority, binding, custody)
    } }
}
private fun PhysicalAuthority.confirm(b: PhysicalAuthority.Binding): String =
    recordConsent(b, PhysicalAuthority.ConsentSummary(b.job, b.length, b.sha256, b.profile, b.device), true).consentId ?: error("consent rejected")

fun main() {
    case("P01 view to candidate") {
        val composite = UsbDeviceView("/dev/bus/usb/001/007", 7, 0x1234, 0x5678, 239, listOf(
            UsbInterfaceView(1, 2, 3, 4, 5, listOf(UsbEndpointView(0x81, 3, 8), UsbEndpointView(0x02, 2, 512))),
            UsbInterfaceView(6, 0, 8, 6, 80, emptyList())))
        val candidates = FacadeUsbPort(FakeHost(listOf(printer, composite))).devices()
        check(candidates == listOf(
            UsbCandidate(BACKEND_KEY, DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))),
            UsbCandidate("/dev/bus/usb/001/007#7", DeviceDescriptor(0x1234, 0x5678, 239, listOf(
                InterfaceDescriptor(1, 2, 3, 4, 5, listOf(Endpoint(0x81, 3, 8), Endpoint(0x02, 2, 512))),
                InterfaceDescriptor(6, 0, 8, 6, 80, emptyList()))))
        )) { "$candidates" }
        check(EpsonSelector.select(candidates).candidate.key == BACKEND_KEY)
    }
    case("P02 duplicate keys") {
        val host = FakeHost(listOf(printer, printer.copy(productId = 1))); val port = FacadeUsbPort(host)
        expect(ErrorCode.DEVICE) { port.devices() }
        expect(ErrorCode.DEVICE) { port.hasPermission(BACKEND_KEY) }
        expect(ErrorCode.DEVICE) { port.open(BACKEND_KEY) }
        host.assertNoTransfer()
    }
    case("P03 absent device") {
        val host = FakeHost(emptyList()); val port = FacadeUsbPort(host)
        check(port.devices().isEmpty() && port.open(BACKEND_KEY) == null)
        expect(ErrorCode.DISCONNECTED) { port.hasPermission(BACKEND_KEY) }
        expect(ErrorCode.DISCONNECTED) { port.requestPermission(BACKEND_KEY) }
        check(host.permissionChecks == 0 && host.requests == 0); host.assertNoTransfer()
    }
    for (operation in listOf("hasPermission", "open", "claim", "bulkOut")) case("P04 SecurityException in $operation is PERMISSION") {
        val host = FakeHost().also { it.deny = operation }; val port = FacadeUsbPort(host)
        expect(ErrorCode.PERMISSION) {
            port.hasPermission(BACKEND_KEY)
            val c = port.open(BACKEND_KEY)!!
            c.claim(0, false)
            c.bulkOut(0, 0, ByteArray(1), 0, 1, 1)
        }
    }
    case("P05 claim is never forced") {
        val host = FakeHost(); val connection = FacadeUsbPort(host).open(BACKEND_KEY)!!
        expect(ErrorCode.CLAIM) { connection.claim(0, true) }
        check(host.claims == 0)
        check(connection.claim(0, false) && host.claims == 1)
    }
    case("R01 permission requested") {
        val host = FakeHost()
        check(UsbPermissionRequester(host).request(BACKEND_KEY) == UsbPermissionRequester.Outcome.REQUESTED)
        check(host.requests == 1 && host.requested == listOf(printer)); host.assertNoTransfer()
    }
    case("R02 absent device") {
        val host = FakeHost()
        check(UsbPermissionRequester(host).request("$NAME#9") == UsbPermissionRequester.Outcome.ABSENT)
        check(host.requests == 0); host.assertNoTransfer()
    }
    case("R03 ambiguous device") {
        val host = FakeHost(listOf(printer, printer))
        check(UsbPermissionRequester(host).request(BACKEND_KEY) == UsbPermissionRequester.Outcome.AMBIGUOUS)
        check(host.requests == 0); host.assertNoTransfer()
    }
    case("R04 device not selected") {
        val other = printer.copy(deviceName = "/dev/bus/usb/001/005", deviceId = 1005, vendorId = 0x1234)
        val wrongEndpoint = printer.copy(interfaces = listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(5, 2, 64)))))
        for ((views, key) in listOf(listOf(other) to "/dev/bus/usb/001/005#1005", listOf(printer, other) to "/dev/bus/usb/001/005#1005",
                listOf(wrongEndpoint) to BACKEND_KEY)) {
            val host = FakeHost(views)
            check(UsbPermissionRequester(host).request(key) == UsbPermissionRequester.Outcome.NOT_SELECTED) { key }
            check(host.requests == 0); host.assertNoTransfer()
        }
    }
    case("R05 two Epson devices") {
        val second = printer.copy(deviceName = "/dev/bus/usb/001/003", deviceId = 1003)
        val host = FakeHost(listOf(printer, second)); val requester = UsbPermissionRequester(host)
        for (key in listOf(BACKEND_KEY, "/dev/bus/usb/001/003#1003"))
            check(requester.request(key) == UsbPermissionRequester.Outcome.NOT_SELECTED) { key }
        check(host.requests == 0); host.assertNoTransfer()
    }
    case("A01 authority happy path over the facade port") {
        val host = FakeHost()
        withAuthority(host) { a, b, custody ->
            val r = a.runPhysical(b, a.confirm(b), custody)
            check(r.status == "COMPLETED" && r.opens == 1 && r.writes > 0 && r.accepted == payload.size.toLong()) { "$r" }
            check(host.opens == 1 && host.claims == 1 && host.bulkOuts == r.writes && host.releases == 1 && host.closes == 1 && host.requests == 0)
            check(a.inspect("auth") == "COMPLETED")
        }
    }
    case("A02 rejection without consent") {
        val host = FakeHost()
        withAuthority(host) { a, b, custody ->
            val r = a.runPhysical(b, "no-such-consent", custody)
            check(r.status == "REJECTED" && r.opens == 0 && a.inspect("auth") == "AUTHORIZED") { "$r" }
            host.assertNoTransfer(); check(host.requests == 0)
        }
    }
    case("A03 SecurityException before the reservation") {
        val host = FakeHost()
        withAuthority(host) { a, b, custody ->
            val id = a.confirm(b); host.deny = "hasPermission"
            val r = a.runPhysical(b, id, custody)
            check(r.status == "REJECTED" && a.inspect("auth") == "AUTHORIZED") { "$r" }
            host.assertNoTransfer()
        }
    }
    for (operation in listOf("open", "claim", "bulkOut")) case("A04 SecurityException in $operation after the reservation") {
        val host = FakeHost()
        withAuthority(host) { a, b, custody ->
            val id = a.confirm(b); host.deny = operation
            val r = a.runPhysical(b, id, custody)
            val connected = if (operation == "open") 0 else 1
            check(r.status == "UNCERTAIN" && r.opens == connected && r.accepted == 0L) { "$r" }
            val stored = a.result("auth")!!
            check(stored.terminal == "UNCERTAIN" && stored.error!!.startsWith("PERMISSION:")) { "$stored" }
            check(host.closes == connected && host.requests == 0)
        }
    }
    println("USB backend: $cases cases PASS")
}
