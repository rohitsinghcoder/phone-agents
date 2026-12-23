package dev.rohit.phoneagents;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile showing live Phone Agents summary and launching the dashboard. */
public class AgentsTile extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        SharedPreferences prefs = getSharedPreferences("preferences", MODE_PRIVATE);
        int running = prefs.getInt("tile_running", 0);
        int attention = prefs.getInt("tile_attention", 0);

        tile.setLabel("Phone Agents");
        tile.setState(running > 0 ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);

        String subtitle;
        if (attention > 0 && running > 0) {
            subtitle = running + " running · " + attention + (attention == 1 ? " alert" : " alerts");
        } else if (attention > 0) {
            subtitle = attention == 1 ? "1 needs attention" : attention + " need attention";
        } else if (running > 0) {
            subtitle = running + " running";
        } else {
            subtitle = "All stopped";
        }
        tile.setSubtitle(subtitle);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        Intent intent = new Intent(this, Main.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        collapseAndStart(this, 201, intent);
    }

    static void collapseAndStart(TileService service, int requestCode, Intent intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    service, requestCode, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            service.startActivityAndCollapse(pi);
        } else {
            legacyStartAndCollapse(service, intent);
        }
    }

    @SuppressWarnings("deprecation")
    private static void legacyStartAndCollapse(TileService service, Intent intent) {
        service.startActivityAndCollapse(intent);
    }

    static void requestUpdate(Context context) {
        try {
            TileService.requestListeningState(
                    context.getApplicationContext(),
                    new ComponentName(context.getApplicationContext(), AgentsTile.class));
        } catch (Exception ignored) {}
    }
}
