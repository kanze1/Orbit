package com.limelight;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.UnknownHostException;

import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.limelight.binding.PlatformBinding;
import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.computers.ComputerManagerListener;
import com.limelight.computers.ComputerManagerService;
import com.limelight.grid.PcGridAdapter;
import com.limelight.grid.assets.DiskAssetLoader;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.http.PairingManager.PairState;
import com.limelight.preferences.AddComputerManually;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.OrbitQuickSettings;
import com.limelight.preferences.OrbitQuality;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.profiles.ProfilesManager;
import com.limelight.ui.AdapterFragment;
import com.limelight.ui.AdapterFragmentCallbacks;
import com.limelight.utils.Dialog;
import com.limelight.utils.HelpLauncher;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.UiHelper;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.widget.TextView;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.ContextMenu;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.View.OnClickListener;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.AdapterView.OnItemClickListener;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.Toast;
import android.widget.AdapterView.AdapterContextMenuInfo;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import org.xmlpull.v1.XmlPullParserException;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class PcView extends AppCompatActivity implements AdapterFragmentCallbacks {
    private RelativeLayout noPcFoundLayout;
    private PcGridAdapter pcGridAdapter;
    private ShortcutHelper shortcutHelper;
    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private boolean freezeUpdates, runningPolling, inForeground, completeOnCreateCalled;
    private boolean connecting;
    private final ActivityResultLauncher<Intent> scan = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                OrbitInvite invite = OrbitInvite.parse(result.getData().getStringExtra(OrbitScanActivity.INVITE));
                if (invite != null) confirmInvite(invite);
            });
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    ((ComputerManagerService.ComputerManagerBinder)binder);

            // Wait in a separate thread to avoid stalling the UI
            new Thread() {
                @Override
                public void run() {
                    // Wait for the binder to be ready
                    localBinder.waitForReady();

                    // Now make the binder visible
                    managerBinder = localBinder;

                    // Start updates
                    startComputerUpdates();

                    // Force a keypair to be generated early to avoid discovery delays
                    new AndroidCryptoProvider(PcView.this).getClientCertificate();
                }
            }.start();
        }

        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Only reinitialize views if completeOnCreate() was called
        // before this callback. If it was not, completeOnCreate() will
        // handle initializing views with the config change accounted for.
        // This is not prone to races because both callbacks are invoked
        // in the main thread.
        if (completeOnCreateCalled) {
            // Reinitialize views just in case orientation changed
            initializeViews();
        }

        refreshProfileButton();
    }

    private final static int PAIR_ID = 2;
    private final static int UNPAIR_ID = 3;
    private final static int POWER_ID = 4;
    private final static int DELETE_ID = 5;
    private final static int RESUME_ID = 6;
    private final static int QUIT_ID = 7;
    private final static int VIEW_DETAILS_ID = 8;
    private final static int FULL_APP_LIST_ID = 9;
    private final static int TEST_NETWORK_ID = 10;
    private final static int GAMESTREAM_EOL_ID = 11;
    private final static int OPEN_MANAGEMENT_PAGE_ID = 20;
    private final static int PAIR_ID_OTP = 21;

    private void initializeViews() {
        setContentView(R.layout.activity_pc_view);

        // Use the default fitted window. The streaming UI's immersive navigation flags
        // would overlap the bottom actions on Android tablets with a persistent taskbar.
        UiHelper.notifyStreamEnded(this);

        // Allow floating expanded PiP overlays while browsing PCs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setShouldDockBigOverlays(false);
        }

        // Set default preferences if we've never been run
        PreferenceManager.setDefaultValues(this, R.xml.preferences, false);

        // Set the correct layout for the PC grid
        pcGridAdapter.updateLayoutWithPreferences(this, PreferenceConfiguration.readPreferences(this));

        // Setup the list view
        ImageButton settingsButton = findViewById(R.id.settingsButton);
        View addComputerButton = findViewById(R.id.manuallyAddPc);
        ImageButton helpButton = findViewById(R.id.helpButton);
        ExtendedFloatingActionButton profilesButton = findViewById(R.id.profilesButton);

        findViewById(R.id.orbit_scan).setOnClickListener(v ->
                scan.launch(new Intent(this, OrbitScanActivity.class)));
        findViewById(R.id.orbit_direct).setOnClickListener(v -> OrbitDirect.manage(this, (uuid, key) -> onDirectReady(uuid, key, false)));
        OnClickListener openSettings = v ->
                OrbitQuickSettings.show(this, previewHost(), this::updateDisplaySummary);
        findViewById(R.id.orbit_summary).setOnClickListener(openSettings);
        settingsButton.setOnClickListener(openSettings);
        updateDisplaySummary();
        addComputerButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(PcView.this, AddComputerManually.class);
                startActivity(i);
            }
        });
        helpButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(PcView.this)
                        .setTitle(R.string.orbit_setup)
                        .setMessage(R.string.orbit_instructions)
                        .setNeutralButton("开源许可", (dialog, which) -> OrbitNotices.show(PcView.this))
                        .setPositiveButton(android.R.string.ok, null).show();
            }
        });
        profilesButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(PcView.this, ProfilesActivity.class));
            }
        });

        // Amazon review didn't like the help button because the wiki was not entirely
        // navigable via the Fire TV remote (though the relevant parts were). Let's hide
        // it on Fire TV.
        if (getPackageManager().hasSystemFeature("amazon.hardware.fire_tv")) {
            helpButton.setVisibility(View.GONE);
        }

        getFragmentManager().beginTransaction()
            .replace(R.id.pcFragmentContainer, new AdapterFragment())
            .commitAllowingStateLoss();

        configureOrbitLayout();
        noPcFoundLayout = findViewById(R.id.no_pc_found_layout);
        if (pcGridAdapter.getCount() == 0) {
            noPcFoundLayout.setVisibility(View.VISIBLE);
        }
        else {
            noPcFoundLayout.setVisibility(View.INVISIBLE);
        }
        pcGridAdapter.notifyDataSetChanged();
        setConnecting(connecting);
    }

    // Keep the animation beside the controls on a tablet. On a narrow portrait display
    // give the controls their own row, with the illustration in the remaining space.
    private void configureOrbitLayout() {
        LinearLayout body = findViewById(R.id.orbit_body);
        LinearLayout column = findViewById(R.id.orbit_column);
        TextView title = findViewById(R.id.orbit_wordmark);
        View computers = findViewById(R.id.orbit_computers);
        View art = findViewById(R.id.orbit_art);
        float dp = getResources().getDisplayMetrics().density;
        Configuration screen = getResources().getConfiguration();
        boolean stacked = screen.screenWidthDp < 780 || screen.orientation == Configuration.ORIENTATION_PORTRAIT;
        if (stacked) {
            body.setOrientation(LinearLayout.VERTICAL);
            column.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            art.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        }
        body.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol && b - t == ob - ot) return;
            int height = b - t;
            int width = column.getWidth() - column.getPaddingStart() - column.getPaddingEnd();
            float titleSize = Math.min(width * .295f, height * .24f);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, titleSize);
            title.setVisibility(height / dp >= 345 ? View.VISIBLE : View.GONE);
            findViewById(R.id.orbit_long_press_hint).setVisibility(width / dp > 340 ? View.VISIBLE : View.GONE);
            computers.getLayoutParams().height = Math.round(Math.min(224 * dp, Math.max(86 * dp, height * .26f)));
            computers.requestLayout();
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Assume we're in the foreground when created to avoid a race
        // between binding to CMS and onResume()
        inForeground = true;

        // Create a GLSurfaceView to fetch GLRenderer unless we have
        // a cached result already.
        final GlPreferences glPrefs = GlPreferences.readPreferences(this);
        if (!glPrefs.savedFingerprint.equals(Build.FINGERPRINT) || glPrefs.glRenderer.isEmpty()) {
            GLSurfaceView surfaceView = new GLSurfaceView(this);
            surfaceView.setRenderer(new GLSurfaceView.Renderer() {
                @Override
                public void onSurfaceCreated(GL10 gl10, EGLConfig eglConfig) {
                    // Save the GLRenderer string so we don't need to do this next time
                    glPrefs.glRenderer = gl10.glGetString(GL10.GL_RENDERER);
                    glPrefs.savedFingerprint = Build.FINGERPRINT;
                    glPrefs.writePreferences();

                    LimeLog.info("Fetched GL Renderer: " + glPrefs.glRenderer);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            completeOnCreate();
                        }
                    });
                }

                @Override
                public void onSurfaceChanged(GL10 gl10, int i, int i1) {
                }

                @Override
                public void onDrawFrame(GL10 gl10) {
                }
            });
            setContentView(surfaceView);
        }
        else {
            LimeLog.info("Cached GL Renderer: " + glPrefs.glRenderer);
            completeOnCreate();
        }

    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        OrbitDirect.onResult(this, requestCode, resultCode);
    }

    // A running VPN alone does not imply that an online PC is using it.
    private String previewHost() {
        String lan = null;
        boolean direct = false;
        if (pcGridAdapter != null) {
            for (int i = 0; i < pcGridAdapter.getCount(); i++) {
                ComputerDetails pc = ((ComputerObject) pcGridAdapter.getItem(i)).details;
                if (pc.state != ComputerDetails.State.ONLINE || pc.activeAddress == null) continue;
                if (OrbitVpnService.HOST.equals(pc.activeAddress.address)) {
                    direct = OrbitVpnService.isDirectReady();
                } else {
                    lan = pc.activeAddress.address;
                }
            }
        }
        // Mixed routes have no single launch budget until a PC is chosen.
        if (direct && lan != null) return null;
        return direct ? OrbitVpnService.HOST : lan;
    }

    void refreshCards() {
        if (pcGridAdapter != null) pcGridAdapter.notifyDataSetChanged();
    }

    void updateDisplaySummary() {
        TextView summary = findViewById(R.id.orbit_summary);
        if (summary == null) return;
        OrbitQuality quality = OrbitQuality.resolve(this, previewHost());
        PreferenceConfiguration prefs = quality.config;
        String plan = (prefs.useVirtualDisplay ? "虚拟扩展屏" : "共享当前屏") + " · " + quality.label();
        summary.setText(quality.awaitingRoute() ? "串流设置　" + plan
                : getString(R.string.orbit_summary, plan, prefs.width, prefs.height, prefs.fps, quality.targetMbps()));
    }

    private void confirmInvite(OrbitInvite invite) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.orbit_pair_title)
                .setMessage(getString(invite.direct == null ? R.string.orbit_pair_local : R.string.orbit_pair_direct,
                        invite.address, invite.port))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.orbit_pair, (d, button) -> {
                    if (invite.direct == null) addScannedComputer(invite);
                    else OrbitDirect.connect(this, invite.direct, () -> addScannedComputer(invite));
                }).show();
    }

    private void setConnecting(boolean busy) {
        connecting = busy;
        findViewById(R.id.orbit_busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.orbit_scan).setEnabled(!busy);
        findViewById(R.id.orbit_direct).setEnabled(!busy);
        findViewById(R.id.orbit_summary).setEnabled(!busy);
        findViewById(R.id.settingsButton).setEnabled(!busy);
        findViewById(R.id.manuallyAddPc).setEnabled(!busy);
    }

    private void onDirectReady(String expectedId, String key, boolean openDesktop) {
        if (isDestroyed() || isFinishing() || connecting) return;
        ComputerManagerService.ComputerManagerBinder service = managerBinder;
        if (service == null) {
            Toast.makeText(this, R.string.error_manager_not_running, Toast.LENGTH_LONG).show();
            return;
        }
        setConnecting(true);
        stopComputerUpdates(false);
        new Thread(() -> {
            service.waitForPollingStopped();
            ComputerDetails linked;
            String message;
            try {
                linked = service.restorePairedDirect(expectedId);
                message = linked == null ? "尚未与这台电脑配对。请扫描电脑端的异地直连码。"
                        : "已直连 " + linked.name + "，点击电脑打开桌面。";
            } catch (IOException | XmlPullParserException error) {
                linked = null;
                message = "未能验证原电脑。请检查网络、主机服务和配对状态，已保留原记录。";
            }
            ComputerDetails result = linked == null ? null : new ComputerDetails(linked);
            String notice = message;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                setConnecting(false);
                boolean verified = managerBinder == service && result != null &&
                        OrbitVpnService.saveVerified(this, key, result);
                startComputerUpdates();
                if (inForeground && managerBinder == service) {
                    if (result != null) {
                        if (!verified) {
                            Toast.makeText(this, "直连状态已变化，请重新连接。", Toast.LENGTH_LONG).show();
                            return;
                        }
                        updateComputer(result);
                        updateDisplaySummary();
                        if (openDesktop && expectedId != null && expectedId.equals(result.uuid)) {
                            connectDesktop(result);
                            return;
                        }
                    }
                    Toast.makeText(this, notice, Toast.LENGTH_LONG).show();
                }
            });
        }, "Orbit reconnect").start();
    }

    private void addScannedComputer(OrbitInvite invite) {
        if (isDestroyed() || isFinishing() || connecting) return;
        ComputerManagerService.ComputerManagerBinder service = managerBinder;
        if (service == null) {
            Toast.makeText(this, R.string.error_manager_not_running, Toast.LENGTH_LONG).show();
            return;
        }
        setConnecting(true);
        new Thread(() -> {
            ComputerDetails details = new ComputerDetails();
            ComputerDetails.AddressTuple target = new ComputerDetails.AddressTuple(invite.address, invite.port);
            if (invite.direct != null) details.manualAddress = target;
            else details.localAddress = target;
            try {
                boolean added = service.addComputerBlocking(details);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    setConnecting(false);
                    if (added && inForeground && managerBinder == service) {
                        // Pair with the scanned endpoint, never an address reported by an untrusted host.
                        details.activeAddress = target;
                        doPair(details, invite.pin, invite.passphrase, invite.direct);
                    } else {
                        Toast.makeText(this, R.string.orbit_unreachable, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                runOnUiThread(() -> setConnecting(false));
            }
        }, "Orbit lookup").start();
    }

    // Use one pinned snapshot for the app list, the selected route and the launch.
    private void connectDesktop(ComputerDetails computer) {
        ComputerManagerService.ComputerManagerBinder service = managerBinder;
        if (connecting) return;
        if (service == null || computer.activeAddress == null || computer.serverCert == null) {
            Toast.makeText(this, "未找到已验证的配对记录，请检查电脑状态。", Toast.LENGTH_LONG).show();
            return;
        }
        ComputerDetails saved = new ComputerDetails(computer);
        boolean extended = PreferenceConfiguration.readPreferences(this).useVirtualDisplay;
        setConnecting(true);
        new Thread(() -> {
            try {
                NvHTTP http = new NvHTTP(saved.activeAddress, saved.httpsPort, service.getUniqueId(),
                        saved.serverCert, PlatformBinding.getCryptoProvider(this));
                ComputerDetails live = OrbitDesktop.verified(saved, http.getPinnedComputerDetails());
                OrbitDesktop target = OrbitDesktop.choose(live, http.getAppList(), extended);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    setConnecting(false);
                    if (!inForeground || managerBinder != service) return;
                    presentDesktop(service, live, target, extended);
                });
            } catch (IOException | XmlPullParserException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    setConnecting(false);
                    if (!inForeground) return;
                    if (e instanceof javax.net.ssl.SSLException) {
                        Toast.makeText(this, "电脑证书或配对状态已变化，已停止连接。请在电脑旁核实。", Toast.LENGTH_LONG).show();
                    } else Toast.makeText(this, R.string.orbit_desktop_error, Toast.LENGTH_LONG).show();
                });
            }
        }, "Orbit desktop").start();
    }

    private void presentDesktop(ComputerManagerService.ComputerManagerBinder service,
                                ComputerDetails live, OrbitDesktop target, boolean extended) {
        Runnable launch = () -> {
            if (isDestroyed() || isFinishing() || !inForeground || managerBinder != service) return;
            ComputerDetails current = service.getComputer(live.uuid);
            if (current == null || !live.serverCert.equals(current.serverCert) ||
                    (OrbitVpnService.HOST.equals(live.activeAddress.address) && !OrbitVpnService.isDirectReadyFor(live.uuid))) {
                Toast.makeText(this, "连接状态已变化，请重新选择电脑。", Toast.LENGTH_LONG).show();
                return;
            }
            // The dedicated application owns creation and removal. Never request
            // an unmanaged virtual output on an ordinary Desktop.
            ServerHelper.doStart(this, target.app, live, service, false);
        };
        AlertDialog.Builder prompt = new AlertDialog.Builder(this).setNegativeButton("取消", null);
        switch (target.action) {
            case START:
                launch.run();
                return;
            case CONFIRM_RESUME:
                prompt.setTitle("继续已有的桌面会话？")
                        .setMessage("电脑已有桌面会话。继续会沿用原屏幕，旧版创建的虚拟屏也会保留。若要切换，确认无人使用后长按电脑，选择「退出串流」，再重新连接。")
                        .setPositiveButton("继续会话", (d, w) -> launch.run()).show();
                return;
            case CONFLICT:
                prompt.setTitle("电脑已有其他会话")
                        .setMessage("已保留当前会话。请在原设备上结束串流，或查看应用列表。")
                        .setPositiveButton("查看应用", (d, w) -> doAppList(live, false, false)).show();
                return;
            case DRIVER:
                prompt.setTitle("虚拟显示驱动未就绪").setMessage("请在电脑端检查 Apollo 虚拟显示驱动，或在左下角画质调节中选择共享当前屏。").show();
                return;
            case MISSING:
                if (extended) {
                    prompt.setTitle("尚未启用临时虚拟桌面")
                            .setMessage("请在电脑端「管理设置 → 桌面与虚拟屏」添加临时虚拟桌面。也可以在平板左下角切回共享当前屏。").show();
                    return;
                }
                break;
            case AMBIGUOUS:
                break;
        }
        prompt.setTitle("无法确定要打开的桌面").setMessage("请检查主机上的应用名称、设备权限与桌面配置。")
                .setPositiveButton("查看应用", (d, w) -> doAppList(live, false, false)).show();
    }

    private void completeOnCreate() {
        completeOnCreateCalled = true;

        shortcutHelper = new ShortcutHelper(this);

        UiHelper.setLocale(this);
        PreferenceConfiguration.initializeOrbitDefaults(this);

        // Bind to the computer manager service
        bindService(new Intent(PcView.this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);

        pcGridAdapter = new PcGridAdapter(this, PreferenceConfiguration.readPreferences(this));

        initializeViews();
    }

    private void startComputerUpdates() {
        // Only allow polling to start if we're bound to CMS, polling is not already running,
        // and our activity is in the foreground.
        if (managerBinder != null && !runningPolling && inForeground) {
            freezeUpdates = false;
            managerBinder.startPolling(new ComputerManagerListener() {
                @Override
                public void notifyComputerUpdated(final ComputerDetails details) {
                    if (!freezeUpdates) {
                        PcView.this.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                updateComputer(details);
                            }
                        });

                        // Add a launcher shortcut for this PC (off the main thread to prevent ANRs)
                        if (details.pairState == PairState.PAIRED) {
                            shortcutHelper.createAppViewShortcutForOnlineHost(details);
                        }
                    }
                }
            });
            runningPolling = true;
        }
    }

    private void stopComputerUpdates(boolean wait) {
        if (managerBinder != null) {
            if (!runningPolling) {
                return;
            }

            freezeUpdates = true;

            managerBinder.stopPolling();

            if (wait) {
                managerBinder.waitForPollingStopped();
            }

            runningPolling = false;
        }
    }

    private void refreshProfileButton() {
        ExtendedFloatingActionButton profilesButton = findViewById(R.id.profilesButton);
        // User report Samsung and Xiaomi devices have this problem
        // Why just these two brands have the most problems?
        if (profilesButton == null) {
            return;
        }
        String activeProfileName = ProfilesManager.getInstance().getActiveName();
        if (activeProfileName.isEmpty()) {
            profilesButton.shrink();
        } else {
            profilesButton.setText(activeProfileName);
            profilesButton.extend();
        }
    }

    @Override
    public void onDestroy() {
        OrbitDirect.abandon(this);
        super.onDestroy();

        if (managerBinder != null) {
            unbindService(serviceConnection);
        }
    }

    private final ConnectivityManager.NetworkCallback qualityNetwork = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            runOnUiThread(() -> {
                if (inForeground && !isDestroyed()) updateDisplaySummary();
            });
        }
    };

    @Override
    protected void onResume() {
        super.onResume();

        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this);
        updateDisplaySummary();

        refreshProfileButton();

        inForeground = true;
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(qualityNetwork);
        startComputerUpdates();
    }

    @Override
    protected void onPause() {
        super.onPause();

        inForeground = false;
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(qualityNetwork);
        stopComputerUpdates(false);
    }

    @Override
    protected void onStop() {
        super.onStop();

        Dialog.closeDialogs();
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        stopComputerUpdates(false);

        // Call superclass
        super.onCreateContextMenu(menu, v, menuInfo);

        AdapterContextMenuInfo info = (AdapterContextMenuInfo) menuInfo;
        ComputerObject computer = (ComputerObject) pcGridAdapter.getItem(info.position);

        // Add a header with PC status details
        menu.clearHeader();
        String headerTitle = computer.details.name + " - ";
        switch (computer.details.state)
        {
            case ONLINE:
                headerTitle += getResources().getString(R.string.pcview_menu_header_online);
                break;
            case OFFLINE:
                menu.setHeaderIcon(R.drawable.ic_pc_offline);
                headerTitle += getResources().getString(R.string.pcview_menu_header_offline);
                break;
            case UNKNOWN:
                headerTitle += getResources().getString(R.string.pcview_menu_header_unknown);
                break;
        }

        menu.setHeaderTitle(headerTitle);
        menu.add(Menu.NONE, POWER_ID, 0, R.string.orbit_power);

        // Inflate the context menu
        if (computer.details.state == ComputerDetails.State.OFFLINE ||
            computer.details.state == ComputerDetails.State.UNKNOWN) {
            menu.add(Menu.NONE, GAMESTREAM_EOL_ID, 2, getResources().getString(R.string.pcview_menu_eol));
        }
        else if (computer.details.pairState != PairState.PAIRED) {
            menu.add(Menu.NONE, PAIR_ID_OTP, 1, getResources().getString(R.string.pcview_menu_pair_pc_otp));
            menu.add(Menu.NONE, PAIR_ID, 2, getResources().getString(R.string.pcview_menu_pair_pc));
            if (computer.details.nvidiaServer) {
                menu.add(Menu.NONE, GAMESTREAM_EOL_ID, 3, getResources().getString(R.string.pcview_menu_eol));
            } else {
                menu.add(Menu.NONE, OPEN_MANAGEMENT_PAGE_ID, 3, getResources().getString(R.string.pcview_menu_open_management_page));
            }
        }
        else {
            if (computer.details.runningGameId != 0) {
                menu.add(Menu.NONE, RESUME_ID, 1, getResources().getString(R.string.applist_menu_resume));
                menu.add(Menu.NONE, QUIT_ID, 2, getResources().getString(R.string.applist_menu_quit));
            }

            if (computer.details.nvidiaServer) {
                menu.add(Menu.NONE, GAMESTREAM_EOL_ID, 3, getResources().getString(R.string.pcview_menu_eol));
            } else {
                menu.add(Menu.NONE, OPEN_MANAGEMENT_PAGE_ID, 3, getResources().getString(R.string.pcview_menu_open_management_page));
            }

            menu.add(Menu.NONE, FULL_APP_LIST_ID, 4, getResources().getString(R.string.pcview_menu_app_list));
        }

        menu.add(Menu.NONE, TEST_NETWORK_ID, 5, getResources().getString(R.string.pcview_menu_test_network));
        menu.add(Menu.NONE, DELETE_ID, 6, getResources().getString(R.string.pcview_menu_delete_pc));
        menu.add(Menu.NONE, VIEW_DETAILS_ID, 7,  getResources().getString(R.string.pcview_menu_details));
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
        // For some reason, this gets called again _after_ onPause() is called on this activity.
        // startComputerUpdates() manages this and won't actual start polling until the activity
        // returns to the foreground.
        startComputerUpdates();
    }

    private void doPair(ComputerDetails computer, String otp, String passphrase) {
        doPair(computer, otp, passphrase, null);
    }

    private void doPair(ComputerDetails source, String otp, String passphrase, String directKey) {
        final ComputerDetails computer = new ComputerDetails(source);
        if (computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.pair_pc_offline), Toast.LENGTH_SHORT).show();
            return;
        }
        if (managerBinder == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
            return;
        }

        if (connecting) return;
        setConnecting(true);
        final ComputerManagerService.ComputerManagerBinder pairingService = managerBinder;
        Toast.makeText(PcView.this, getResources().getString(R.string.pairing), Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                NvHTTP httpConn;
                String message;
                boolean success = false;
                try {
                    // Stop updates and wait while pairing
                    stopComputerUpdates(true);

                    httpConn = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer),
                            computer.httpsPort, pairingService.getUniqueId(), computer.serverCert,
                            PlatformBinding.getCryptoProvider(PcView.this));
                    if (computer.serverCert != null && httpConn.getPinnedComputerDetails().pairState == PairState.PAIRED) {
                        // A second route to the same, already-paired host needs no new identity.
                        message = null;
                        success = true;
                    }
                    else {
                        String pinStr = otp;
                        if (pinStr == null) {
                            pinStr = PairingManager.generatePinString();
                        }

                        // Spin the dialog off in a thread because it blocks
                        if (passphrase == null) {
                            Dialog.displayDialog(PcView.this, getResources().getString(R.string.pair_pairing_title),
                                    getResources().getString(R.string.pair_pairing_msg)+" "+pinStr+"\n\n"+
                                            getResources().getString(R.string.pair_pairing_help), false);
                        } else {
                            Dialog.displayDialog(PcView.this, getResources().getString(R.string.pair_pairing_title),
                                    getResources().getString(R.string.pair_otp_pairing_msg)+"\n\n"+
                                            getResources().getString(R.string.pair_otp_pairing_help), false);
                        }

                        PairingManager pm = httpConn.getPairingManager();

                        PairState pairState = pm.pair(httpConn.getServerInfo(true), pinStr, passphrase);
                        if (pairState == PairState.PIN_WRONG) {
                            message = getResources().getString(R.string.pair_incorrect_pin);
                        }
                        else if (pairState == PairState.FAILED) {
                            if (computer.runningGameId != 0) {
                                message = getResources().getString(R.string.pair_pc_ingame);
                            }
                            else {
                                message = getResources().getString(R.string.pair_fail);
                            }
                        }
                        else if (pairState == PairState.ALREADY_IN_PROGRESS) {
                            message = getResources().getString(R.string.pair_already_in_progress);
                        }
                        else if (pairState == PairState.PAIRED) {
                            // Persist the server identity before launching the desktop. A fast transition
                            // into Game can stop discovery before the first post-pair poll.
                            computer.serverCert = pm.getPairedCert();
                            success = true;
                            message = null;
                        }
                        else {
                            // Should be no other values
                            message = null;
                        }
                    }
                    if (success) {
                        success = false;
                        ComputerDetails live = OrbitDesktop.verified(computer, httpConn.getPinnedComputerDetails());
                        computer.update(live);
                        success = pairingService.savePairing(computer);
                        if (!success) message = getString(R.string.orbit_pair_storage_error);
                    }
                } catch (UnknownHostException e) {
                    message = getResources().getString(R.string.error_unknown_host);
                } catch (FileNotFoundException e) {
                    message = getResources().getString(R.string.error_404);
                } catch (XmlPullParserException | IOException e) {
                    message = getString(passphrase == null ? R.string.pair_fail : R.string.orbit_otp_error);
                }

                Dialog.closeDialogs();

                final String toastMessage = message;
                final boolean toastSuccess = success;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed() || isFinishing()) return;
                        setConnecting(false);
                        if (toastMessage != null) {
                            Toast.makeText(PcView.this, toastMessage, Toast.LENGTH_LONG).show();
                        }

                        boolean paired = toastSuccess && managerBinder == pairingService;
                        boolean verified = paired && (directKey == null ||
                                OrbitVpnService.saveVerified(PcView.this, directKey, computer));
                        startComputerUpdates();
                        if (paired) {
                            if (!verified) {
                                Toast.makeText(PcView.this, "直连已切换，未保存此网络。", Toast.LENGTH_LONG).show();
                                return;
                            }
                            updateComputer(computer);
                            if (inForeground) connectDesktop(computer);
                        }
                    }
                });
            }
        }).start();
    }

    private void doOTPPair(final ComputerDetails computer) {
        Context context = PcView.this;

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(50, 40, 50, 40);

        final EditText otpInput = new EditText(context);
        otpInput.setHint("PIN");
        otpInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        otpInput.setFilters(new InputFilter[] { new InputFilter.LengthFilter(4) });

        final EditText passphraseInput = new EditText(context);
        passphraseInput.setHint(getString(R.string.pair_passphrase_hint));
        passphraseInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        layout.addView(otpInput);
        layout.addView(passphraseInput);

        AlertDialog.Builder dialogBuilder = new AlertDialog.Builder(context);
        dialogBuilder.setTitle(R.string.pcview_menu_pair_pc_otp);
        dialogBuilder.setView(layout);

        dialogBuilder.setPositiveButton(getString(R.string.proceed), null);

        dialogBuilder.setNegativeButton(getString(R.string.cancel), (dialog, which) -> dialog.dismiss());
        AlertDialog dialog = dialogBuilder.create();
        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pin = otpInput.getText().toString();
            String passphrase = passphraseInput.getText().toString();
            if (pin.length() != 4) {
                Toast.makeText(context, getString(R.string.pair_pin_length_msg), Toast.LENGTH_SHORT).show();
                return;
            }
            if (passphrase.length() < 4 ) {
                Toast.makeText(context, getString(R.string.pair_passphrase_length_msg), Toast.LENGTH_SHORT).show();
                return;
            }
            doPair(computer, pin, passphrase);
            dialog.dismiss(); // Manually dismiss the dialog if the input is valid
        });
    }

    private final RestartApproval restartApproval = new RestartApproval(this);

    void verifyRestart(String title, Runnable request) {
        restartApproval.verify(title, request);
    }

    public void showPower(ComputerDetails computer) {
        if (!connecting && !ActivityManager.isUserAMonkey()) {
            new OrbitPower(this, new ComputerDetails(computer)).show();
        }
    }

    private void doUnpair(final ComputerDetails computer) {
        if (computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_pc_offline), Toast.LENGTH_SHORT).show();
            return;
        }
        if (managerBinder == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
            return;
        }

        Toast.makeText(PcView.this, getResources().getString(R.string.unpairing), Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                NvHTTP httpConn;
                String message;
                try {
                    httpConn = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer),
                            computer.httpsPort, managerBinder.getUniqueId(), computer.serverCert,
                            PlatformBinding.getCryptoProvider(PcView.this));
                    if (httpConn.getPairState() == PairState.PAIRED) {
                        httpConn.unpair();
                        if (httpConn.getPairState() == PairState.NOT_PAIRED) {
                            runOnUiThread(() -> OrbitVpnService.forget(PcView.this, computer.uuid));
                            message = getResources().getString(R.string.unpair_success);
                        }
                        else {
                            message = getResources().getString(R.string.unpair_fail);
                        }
                    }
                    else {
                        message = getResources().getString(R.string.unpair_error);
                    }
                } catch (UnknownHostException e) {
                    message = getResources().getString(R.string.error_unknown_host);
                } catch (FileNotFoundException e) {
                    message = getResources().getString(R.string.error_404);
                } catch (XmlPullParserException | IOException e) {
                    message = e.getMessage();
                    e.printStackTrace();
                }

                final String toastMessage = message;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(PcView.this, toastMessage, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void doAppList(ComputerDetails computer, boolean newlyPaired, boolean showHiddenGames) {
        if (computer.state == ComputerDetails.State.OFFLINE) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_pc_offline), Toast.LENGTH_SHORT).show();
            return;
        }
        if (managerBinder == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
            return;
        }

        Intent i = new Intent(this, AppView.class);
        i.putExtra(AppView.NAME_EXTRA, computer.name);
        i.putExtra(AppView.UUID_EXTRA, computer.uuid);
        i.putExtra(AppView.NEW_PAIR_EXTRA, newlyPaired);
        i.putExtra(AppView.SHOW_HIDDEN_APPS_EXTRA, showHiddenGames);
        startActivity(i);
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        AdapterContextMenuInfo info = (AdapterContextMenuInfo) item.getMenuInfo();
        final ComputerObject computer = (ComputerObject) pcGridAdapter.getItem(info.position);
        switch (item.getItemId()) {
            case PAIR_ID:
                doPair(computer.details, null, null);
                return true;

            case PAIR_ID_OTP:
                doOTPPair(computer.details);
                return true;

            case UNPAIR_ID:
                doUnpair(computer.details);
                return true;

            case POWER_ID:
                showPower(computer.details);
                return true;

            case DELETE_ID:
                if (ActivityManager.isUserAMonkey()) {
                    LimeLog.info("Ignoring delete PC request from monkey");
                    return true;
                }
                UiHelper.displayDeletePcConfirmationDialog(this, computer.details, new Runnable() {
                    @Override
                    public void run() {
                        if (managerBinder == null) {
                            Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
                            return;
                        }
                        removeComputer(computer.details);
                    }
                }, null);
                return true;

            case FULL_APP_LIST_ID:
                doAppList(computer.details, false, true);
                return true;

            case RESUME_ID:
                if (managerBinder == null) {
                    Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
                    return true;
                }

                ServerHelper.doStart(this, new NvApp("app", computer.details.runningGameUUID, computer.details.runningGameId, false), computer.details, managerBinder, false);
                return true;

            case QUIT_ID:
                if (managerBinder == null) {
                    Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
                    return true;
                }

                final ComputerDetails confirmed = new ComputerDetails(computer.details);
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        ServerHelper.doQuit(PcView.this, confirmed,
                                new NvApp("app", null, 0, false), managerBinder, null);
                    }
                }, null);
                return true;

            case VIEW_DETAILS_ID:
                Dialog.displayDialog(PcView.this, getResources().getString(R.string.title_details), computer.details.toString(), false);
                return true;

            case TEST_NETWORK_ID:
                ServerHelper.doNetworkTest(PcView.this);
                return true;

            case GAMESTREAM_EOL_ID:
                HelpLauncher.launchGameStreamEolFaq(PcView.this);
                return true;

            case OPEN_MANAGEMENT_PAGE_ID:
                String managementUrl = computer.guessManagementUrl();
                if (managementUrl == null) {
                    Toast.makeText(PcView.this, getResources().getString(R.string.pcview_error_no_management_url), Toast.LENGTH_LONG).show();
                } else {
                    HelpLauncher.launchUrl(PcView.this, managementUrl);
                }

            default:
                return super.onContextItemSelected(item);
        }
    }

    private void removeComputer(ComputerDetails details) {
        managerBinder.removeComputer(details);
        OrbitVpnService.forget(this, details.uuid);

        new DiskAssetLoader(this).deleteAssetsForComputer(details.uuid);

        // Delete hidden games preference value
        getSharedPreferences(AppView.HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE)
                .edit()
                .remove(details.uuid)
                .apply();

        for (int i = 0; i < pcGridAdapter.getCount(); i++) {
            ComputerObject computer = (ComputerObject) pcGridAdapter.getItem(i);

            if (details.equals(computer.details)) {
                // Disable or delete shortcuts referencing this PC
                shortcutHelper.disableComputerShortcut(details,
                        getResources().getString(R.string.scut_deleted_pc));

                pcGridAdapter.removeComputer(computer);
                pcGridAdapter.notifyDataSetChanged();

                if (pcGridAdapter.getCount() == 0) {
                    // Show the "Discovery in progress" view
                    noPcFoundLayout.setVisibility(View.VISIBLE);
                }

                break;
            }
        }
    }

    private void updateComputer(ComputerDetails details) {
        ComputerObject existingEntry = null;

        for (int i = 0; i < pcGridAdapter.getCount(); i++) {
            ComputerObject computer = (ComputerObject) pcGridAdapter.getItem(i);

            // Check if this is the same computer
            if (details.uuid.equals(computer.details.uuid)) {
                existingEntry = computer;
                break;
            }
        }

        if (existingEntry != null) {
            // Replace the information in the existing entry
            existingEntry.details = details;
        }
        else {
            // Add a new entry
            pcGridAdapter.addComputer(new ComputerObject(details));

            // Remove the "Discovery in progress" view
            noPcFoundLayout.setVisibility(View.INVISIBLE);
        }

        // Notify the view that the data has changed
        pcGridAdapter.notifyDataSetChanged();
    }

    @Override
    public int getAdapterFragmentLayoutId() {
        return R.layout.pc_grid_view;
    }

    @Override
    public void receiveAbsListView(AbsListView listView) {
        listView.setAdapter(pcGridAdapter);
        listView.setOnItemClickListener(new OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> arg0, View arg1, int pos,
                                    long id) {
                if (connecting) return;
                ComputerObject computer = (ComputerObject) pcGridAdapter.getItem(pos);
                if (computer.details.state == ComputerDetails.State.UNKNOWN ||
                    computer.details.state == ComputerDetails.State.OFFLINE) {
                    String key = computer.hasDirectRoute() ? OrbitVpnService.saved(PcView.this, computer.details.uuid) : null;
                    if (key == null) {
                        openContextMenu(arg1);
                    } else {
                        String expected = computer.details.uuid;
                        OrbitDirect.connect(PcView.this, key, () -> onDirectReady(expected, key, true));
                    }
                } else if (computer.details.pairState != PairState.PAIRED) {
                    // Pair an unpaired machine by default
                    doPair(computer.details, null, null);
                } else {
                    connectDesktop(computer.details);
                }
            }
        });
        registerForContextMenu(listView);
    }

    public static class ComputerObject {
        public ComputerDetails details;

        public ComputerObject(ComputerDetails details) {
            if (details == null) {
                throw new IllegalArgumentException("details must not be null");
            }
            this.details = details;
        }

        public boolean hasDirectRoute() {
            return details.state == ComputerDetails.State.OFFLINE && details.serverCert != null &&
                    details.manualAddress != null && OrbitVpnService.HOST.equals(details.manualAddress.address);
        }

        @Override
        public String toString() {
            return details.name;
        }
        public String guessManagementUrl() {
            if (details.activeAddress == null) return null;
            return "https://" + details.activeAddress.address + ":" + (details.guessExternalPort() + 1);
        }
    }
}
