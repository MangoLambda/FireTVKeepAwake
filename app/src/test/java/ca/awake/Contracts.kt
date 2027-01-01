package ca.awake

import java.io.*
import java.net.*
import java.security.*
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test

class Contracts {
    private val settings =
        mutableMapOf(
            "secure sleep_timeout" to "12000",
            "system screen_off_timeout" to "30000",
            "secure screensaver_enabled" to "1",
        )
    private val actions = mutableListOf<String>()
    private var fail = ""
    private val history =
        object : Journal {
            val records = mutableMapOf<String, Map<Option, String>>()

            override fun originals(id: String) = records[id].orEmpty()

            override fun save(id: String, values: Map<Option, String>) {
                records[id] = values.toMap()
            }
        }
    private var afterResolve: () -> Unit = {}
    private var power = "Awake"
    private var foreground = "com.amazon.cloud9/.Main"
    private val tv =
        Television(
            Shell { cmd ->
                actions.add(cmd)
                val args = cmd.split(" ")
                when {
                    cmd == "settings get secure android_id" -> "0123456789abcdef"
                    cmd.startsWith("getprop") -> "model"
                    cmd.startsWith("settings get ") ->
                        settings[cmd.removePrefix("settings get ")] ?: "null"
                    cmd.startsWith("settings put ") -> {
                        if (args[3] == fail) "SecurityException"
                        else {
                            settings[args[2] + " " + args[3]] = args[4]
                            ""
                        }
                    }
                    cmd.startsWith("settings delete ") -> {
                        settings.remove(cmd.removePrefix("settings delete "))
                        "Deleted 1 rows"
                    }
                    cmd == "dumpsys power | grep mWakefulness=" -> "mWakefulness=$power"
                    cmd == "dumpsys window | grep mCurrentFocus" -> "mCurrentFocus=Window{a u0 $foreground}"
                    cmd == "input keyevent 0" -> ""
                    cmd.startsWith("cmd package") -> "com.amazon.cloud9/.Main".also { afterResolve() }
                    cmd.startsWith("am start") -> "Status: ok"
                    else -> error(cmd)
                }
            },
            history,
        )
    private val id = tv.identity()

    @Test
    fun backupSurvivesRepeatedWrites() {
        val before = settings.toMap()
        repeat(2) { assertTrue(tv.configure(id, setOf(Option.Saver)).values.all { it }) }
        assertEquals("0", settings[Option.Sleep.path])
        assertEquals("2147460000", settings[Option.Screen.path])
        assertEquals(3, actions.count { it.startsWith("settings put") })
        tv.configure(id, restore = true)
        assertEquals(before, settings)
        assertTrue(history.originals(id).isEmpty())
    }

    @Test
    fun previewSelectsOnlyEnabledIdleFeaturesAndRestoresThem() {
        assertEquals(listOf(Option.Saver), enabledIdleFeatures(tv.readAll()))
        settings[Option.Ambient.path] = "1"
        val before = settings.toMap()
        val preview = tv.readAll()
        val extra = enabledIdleFeatures(preview).toSet()
        assertEquals(setOf(Option.Saver, Option.Ambient), extra)
        tv.configure(id, extra, preview = preview)
        assertEquals("0", settings[Option.Saver.path])
        assertEquals("0", settings[Option.Ambient.path])
        assertTrue(enabledIdleFeatures(tv.readAll()).isEmpty())
        tv.configure(id, restore = true)
        assertEquals(before, settings)
    }

    @Test
    fun stalePreviewBlocksAllChanges() {
        val preview = tv.readAll()
        settings[Option.Screen.path] = "999"
        assertThrows(StalePreview::class.java) { tv.configure(id, preview = preview) }
        assertTrue(actions.none { it.startsWith("settings put") })
        assertTrue(history.originals(id).isEmpty())
    }

    @Test
    fun missingPrimaryIsDeleted() {
        settings.remove(Option.Sleep.path)
        tv.configure(id)
        tv.configure(id, restore = true)
        assertFalse(settings.containsKey(Option.Sleep.path))
    }

    @Test
    fun missingOptionalIsNeverCreated() {
        assertFalse(tv.configure(id, setOf(Option.Ambient)).getValue(Option.Ambient))
        assertFalse(settings.containsKey(Option.Ambient.path))
    }

    @Test
    fun deniedOrMalformedIsNotWritable() {
        settings[Option.Screen.path] = "Permission denial"
        assertEquals(ERROR, tv.read(Option.Screen))
        assertFalse(tv.configure(id).getValue(Option.Screen))
    }

    @Test
    fun partialFailureCanBeRetried() {
        fail = Option.Screen.key
        assertFalse(tv.configure(id).getValue(Option.Screen))
        fail = ""
        tv.configure(id)
        fail = Option.Sleep.key
        tv.configure(id, restore = true)
        assertEquals(setOf(Option.Sleep), history.originals(id).keys)
        fail = ""
        tv.configure(id, restore = true)
        assertEquals("12000", settings[Option.Sleep.path])
    }

    @Test
    fun cannotRestoreAnotherDevice() {
        tv.configure(id)
        assertThrows(IdentityError::class.java) { tv.configure("other", restore = true) }
        assertEquals("0", settings[Option.Sleep.path])
    }

    @Test
    fun linkIsOneArgument() {
        for (url in
            listOf(
                "javascript:x",
                "file:///",
                "https://a b",
                "http://a:70000",
                "https://a/\n",
                "http://a@b",
            )) assertFalse(validUrl(url))
        val link = "http://192.168.0.1:8080/x?q=a'b&x=1"
        assertTrue(validUrl(link))
        tv.open("com.amazon.cloud9", link)
        assertTrue(actions.last().endsWith("-d 'http://192.168.0.1:8080/x?q=a'\\''b&x=1'"))
    }

    @Test
    fun networkLimits() {
        listOf("0x10.1.1.1", "1.2.3.256", "1.2.3", "1.2.3.04", "host").forEach {
            assertNull(ipv4(it))
        }
        val lan = Subnet(ipv4("192.168.1.22")!!, 28)
        assertEquals(13, lan.nearby().size)
        assertFalse(lan.allows(ipv4("192.168.1.31")!!))
        assertFalse(lan.allows(ipv4("192.168.1.32")!!))
        assertEquals(253, Subnet(lan.me, 16).nearby().size)
    }

    @Test
    fun discoveryMerges() {
        val d = Device("10.0.0.2", name = "Amazon")
        assertEquals(listOf(d.copy(open = true)), merge(listOf(d), Device(d.ip, open = true)))
    }

    @Test
    fun silkReturnsFromHome() {
        fun check() = tv.checkDisplay("com.amazon.cloud9", "https://example.org/") {}
        assertEquals(R.string.running, check())
        foreground = "com.amazon.tv.launcher/.ui.HomeActivity"
        assertEquals(R.string.opened, check())
        assertTrue(actions.single { it.startsWith("am start") }.contains("VIEW -d 'https://example.org/'"))
        assertEquals(1, actions.count { it == "input keyevent 0" })
        foreground = "com.amazon.cloud9/.Main"
        assertEquals(R.string.running, check())
    }

    @Test
    fun recoveryRequiresAwakeHomeAndOptIn() {
        foreground = "com.amazon.tv.launcher/.Home"
        assertEquals(R.string.paused, tv.checkDisplay("", "") {})
        power = "Asleep"
        assertEquals(R.string.paused, tv.checkDisplay("com.amazon.cloud9", "") {})
        power = "Awake"
        for (other in listOf("com.example/.Video", "com.amazon.tv.launcher.fake/.Home", "null")) {
            foreground = other
            assertEquals(R.string.paused, tv.checkDisplay("com.amazon.cloud9", "") {})
        }
        assertFalse(actions.any { it.startsWith("am start") || it.startsWith("input ") })
        foreground = "com.amazon.tv.launcher/.Home"
        assertEquals(R.string.opened, tv.checkDisplay("com.amazon.cloud9", "") {})
        assertTrue(actions.last().contains("android.intent.action.MAIN"))
    }

    @Test
    fun recoveryDoesNotInterruptAnAppOpenedDuringResolution() {
        foreground = "com.amazon.tv.launcher/.Home"
        afterResolve = { foreground = "com.other/.Player" }
        assertEquals(R.string.paused, tv.checkDisplay("com.amazon.cloud9", "") {})
        assertFalse(actions.any { it.startsWith("am start") })
    }

    @Test
    fun pulseOnlyWhenAwakeWithSilk() {
        assertEquals(R.string.running, tv.checkDisplay("", "") {})
        power = "Asleep"
        assertEquals(R.string.paused, tv.checkDisplay("", "") {})
        power = "Awake"
        foreground = "home"
        assertEquals(R.string.paused, tv.checkDisplay("", "") {})
        assertEquals(1, actions.count { it == "input keyevent 0" })
    }

    @Test
    fun localeParity() {
        fun keys(dir: String) =
            Regex("name=\"([^\"]+)\"")
                .findAll(File("src/main/res/$dir/strings.xml").readText())
                .map { it.value }
                .toSet()
        assertEquals(keys("values"), keys("values-fr-rCA"))
    }

    private val key by lazy {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }

    private fun server(
        reply: (DataInputStream, OutputStream) -> Unit,
        client: (Adb, InetSocketAddress) -> Unit,
    ) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val task = FutureTask {
                server.accept().use {
                    it.soTimeout = 5000
                    val input = DataInputStream(it.getInputStream())
                    assertEquals("CNXN", input.receive().type)
                    reply(input, it.getOutputStream())
                }
            }
            Thread(task).start()
            Adb(Socket()).use { client(it, server.localSocketAddress as InetSocketAddress) }
            task.get()
        }
    }

    @Test
    fun authAndReconnect() {
        repeat(2) { attempt ->
            var prompted = false
            server({ input, out ->
                val content = "Challenge".toByteArray()
                val token = MessageDigest.getInstance("SHA-1").digest(content)
                out.frame("AUTH", 1, 0, token)
                val signed = input.receive()
                assertEquals(2, signed.a)
                assertTrue(
                    Signature.getInstance("SHA1withRSA").run {
                        initVerify(key.public)
                        update(content)
                        verify(signed.bytes)
                    }
                )
                if (attempt == 0) {
                    out.frame("AUTH", 1, 0, token)
                    val pub = input.receive()
                    assertEquals(3, pub.a)
                    assertEquals(
                        524,
                        java.util.Base64.getDecoder()
                            .decode(String(pub.bytes).substringBefore(" "))
                            .size,
                    )
                }
                out.frame("CNXN", 0x1000000, 4096)
                val open = input.receive()
                assertEquals("shell:getprop ro.product.model\u0000", String(open.bytes))
                out.frame("OKAY", 22, open.a)
                out.frame("WRTE", 22, open.a, "TCL\r\n".toByteArray())
                assertEquals("OKAY", input.receive().type)
                out.frame("CLSE", 22, open.a)
                assertEquals("CLSE", input.receive().type)
            }) { adb, address ->
                adb.connect(address, key) { prompted = true }
                assertEquals(attempt == 0, prompted)
                assertEquals("TCL", adb.run("getprop ro.product.model"))
            }
        }
    }

    @Test
    fun sequentialShellReplies() {
        server({ input, out ->
            out.frame("CNXN", 0x1000000, 4096)
            repeat(2) { i ->
                val open = input.receive()
                val peer = 50 + i
                out.frame("OKAY", peer, open.a)
                out.frame("WRTE", peer, open.a, "TCL\n".toByteArray())
                out.frame("CLSE", peer, open.a)
                assertEquals("OKAY", input.receive().type)
                if (i == 0) out.frame("CLSE", peer, open.a)
                assertEquals("CLSE", input.receive().type)
            }
        }) { adb, address ->
            adb.connect(address, key) {}
            repeat(2) { assertEquals("TCL", adb.run("getprop ro.product.model")) }
        }
    }

    @Test
    fun repeatedClosesAfterMultiPacketPackageList() {
        // Replay the Fire TV stream IDs and payload lengths with synthetic data.
        val commands = listOf(
            "settings get secure android_id",
            "getprop ro.serialno",
            "getprop ro.product.model",
            "pm list packages com.amazon",
            "getprop ro.product.model",
        )
        val sizes = listOf(listOf(17), listOf(17), listOf(11), listOf(4096, 3339), listOf(11))
        server({ input, out ->
            out.frame("CNXN", 0x1000001, 4096)
            for ((index, parts) in sizes.withIndex()) {
                val id = index + 1
                val peer = 53 + index
                val open = input.receive()
                assertEquals("OPEN", open.type)
                assertEquals(id, open.a)
                if (id > 1) {
                    repeat(sizes[index - 1].size) { out.frame("CLSE", peer - 1, id - 1) }
                }
                out.frame("OKAY", peer, id)
                for (size in parts) {
                    out.frame("WRTE", peer, id, ByteArray(size) { ('A' + index).code.toByte() })
                    assertEquals("OKAY", input.receive().type)
                }
                out.frame("CLSE", peer, id)
                assertEquals("CLSE", input.receive().type)
            }
        }) { adb, address ->
            adb.connect(address, key) {}
            for ((index, command) in commands.withIndex()) {
                assertEquals(('A' + index).toString().repeat(sizes[index].sum()), adb.run(command))
            }
        }
    }

    @Test
    fun unrelatedStreamIsStillRejected() {
        server({ input, out ->
            out.frame("CNXN", 0x1000000, 4096)
            val first = input.receive().a
            out.frame("OKAY", 51, first)
            out.frame("CLSE", 51, first)
            assertEquals("CLSE", input.receive().type)
            assertEquals("OPEN", input.receive().type)
            out.frame("CLSE", 52, first)
        }) { adb, address ->
            adb.connect(address, key) {}
            adb.run("getprop ro.product.model")
            assertThrows(ProtocolError::class.java) { adb.run("getprop ro.product.model") }
        }
    }

    @Test
    fun traceExplainsWrongPeerWithoutExposingPayloads() {
        server({ input, out ->
            out.frame("AUTH", 1, 0, "SensitiveToken123456".toByteArray())
            assertEquals(2, input.receive().a)
            out.frame("CNXN", 0x1000000, 4096, "secret-tv-banner".toByteArray())
            val id = input.receive().a
            out.frame("OKAY", 41, id)
            out.frame("WRTE", 41, id, "secret output".toByteArray())
            assertEquals("OKAY", input.receive().type)
            out.frame("CLSE", 0, id)
        }) { adb, address ->
            adb.connect(address, key) {}
            val problem =
                assertThrows(ProtocolError::class.java) {
                    adb.run("am start -d https://private.example/?secret=123")
                }
            val report = adb.trace.failure(problem, 36)
            assertTrue(report.contains("TX AUTH a=2 b=0 len=256"))
            assertTrue(report.contains("stream=1 op=launch"))
            assertTrue(report.contains("RX CLSE a=0 b=1 len=0"))
            assertTrue(report.contains("FAIL WRONG_PEER expectedA=41 stream=1"))
            for (value in listOf("SensitiveToken", "secret", "example", "am start", "127.0.0.1")) {
                assertFalse(report.contains(value))
            }
        }
    }

    @Test
    fun traceExplainsInvalidHandshakeChecksum() {
        server({ _, out ->
            val packet =
                ByteArrayOutputStream()
                    .apply { frame("AUTH", 1, 0, ByteArray(20) { 1 }) }
                    .toByteArray()
            packet[16] = 0
            out.write(packet)
        }) { adb, address ->
            val problem = assertThrows(ProtocolError::class.java) { adb.connect(address, key) {} }
            val report = adb.trace.failure(problem, 36)
            assertTrue(report.contains("RX AUTH a=1 b=0 len=20"))
            assertTrue(report.contains("FAIL CHECKSUM_ZERO"))
        }
    }

    @Test
    fun boundedTraceKeepsHandshakeAndFailure() {
        val trace = AdbTrace()
        trace.event("connection-start")
        repeat(500) { trace.event("frame=$it") }
        val report = trace.failure(SocketTimeoutException("private-address"), 35)
        assertTrue(report.contains("connection-start"))
        assertTrue(report.contains("events omitted"))
        assertTrue(report.contains("frame=499"))
        assertTrue(report.contains("FAIL SocketTimeoutException"))
        assertFalse(report.contains("private-address"))
        assertTrue(report.lines().size <= 100)
    }

    @Test
    fun rejection() {
        server({ input, out ->
            repeat(2) {
                out.frame("AUTH", 1, 0, ByteArray(20))
                input.receive()
            }
        }) { adb, address ->
            assertThrows(Rejected::class.java) { adb.connect(address, key) {} }
        }
    }

    @Test
    fun timeoutAction() {
        assertEquals(R.string.timeout, errorMessage(SocketTimeoutException()))
    }
}
