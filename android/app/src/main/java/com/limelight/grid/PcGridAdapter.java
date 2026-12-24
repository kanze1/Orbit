package com.limelight.grid;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.limelight.PcView;
import com.limelight.OrbitVpnService;
import com.limelight.R;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.PreferenceConfiguration;

import java.util.Collections;
import java.util.Comparator;

public class PcGridAdapter extends GenericGridAdapter<PcView.ComputerObject> {

    private final PcView activity;

    public PcGridAdapter(PcView context, PreferenceConfiguration prefs) {
        super(context, getLayoutIdForPreferences(prefs));
        activity = context;
    }

    private static int getLayoutIdForPreferences(PreferenceConfiguration prefs) {
        return R.layout.pc_grid_item;
    }

    public void updateLayoutWithPreferences(Context context, PreferenceConfiguration prefs) {
        // This will trigger the view to reload with the new layout
        setLayoutId(getLayoutIdForPreferences(prefs));
    }

    public void addComputer(PcView.ComputerObject computer) {
        itemList.add(computer);
        sortList();
    }

    private void sortList() {
        Collections.sort(itemList, new Comparator<PcView.ComputerObject>() {
            @Override
            public int compare(PcView.ComputerObject lhs, PcView.ComputerObject rhs) {
                return lhs.details.name.toLowerCase().compareTo(rhs.details.name.toLowerCase());
            }
        });
    }

    public boolean removeComputer(PcView.ComputerObject computer) {
        return itemList.remove(computer);
    }

    @Override
    public void populateView(View parentView, ImageView imgView, RelativeLayout gridMask, ProgressBar prgView, TextView txtView, ImageView overlayView, PcView.ComputerObject obj) {
        TextView action = parentView.findViewById(R.id.orbit_pc_action);
        parentView.findViewById(R.id.orbit_pc_power).setOnClickListener(v -> activity.showPower(obj.details));
        TextView address = parentView.findViewById(R.id.orbit_pc_address);
        boolean online = obj.details.state == ComputerDetails.State.ONLINE;
        boolean paired = obj.details.pairState == PairingManager.PairState.PAIRED;
        boolean canReconnect = !online && obj.hasDirectRoute() && OrbitVpnService.hasProfile(context, obj.details.uuid);
        action.setText(online ? (paired ? R.string.orbit_connect : R.string.orbit_pair_manual)
                : canReconnect ? R.string.orbit_one_tap
                : obj.details.state == ComputerDetails.State.UNKNOWN ? R.string.orbit_checking : R.string.orbit_offline);
        action.setTextColor(context.getColor(online || canReconnect ? R.color.orbit_accent : R.color.orbit_muted));
        String route = online && obj.details.activeAddress != null ? obj.details.activeAddress.address : "";
        if (!route.isEmpty() && paired && obj.details.serverCert != null) {
            if (!OrbitVpnService.HOST.equals(route)) route = "局域网 · " + route;
            else if (OrbitVpnService.isDirectReadyFor(obj.details.uuid)) route = "异地直连 · " + route;
        }
        address.setText(route);
        if (obj.details.state == ComputerDetails.State.ONLINE) {
            imgView.setAlpha(1.0f);
        }
        else {
            imgView.setAlpha(0.4f);
        }

        if (obj.details.state == ComputerDetails.State.UNKNOWN) {
            prgView.setVisibility(View.VISIBLE);
        }
        else {
            prgView.setVisibility(View.INVISIBLE);
        }

        txtView.setText(obj.details.name);
        if (obj.details.state == ComputerDetails.State.ONLINE) {
            txtView.setAlpha(1.0f);
        }
        else {
            txtView.setAlpha(0.4f);
        }

        if (obj.details.state == ComputerDetails.State.OFFLINE) {
            overlayView.setImageResource(R.drawable.ic_pc_offline);
            overlayView.setAlpha(0.4f);
            overlayView.setVisibility(View.VISIBLE);
        }
        // We must check if the status is exactly online and unpaired
        // to avoid colliding with the loading spinner when status is unknown
        else if (obj.details.state == ComputerDetails.State.ONLINE &&
                obj.details.pairState == PairingManager.PairState.NOT_PAIRED) {
            overlayView.setImageResource(R.drawable.ic_lock);
            overlayView.setAlpha(1.0f);
            overlayView.setVisibility(View.VISIBLE);
        }
        else {
            overlayView.setVisibility(View.GONE);
        }
    }
}
