package com.limelight;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.*;
import android.system.OsConstants;
import android.util.Log;
import android.widget.Toast;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager;
import java.io.*;
import java.lang.ref.WeakReference;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** One private EasyTier peer, one app, one IPv4 destination. No default route or DNS override. */
public final class OrbitVpnService extends VpnService {
    public static final String HOST = OrbitDirect.HOST;
    private static final String CHANNEL = "direct";
    private static final String DISCONNECT = "io.kanzei.orbit.DISCONNECT";
    private static final int NOTIFICATION_ID = 105;
    private static final long STATUS_PERIOD_MS = 5000;
    private static final String UNKNOWN_TRANSPORT = "网络类型未知";
    private static WeakReference<OrbitVpnService> instance = new WeakReference<>(null);
    private static volatile String active;
    private static volatile boolean reachable;
    private static volatile String verifiedHost;
    private static volatile boolean failed;
    private ParcelFileDescriptor tunnel;
    private static native boolean openNetwork(String secret, int suffix, int fd, int mtu, String discoveryPeer);
    private static native void stopNetwork();
    private static native boolean networkRunning();
    private static native int networkStage();
    private static native long[] networkReport();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable refresh = this::sample;
    private Consumer<String> statusListener;
    private int pathGeneration, activeMtu, suffix;
    private String activeEndpoint, boundTransport;
    private long handoverUntil;
    private long gameStoppedAt = -1;
    private Network network;
    private String transport = "网络待确认", previousNotice;
    private boolean monitoring;

    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("orbit_direct", MODE_PRIVATE);
    }
    static int mtu(Context c) { return settings(c).getInt("mtu", 1380); }
    static void setMtu(Context c, int mtu) {
        if (mtu != 1320 && mtu != 1360 && mtu != 1380) throw new IllegalArgumentException("Invalid MTU");
        settings(c).edit().putInt("mtu", mtu).apply();
    }
    static int idleMinutes(Context c) { return settings(c).getInt("idle_minutes", 0); }
    static void setIdleMinutes(Context c, int minutes) {
        if (minutes < 0) throw new IllegalArgumentException("Invalid idle duration");
        settings(c).edit().putInt("idle_minutes", minutes).apply();
    }
    static String customPeer(Context c) { return settings(c).getString("peer", ""); }
    static void setCustomPeer(Context c, String endpoint) {
        String normalized = OrbitEndpoint.parse(endpoint);
        if (normalized == null) throw new IllegalArgumentException("Invalid discovery endpoint");
        settings(c).edit().putString("peer", normalized).apply();
    }

    // Called by the settings dialog on the main thread. Never reuse a report
    // from a previous VPN session or from the other side of a network change.
    static Runnable observeStatus(Consumer<String> onMain) {
        OrbitVpnService service = instance.get();
        if (service == null || active == null) {
            onMain.accept("未启动直连");
            return () -> {};
        }
        service.statusListener = onMain;
        service.scheduleRefresh(0);
        return () -> {
            if (service.statusListener == onMain) service.statusListener = null;
        };
    }

    // Keep these in sync with Stage in network/src/lib.rs. Only poll from a worker.
    static final int FAILED = -1, STARTING = 0, DISCOVERING = 1, WAITING_FOR_HOST = 2,
            PUNCHING = 3, DIRECT = 4;
    static int stageFor(String key) {
        // startForegroundService is asynchronous. Do not call JNI before the library loads.
        if (!key.equals(active)) return failed ? FAILED : STARTING;
        return networkStage();
    }

    static boolean activeFor(String key) { return key.equals(active) && networkRunning(); }
    static String currentNetwork() { return active; }
    static String localAddressFor(String key) {
        OrbitVpnService service = instance.get();
        return service != null && key != null && activeFor(key) ? "10.126.126." + service.suffix : null;
    }
    public static boolean isStarted() { return active != null && networkRunning(); }
    public static boolean isDirectReady() { return reachable && isStarted(); }
    public static boolean isDirectReadyFor(String uuid) {
        return uuid != null && uuid.equals(verifiedHost) && isDirectReady();
    }

    // Called on the main thread after the tunnel and the Apollo endpoint both responded.
    static boolean markReachable(Context context, String key) {
        if (!activeFor(key)) return false;
        // A TCP response permits the identity check only. Never persist the QR
        // secret or associate this route with a computer until TLS verifies it.
        reachable = true;
        OrbitVpnService service = instance.get();
        if (service != null) {
            service.pathGeneration++;
            service.monitoring = true;
            service.boundTransport = service.transport;
            service.scheduleRefresh(0);
        }
        return true;
    }

    // Only called with a pinned HTTPS response after checking the expected host ID.
    static boolean saveVerified(Context context, String key, ComputerDetails details) {
        if (!reachable || key == null || !activeFor(key) || details == null || details.serverCert == null ||
                details.pairState != PairingManager.PairState.PAIRED || details.activeAddress == null ||
                !HOST.equals(details.activeAddress.address)) return false;
        try {
            if (!OrbitDirectProfiles.get(context).bind(details.uuid, key)) return false;
        } catch (IOException error) {
            Toast.makeText(context, "本次已连通，未能保存这台电脑的直连网络", Toast.LENGTH_LONG).show();
        }
        verifiedHost = details.uuid;
        return true;
    }

    public static boolean hasProfile(Context c, String uuid) { return saved(c, uuid) != null; }
    static String saved(Context c, String uuid) { return OrbitDirectProfiles.get(c).keyFor(uuid); }

    static void forget(Context c, String uuid) {
        if (uuid == null) return;
        String key = saved(c, uuid);
        if (uuid.equals(verifiedHost) || (key != null && activeFor(key))) disconnect(c);
        try {
            OrbitDirectProfiles.get(c).remove(uuid);
        } catch (IOException error) {
            Toast.makeText(c, "无法删除这台电脑的直连配置", Toast.LENGTH_LONG).show();
        }
    }

    static void forget(Context c) {
        disconnect(c);
        if (!OrbitDirectProfiles.get(c).clear())
            Toast.makeText(c, "无法删除本机直连配置", Toast.LENGTH_LONG).show();
    }

    static void disconnect(Context context) {
        verifiedHost = null;
        reachable = false;
        context.startService(new Intent(context, OrbitVpnService.class).setAction(DISCONNECT));
    }

    static void connect(Context context, String key) {
        // Clear a previous failure before the first probe, not just once the service starts.
        failed = false;
        Intent start = new Intent(context, OrbitVpnService.class).putExtra("network", key);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(start);
        else context.startService(start);
    }

    private void shutdown() {
        release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onRevoke() {
        main.post(this::shutdown);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = new WeakReference<>(this);
        getApplication().registerActivityLifecycleCallbacks(games);
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(paths);
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"异地直连",NotificationManager.IMPORTANCE_LOW));
    }

    private Notification notification(String message) {
        Notification.Builder note = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        PendingIntent launch = PendingIntent.getActivity(this,0,new Intent(this,PcView.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, OrbitVpnService.class)
                .setAction(DISCONNECT), PendingIntent.FLAG_IMMUTABLE);
        return note.setContentTitle("Orbit · 异地直连").setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "断开", stop).build())
            .setOnlyAlertOnce(true).setContentIntent(launch).setOngoing(true).build();
    }

    private void publish(String message) {
        if (statusListener != null) statusListener.accept(message);
        if (message.equals(previousNotice)) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        previousNotice = message;
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(message));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || DISCONNECT.equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }
        String key = intent.getStringExtra("network");
        if (!OrbitDirectProfiles.valid(key)) {
            shutdown();
            return START_NOT_STICKY;
        }
        failed = false;
        if (activeFor(key)) return START_NOT_STICKY;
        startForeground(NOTIFICATION_ID, notification("正在建立直连 · 仅路由 Orbit 到所选电脑的流量"));
        release();
        try {
            System.loadLibrary("orbit_net");
            suffix = 2 + new SecureRandom().nextInt(253);
            activeMtu = mtu(this);
            activeEndpoint = customPeer(this);
            establish(key);
        } catch (IOException | PackageManager.NameNotFoundException | SecurityException |
                 IllegalStateException | UnsatisfiedLinkError error) {
            Log.e("Orbit", "Cannot establish private VPN", error);
            failed = true;
            shutdown();
        }
        return START_NOT_STICKY;
    }

    // A new Android interface hands traffic to a fresh descriptor. The old
    // EasyTier runtime can drain its duplicate without reading the new TUN.
    private void establish(String key) throws IOException, PackageManager.NameNotFoundException {
        Builder builder = new Builder().setSession("Orbit").setMtu(activeMtu)
            .addAddress("10.126.126." + suffix, 32).addRoute(OrbitDirect.HOST, 32)
            // Let the EasyTier transport use native IPv6 without routing IPv6 into the tunnel.
            .allowFamily(OsConstants.AF_INET6)
            .addAllowedApplication(getPackageName());
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false);
        ParcelFileDescriptor next = builder.establish();
        if (next == null) throw new IOException("VPN permission revoked");
        ParcelFileDescriptor old = tunnel;
        tunnel = next;
        if (old != null) {
            stopNetwork();
            old.close();
        }
        if (!openNetwork(key, suffix, next.getFd(), activeMtu, activeEndpoint))
            throw new IOException("Unable to start EasyTier");
        active = key;
    }

    private final Application.ActivityLifecycleCallbacks games = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityStarted(Activity activity) {
            if (activity instanceof Game) gameStoppedAt = -1;
        }
        @Override public void onActivityStopped(Activity activity) {
            if (activity instanceof Game && !activity.isChangingConfigurations())
                gameStoppedAt = SystemClock.elapsedRealtime();
        }
        @Override public void onActivityCreated(Activity a, Bundle state) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
        @Override public void onActivityDestroyed(Activity a) {}
    };

    // The default VPN follows the system's underlying network. Its own network
    // ID can stay unchanged when Android moves it from Wi-Fi to cellular.
    private final ConnectivityManager.NetworkCallback paths = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network path, NetworkCapabilities caps) {
            String kind = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                    : caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "移动网络"
                    : caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "有线网络" : UNKNOWN_TRANSPORT;
            main.post(() -> {
                if (!path.equals(network) || !kind.equals(transport)) pathChanged(path, kind);
            });
        }
        @Override public void onLost(Network path) {
            main.post(() -> { if (path.equals(network)) pathChanged(null, "网络已断开"); });
        }
    };

    private void pathChanged(Network path, String kind) {
        network = path;
        transport = kind;
        pathGeneration++;
        if (!monitoring) return;
        reachable = false;
        publish(path == null ? kind : kind + " · 正在核对直连");
        scheduleRefresh(0);
    }

    private void scheduleRefresh(long delayMs) {
        main.removeCallbacks(refresh);
        main.postDelayed(refresh, delayMs);
    }

    private void migrate(String key) {
        pathGeneration++;
        boundTransport = transport;
        handoverUntil = SystemClock.elapsedRealtime() + OrbitDirect.CONNECT_WINDOW_MS;
        publish(transport + " · 正在切换直连网络");
        try {
            establish(key);
            scheduleRefresh(OrbitDirect.STATUS_INTERVAL_MS);
        } catch (IOException | PackageManager.NameNotFoundException | SecurityException | IllegalStateException error) {
            Log.e("Orbit", "Cannot switch private VPN path", error);
            failed = true;
            shutdown();
        }
    }

    private void sample() {
        if (OrbitLink.idleExpired(gameStoppedAt, idleMinutes(this), SystemClock.elapsedRealtime())) {
            shutdown();
            return;
        }
        int generation = pathGeneration;
        String key = active;
        boolean verified = reachable;
        boolean repair = monitoring && network != null;
        worker.execute(() -> {
            long[] report = networkReport();
            boolean direct = report != null && report[0] == DIRECT;
            // Do not tear down a healthy tunnel. If a path changed or a route
            // was lost, signal demand to lazy P2P and verify the Apollo endpoint.
            boolean needsProbe = !verified || !direct;
            boolean canProbe = repair && report != null && (direct || report[0] == PUNCHING);
            boolean ready = !needsProbe || (canProbe && key.equals(active) && OrbitDirect.probeHost(key));
            long[] current = ready && needsProbe ? networkReport() : report;
            main.post(() -> {
                if (generation != pathGeneration) return;
                if (monitoring) reachable = ready && current != null && current[0] == DIRECT;
                // Android may leave a direct route pointing at stale sockets
                // for tens of seconds. Rebind once per failed transport change.
                if (repair && !UNKNOWN_TRANSPORT.equals(transport)) {
                    if (!reachable && !transport.equals(boundTransport)) {
                        migrate(key);
                        return;
                    }
                    if (reachable) {
                        boundTransport = transport;
                        handoverUntil = 0;
                    }
                }
                String summary = OrbitLink.describe(current, reachable)
                        + "\n" + transport + " · MTU " + activeMtu;
                publish(summary);
                if (monitoring) scheduleRefresh(SystemClock.elapsedRealtime() < handoverUntil
                        ? OrbitDirect.STATUS_INTERVAL_MS : STATUS_PERIOD_MS);
            });
        });
    }

    private void release() {
        if (statusListener != null) {
            statusListener.accept("直连已断开");
            statusListener = null;
        }
        pathGeneration++;
        main.removeCallbacks(refresh);
        monitoring = false;
        handoverUntil = 0;
        boundTransport = null;
        gameStoppedAt = -1;
        previousNotice = null;
        reachable = false;
        verifiedHost = null;
        if (active != null) {
            active = null;
            stopNetwork();
        }
        if (tunnel != null) {
            try { tunnel.close(); } catch (IOException e) { Log.w("Orbit","Cannot close TUN",e); }
            tunnel = null;
        }
    }
    @Override public void onDestroy() {
        release();
        instance.clear();
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(paths);
        getApplication().unregisterActivityLifecycleCallbacks(games);
        worker.shutdownNow();
        super.onDestroy();
    }
}


