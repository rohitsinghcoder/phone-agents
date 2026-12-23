package dev.rohit.phoneagents;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile for one-tap jump to the starred favorite Termux terminal. */
public class TerminalTile extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        SharedPreferences prefs = getSharedPreferences("preferences", MODE_PRIVATE);
        String favLabel = prefs.getString("tile_fav_label", "");
        int favNum = prefs.getInt("tile_fav_num", 0);
        boolean favMux = prefs.getBoolean("tile_fav_mux", false);

        tile.setLabel("My Terminal");
        boolean hasFav = !favLabel.isEmpty();
        tile.setState(hasFav ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);

        String subtitle;
        if (!hasFav) {
            subtitle = "Open Terminals";
        } else if (favMux) {
            subtitle = favLabel + " · detached";
        } else if (favNum > 0) {
            subtitle = favLabel + " · #" + favNum;
        } else {
            subtitle = favLabel;
        }
        tile.setSubtitle(subtitle);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        Intent intent = new Intent(this, Quick.class)
                .setAction("favorite")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        AgentsTile.collapseAndStart(this, 202, intent);
    }

    static void requestUpdate(Context context) {
        try {
            TileService.requestListeningState(
                    context.getApplicationContext(),
                    new ComponentName(context.getApplicationContext(), TerminalTile.class));
        } catch (Exception ignored) {}
    }
}
