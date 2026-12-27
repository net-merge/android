package org.netmerge.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * Captures all traffic with a TUN and hands it to the Go engine, which re-dials every flow over
 * Wi-Fi, mobile data or Ethernet. The app itself is excluded from the VPN, so the engine's own
 * sockets (pinned to a specific network) leave the phone directly.
 */
class MergeVpnService : VpnService() {

    companion object {
        const val ACTION_START = "org.netmerge.android.START"
        const val ACTION_STOP = "org.netmerge.android.STOP"
        const val ACTION_BOOT = "org.netmerge.android.BOOT"
        private const val TAG = "NetMerge"
        private const val CHANNEL = "status"
        private const val NOTIF_ID = 1
        private const val MTU = 9000
        private const val PROXY_PORT = 8282

        /** How long to wait for the first network before bringing the VPN up anyway. */
        private const val NETWORK_WAIT_MS = 3000L

        val running: Boolean get() = Engine.running

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, MergeVpnService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, MergeVpnService::class.java).setAction(ACTION_STOP))
        }
    }

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }

    /**
     * Tells the engine which app owns a connection, so one app's connections are spread over the
     * networks together (a store opens only two or three downloads; placed one by one they
     * often all land on the same network). -1 means unknown, and the engine then groups by server.
     */
    private val ownerResolver = object : netmerge.OwnerResolver {
        override fun ownerUid(proto: Long, srcIP: String, srcPort: Long, dstIP: String, dstPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
            return try {
                connectivity.getConnectionOwnerUid(
                    proto.toInt(),
                    InetSocketAddress(InetAddress.getByName(srcIP), srcPort.toInt()),
                    InetSocketAddress(InetAddress.getByName(dstIP), dstPort.toInt()),
                ).toLong()
            } catch (e: Exception) {
                -1
            }
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var tracker: NetworkTracker? = null
    private var ticks = 0
    /** The laptop proxy's "address:port" while USB tethering is on, else "". */
    private var proxy = ""
    private val main = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            Engine.sample()
            updateProxy()
            if (ticks++ % 2 == 0) updateNotification()
            val phase = Engine.phase.value
            when (netmerge.Netmerge.autoTick(phase == Engine.Phase.ON).toInt()) {
                1 -> if (phase == Engine.Phase.ON) pauseCapture()
                2 -> if (phase == Engine.Phase.PAUSED) resumeCapture()
            }
            main.postDelayed(this, 1000)
        }
    }
    private val establishAnyway = Runnable { establish() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            runCatching { netmerge.Netmerge.autoUserSet(false) }
            shutdown()
            return START_NOT_STICKY
        }
        // ACTION_START, or the system starting us for always-on VPN (action android.net.VpnService).
        goForeground()
        if (Engine.phase.value == Engine.Phase.OFF) begin(intent?.action == ACTION_BOOT)
        return START_STICKY
    }

    /**
     * Runs the proxy while the service is up and USB tethering is on, also while merging has
     * paused itself, so the laptop keeps its internet. It listens on the tethering address only.
     */
    private fun updateProxy() {
        val up = Engine.phase.value == Engine.Phase.ON || Engine.phase.value == Engine.Phase.PAUSED
        val ip = if (up) usbTetherAddress() else null
        val addr = if (ip == null) "" else "$ip:$PROXY_PORT"
        proxy = runCatching { netmerge.Netmerge.setProxy(addr); addr }
            .onFailure { Log.w(TAG, "proxy not started", it) }
            .getOrDefault("")
    }

    private fun usbTetherAddress(): String? = runCatching {
        // A USB Ethernet adapter can be called usb0 too, but it is a network the phone uses,
        // while a tethering interface is not one. Android 15+ lists the tethering link too, as a
        // local network, so only networks that offer internet count.
        @Suppress("DEPRECATION")
        val uplinks = connectivity.allNetworks
            .filter { connectivity.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }
            .mapNotNull { connectivity.getLinkProperties(it)?.interfaceName }.toSet()
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { n -> n.isUp && n.name !in uplinks && listOf("rndis", "usb", "ncm").any { n.name.startsWith(it) } }
            .flatMap { it.inetAddresses.asSequence() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    /**
     * Starts tracking networks first and brings the TUN up once at least one is known. Bringing
     * it up with no networks makes every app's first connections fail (and Android briefly marks
     * the VPN as having no internet), which is what made merging sometimes not work right after
     * switching it on.
     */
    private fun begin(fromBoot: Boolean) {
        Engine.setPhase(Engine.Phase.STARTING)
        Engine.loadSettings(this)
        requestTileUpdate()
        netmerge.Netmerge.startMonitor()
        main.removeCallbacks(refresh)
        main.post(refresh)
        // At boot, with pausing by itself on, merging waits until two networks work, like the PC
        // version at sign-in. A tap (or the system's always-on VPN) starts it right away.
        val wait = fromBoot && Engine.autoPause.value
        if (fromBoot) netmerge.Netmerge.autoStart() else netmerge.Netmerge.autoUserSet(true)
        val t = NetworkTracker(this) { nets -> main.post { onNetworks(nets) } }
        tracker = t
        t.start()
        if (wait) {
            Engine.setPhase(Engine.Phase.PAUSED)
            updateNotification()
            requestTileUpdate()
        } else {
            main.postDelayed(establishAnyway, NETWORK_WAIT_MS)
        }
    }

    /** The TUN's settings. [discovery]: leave multicast and broadcast to the networks (Android 13+). */
    private fun builder(nets: List<NetworkTracker.Tracked>, discovery: Boolean): Builder {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(MTU)
            .addAddress("198.18.0.1", 24)
            .addRoute("0.0.0.0", 0)
            // DNS goes into the TUN like everything else and is balanced over all networks.
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .addDisallowedApplication(packageName)
            // No allowBypass(): with it, apps that pick a network themselves (speed tests) went
            // around the TUN and used only that one (#8, #10). Devices on a network's own subnet
            // are still reached through it, because the engine sends those flows there directly.
            .setConfigureIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        // Device discovery (mDNS, SSDP, broadcasts) has to reach the Wi-Fi itself; the engine relays
        // only unicast. ponytail: Android 13+ only; before it, the routes would have to be split by hand.
        if (discovery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching {
            builder.excludeRoute(IpPrefix(InetAddress.getByName("224.0.0.0"), 4))
            builder.excludeRoute(IpPrefix(InetAddress.getByName("255.255.255.255"), 32))
        }.onFailure { Log.w(TAG, "discovery not excluded", it) }
        if (nets.isNotEmpty()) builder.setUnderlyingNetworks(nets.map { it.network }.toTypedArray())
        // IPv6: a ULA so apps still prefer IPv4 on dual-stack sites (see upstream tun.go).
        runCatching {
            builder.addAddress("fd6e:6d65:7267::1", 64)
            builder.addRoute("::", 0)
            builder.addDnsServer("2606:4700:4700::1111")
            if (discovery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                builder.excludeRoute(IpPrefix(InetAddress.getByName("ff00::"), 8))
            }
        }.onFailure { Log.w(TAG, "IPv6 not captured", it) }
        return builder
    }

    private fun establish() {
        main.removeCallbacks(establishAnyway)
        if (Engine.phase.value != Engine.Phase.STARTING || tun != null) return
        val nets = tracker?.current().orEmpty()

        // Some ROMs reject the routes left out for device discovery (HyperOS 3 on Android 16, #9):
        // establish then throws, and the switch used to drop back to off without a word. Try once
        // without them before giving up, and say why if that fails too.
        var failure: Exception? = null
        fun attempt(discovery: Boolean): ParcelFileDescriptor? = try {
            builder(nets, discovery).establish()
        } catch (e: Exception) {
            Log.e(TAG, "establish failed (discovery routes: $discovery)", e)
            failure = e
            null
        }
        val pfd = attempt(true) ?: if (failure != null) attempt(false) else null
        if (pfd == null) {
            // Without an exception: not prepared (permission revoked) or another VPN took over.
            fail(failure?.message ?: getString(R.string.err_vpn_refused))
            return
        }
        tun = pfd
        pushNetworks(nets)
        try {
            // The engine owns the descriptor from here and closes it in stop().
            netmerge.Netmerge.setOwnerResolver(ownerResolver)
            netmerge.Netmerge.start(pfd.detachFd().toLong(), MTU.toLong())
        } catch (e: Exception) {
            Log.e(TAG, "engine start failed", e)
            fail(e.message ?: e.toString())
            return
        }
        Engine.setPhase(Engine.Phase.ON)
        requestTileUpdate()
    }

    /** Stops capturing but keeps watching the networks. Traffic goes back to the system's own path. */
    private fun pauseCapture() {
        netmerge.Netmerge.pause()
        runCatching { tun?.close() }
        tun = null
        Engine.setPhase(Engine.Phase.PAUSED)
        updateNotification()
        requestTileUpdate()
    }

    private fun resumeCapture() {
        Engine.setPhase(Engine.Phase.STARTING)
        establish()
    }

    private fun onNetworks(nets: List<NetworkTracker.Tracked>) {
        when (Engine.phase.value) {
            Engine.Phase.OFF -> return
            Engine.Phase.STARTING -> {
                pushNetworks(nets)
                if (nets.isNotEmpty()) establish()
            }
            Engine.Phase.ON, Engine.Phase.PAUSED -> {
                pushNetworks(nets)
                updateNotification()
            }
        }
    }

    private fun pushNetworks(nets: List<NetworkTracker.Tracked>) {
        val arr = JSONArray()
        for (n in nets) {
            arr.put(
                JSONObject()
                    .put("name", n.name)
                    .put("handle", n.network.networkHandle.toString())
                    .put("v4", n.v4)
                    .put("v6", n.v6)
                    .put("downKbps", n.downKbps)
                    .put("subnets", JSONArray(n.subnets)),
            )
        }
        runCatching { netmerge.Netmerge.setNetworks(arr.toString()) }
            .onFailure { Log.e(TAG, "setNetworks", it) }
        // Tells the system which networks we really use (metering, status bar icons). An empty
        // array would mean "no connectivity"; null means "follow the default network".
        if (tun != null) {
            setUnderlyingNetworks(if (nets.isEmpty()) null else nets.map { it.network }.toTypedArray())
        }
    }

    /** Turns off and says why, so a failed start is not just the switch flipping back. */
    private fun fail(reason: String) {
        Toast.makeText(this, getString(R.string.err_start, reason), Toast.LENGTH_LONG).show()
        shutdown()
    }

    private fun shutdown() {
        main.removeCallbacks(refresh)
        main.removeCallbacks(establishAnyway)
        runCatching { netmerge.Netmerge.setProxy("") }
        proxy = ""
        if (Engine.phase.value != Engine.Phase.OFF) netmerge.Netmerge.stop()
        runCatching { netmerge.Netmerge.setOwnerResolver(null) }
        Engine.setPhase(Engine.Phase.OFF)
        tracker?.stop()
        tracker = null
        runCatching { tun?.close() }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        requestTileUpdate()
    }

    override fun onRevoke() {
        // Another VPN started or the user turned us off in Settings.
        shutdown()
    }

    override fun onDestroy() {
        if (Engine.phase.value != Engine.Phase.OFF) shutdown()
        super.onDestroy()
    }

    private fun requestTileUpdate() {
        TileService.requestListeningState(this, ComponentName(this, MergeTileService::class.java))
    }

    // --- notification ---

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val n = buildNotification(getString(R.string.notif_waiting))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // systemExempted covers active VPN apps; fall back to specialUse if the system disagrees.
            try {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } catch (e: SecurityException) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun buildNotification(text: String, title: String = getString(R.string.notif_title)): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MergeVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_merge)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Engine.phase.value == Engine.Phase.PAUSED) {
            nm.notify(NOTIF_ID, buildNotification(getString(R.string.notif_paused), getString(R.string.notif_paused_title)))
            return
        }
        if (Engine.phase.value != Engine.Phase.ON) return
        val stats = Engine.stats.value
        val text = if (stats.isEmpty()) getString(R.string.notif_waiting)
        else stats.joinToString("\n") { "${it.name}: ${Stats.rate(it.rateIn + it.rateOut)} · ${it.status}" }
        val laptop = if (proxy.isEmpty()) "" else "\n" + getString(R.string.notif_proxy, proxy)
        nm.notify(NOTIF_ID, buildNotification(text + laptop))
    }
}
