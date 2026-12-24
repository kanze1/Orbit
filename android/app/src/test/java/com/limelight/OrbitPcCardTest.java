package com.limelight;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.GridView;
import android.widget.TextView;

import com.limelight.grid.PcGridAdapter;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w1000dp-h650dp-land")
public class OrbitPcCardTest {
    public static class Owner extends PcView {
        final List<ComputerDetails> power = new ArrayList<>();
        @Override public void showPower(ComputerDetails pc) { power.add(pc); }
    }

    private final List<ComputerDetails> taps = new ArrayList<>(), holds = new ArrayList<>();
    private Owner owner;
    private PcGridAdapter adapter;
    private GridView grid;
    private ComputerDetails pc;

    @Before public void attachGrid() {
        // Attach the production grid without starting PcView's discovery service.
        Activity host = Robolectric.buildActivity(Activity.class).setup().get();
        host.setTheme(R.style.OrbitHome);
        owner = Robolectric.buildActivity(Owner.class).get();
        owner.setTheme(R.style.OrbitHome);
        grid = (GridView) host.getLayoutInflater().inflate(R.layout.pc_grid_view, null);
        adapter = new PcGridAdapter(owner, null);
        pc = new ComputerDetails();
        pc.name = "STUDIO";
        pc.state = ComputerDetails.State.ONLINE;
        pc.pairState = PairState.PAIRED;
        pc.activeAddress = new ComputerDetails.AddressTuple("192.0.2.10", 47989);
        adapter.addComputer(new PcView.ComputerObject(pc));
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> taps.add(computer(pos)));
        grid.setOnItemLongClickListener((p, v, pos, id) -> holds.add(computer(pos)));
        host.setContentView(grid);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private ComputerDetails computer(int position) {
        return ((PcView.ComputerObject) adapter.getItem(position)).details;
    }

    // performItemClick() bypasses AbsListView's focus check. Exercise real touch dispatch.
    private void touch(int id, boolean hold) {
        View target = grid.getChildAt(0).findViewById(id);
        Rect rect = new Rect();
        target.getDrawingRect(rect);
        grid.offsetDescendantRectToMyCoords(target, rect);
        long start = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    rect.centerX(), rect.centerY(), 0);
            assertTrue(grid.dispatchTouchEvent(event));
            event.recycle();
            if (hold && action == MotionEvent.ACTION_DOWN) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(
                        ViewConfiguration.getTapTimeout() + ViewConfiguration.getLongPressTimeout()));
            }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getPressedStateDuration()));
    }

    @Test public void tapsAndLongPressBelongToTheCardWhilePowerIsIndependent() {
        touch(R.id.orbit_pc_action, false);
        touch(R.id.grid_text, false);
        touch(R.id.grid_image, true);
        touch(R.id.orbit_pc_power, false);
        assertEquals(List.of(pc, pc), taps);
        assertEquals(List.of(pc), holds);
        assertEquals(List.of(pc), owner.power);
    }

    @Test public void recycledCardBindsTheNewHostAndItsCurrentAction() {
        View original = grid.getChildAt(0);
        ComputerDetails next = new ComputerDetails();
        next.name = "TABLE";
        next.state = ComputerDetails.State.OFFLINE;
        adapter.clear();
        adapter.addComputer(new PcView.ComputerObject(next));
        adapter.notifyDataSetChanged();
        shadowOf(Looper.getMainLooper()).idle();
        assertSame(original, grid.getChildAt(0));
        TextView action = original.findViewById(R.id.orbit_pc_action);
        assertEquals(owner.getString(R.string.orbit_offline), action.getText().toString());
        touch(R.id.orbit_pc_power, false);
        assertEquals(List.of(next), owner.power);
        next.state = ComputerDetails.State.ONLINE;
        next.pairState = PairState.NOT_PAIRED;
        adapter.notifyDataSetChanged();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(owner.getString(R.string.orbit_pair_manual), action.getText().toString());
        touch(R.id.orbit_pc_action, false);
        assertEquals(List.of(next), taps);
    }

    @Test public void keyboardActivatesRowAndAccessibilityCanInvokePowerSeparately() {
        grid.requestFocus();
        grid.setSelection(0);
        shadowOf(Looper.getMainLooper()).idle();
        grid.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        grid.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        assertEquals(List.of(pc), taps);
        assertTrue(owner.power.isEmpty());
        View power = grid.getChildAt(0).findViewById(R.id.orbit_pc_power);
        assertEquals(owner.getString(R.string.orbit_power), power.getContentDescription());
        assertTrue(power.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        assertEquals(List.of(pc), owner.power);
        assertEquals(1, taps.size());
    }

    @Test public void showTheLiveRouteBeforeOfferingAnOfflineReconnect() {
        pc.uuid = "STUDIO";
        pc.serverCert = mock(X509Certificate.class);
        pc.manualAddress = new ComputerDetails.AddressTuple(OrbitVpnService.HOST, 47989);
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class)) {
            vpn.when(() -> OrbitVpnService.hasProfile(owner, pc.uuid)).thenReturn(true);
            vpn.when(() -> OrbitVpnService.isDirectReadyFor(pc.uuid)).thenReturn(true);
            View row = adapter.getView(0, null, grid);
            TextView address = row.findViewById(R.id.orbit_pc_address);
            TextView action = row.findViewById(R.id.orbit_pc_action);
            assertTrue(address.getText().toString().startsWith("局域网"));
            pc.activeAddress = pc.manualAddress;
            adapter.getView(0, row, grid);
            assertTrue(address.getText().toString().startsWith("异地直连"));
            assertEquals(owner.getString(R.string.orbit_connect), action.getText().toString());
            pc.state = ComputerDetails.State.OFFLINE;
            adapter.getView(0, row, grid);
            assertEquals("", address.getText().toString());
            assertEquals(owner.getString(R.string.orbit_one_tap), action.getText().toString());
            pc.uuid = "OTHER";
            adapter.getView(0, row, grid);
            assertEquals(owner.getString(R.string.orbit_offline), action.getText().toString());
        }
    }
}
