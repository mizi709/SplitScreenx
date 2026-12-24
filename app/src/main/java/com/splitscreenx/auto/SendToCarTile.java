package com.splitscreenx.auto;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import com.splitscreenx.auto.ui.SplitLayout;

/** Quick Settings tile "Send to car": the app open on the phone moves into a car pane. */
public class SendToCarTile extends TileService {

    private boolean busy;

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    private void refresh() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean live = SplitLayout.live() != null;
        boolean noShizuku = com.splitscreenx.auto.bridge.ShellBridge.get().state()
                == com.splitscreenx.auto.bridge.ShellBridge.State.NO_SHIZUKU;
        t.setLabel(Tr.s(this, R.string.tile_label));
        t.setState(live ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(Tr.s(this, noShizuku ? R.string.tile_sub_no_shizuku
                    : live ? R.string.tile_sub_live : R.string.tile_sub_offline));
        }
        t.updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::send);
        else send();
    }

    private void send() {
        if (busy) return;
        busy = true;
        SendToCar.send(this, true, (msg, ok) -> {
            busy = false;
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
            refresh();
        });
    }
}
