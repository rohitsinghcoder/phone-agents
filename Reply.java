package dev.rohit.phoneagents;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import java.lang.ref.WeakReference;

/** Receives Termux RUN_COMMAND PendingIntent callbacks safely across Activity lifecycles. */
public class Reply extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null || action.isEmpty()) return;

        Bundle bundle = intent.getBundleExtra("result");
        String stdout = bundle == null ? "" : bundle.getString("stdout", "");
        String stderr = bundle == null ? "" : bundle.getString("stderr", "");
        int exitCode = bundle == null ? -1 : bundle.getInt("exitCode", -1);
        int err = bundle == null ? 0 : bundle.getInt("err", 0);
        String errmsg = bundle == null ? "" : bundle.getString("errmsg", "");
        TermuxBridge.Result result = new TermuxBridge.Result(stdout, stderr, exitCode, err, errmsg, false);

        WeakReference<Main> holder = TermuxBridge.pending.remove(action);
        Main screen = holder == null ? null : holder.get();
        if (screen == null || screen.isFinishing() || screen.isDestroyed()) {
            TermuxBridge.bufferResult(action, result);
            return;
        }
        screen.receive(action, result);
    }
}
