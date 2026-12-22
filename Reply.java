package dev.rohit.phoneagents;
import android.content.*;
import android.os.Bundle;
import java.util.HashMap;
import java.lang.ref.WeakReference;

public class Reply extends BroadcastReceiver {
    static final HashMap<String, WeakReference<Main>> pending = new HashMap<>();
    @Override public void onReceive(Context c, Intent intent) {
        WeakReference<Main> holder = pending.remove(intent.getAction());
        Main screen = holder == null ? null : holder.get();
        if (screen == null || screen.isDestroyed()) return;
        Bundle result = intent.getBundleExtra("result");
        screen.receive(result == null ? "" : result.getString("stdout", ""));
    }
}
