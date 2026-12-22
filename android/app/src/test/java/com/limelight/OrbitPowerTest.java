package com.limelight;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ListAdapter;

import com.limelight.nvstream.http.ComputerDetails;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

import java.security.cert.X509Certificate;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OrbitPowerTest {
    @Test public void noScreenLockPreventsApprovalEvenOnUnlockedTablet() {
        PcView activity = Robolectric.buildActivity(PcView.class).get();
        shadowOf(activity.getSystemService(KeyguardManager.class)).setIsDeviceSecure(false);
        activity.verifyRestart("STUDIO", () -> fail("unsecured tablet emitted a request"));
        assertTrue(ShadowToast.getTextOfLatestToast().contains("锁屏密码"));
    }

    @Test public void pairedOfflineCardOffersRecoveryWithoutLaunchingAStream() {
        PcView activity = Robolectric.buildActivity(PcView.class).get();
        activity.setTheme(R.style.OrbitHome);
        View row = LayoutInflater.from(activity).inflate(R.layout.pc_grid_item, null);
        assertNotNull(row.findViewById(R.id.orbit_pc_power));
        ComputerDetails pc = new ComputerDetails();
        pc.name = "STUDIO";
        pc.localAddress = new ComputerDetails.AddressTuple("192.168.50.10", 47989);
        pc.state = ComputerDetails.State.OFFLINE;
        pc.serverCert = mock(X509Certificate.class);
        activity.showPower(pc);
        AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
        ListAdapter options = menu.getListView().getAdapter();
        assertTrue(options.getItem(0).toString().contains("检查恢复连接"));
        assertTrue(options.getItem(1).toString().contains("唤醒"));
        menu.cancel();
    }
}
