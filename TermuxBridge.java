package dev.rohit.phoneagents;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Reliable Termux RUN_COMMAND bridge with reply buffering, monotonic PendingIntents, and safe launches. */
final class TermuxBridge {
    private TermuxBridge() {}

    static final String PERM = "com.termux.permission.RUN_COMMAND";
    static final String HOME = "/data/data/com.termux/files/home";
    static final String SCRIPT = HOME + "/PhoneAgents/agents.py";
    static final String ACTION_RUN = "com.termux.RUN_COMMAND";
    static final String TERMUX_PKG = "com.termux";
    static final String TERMUX_SERVICE = "com.termux.app.RunCommandService";

    private static final long DELIVERED_TTL_MS = 15_000L;
    private static final AtomicInteger requestCodes = new AtomicInteger(100);

    static final ConcurrentHashMap<String, WeakReference<Main>> pending = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, DeliveredResult> delivered = new ConcurrentHashMap<>();

    static final class Result {
        final String stdout;
        final String stderr;
        final int exitCode;
        final int err;
        final String errmsg;
        final boolean timedOut;

        Result(String stdout, String stderr, int exitCode, int err, String errmsg, boolean timedOut) {
            this.stdout = stdout == null ? "" : stdout;
            this.stderr = stderr == null ? "" : stderr;
            this.exitCode = exitCode;
            this.err = err;
            this.errmsg = errmsg == null ? "" : errmsg;
            this.timedOut = timedOut;
        }

        static Result timeout() {
            return new Result("", "", -1, -1, "", true);
        }

        boolean hasOutput() {
            return !stdout.trim().isEmpty();
        }

        String diagnosticError() {
            if (timedOut) return null;
            String m = errmsg.trim();
            if (!m.isEmpty()) return truncate(m, 160);
            String s = stderr.trim();
            if (!s.isEmpty()) {
                int nl = s.indexOf('\n');
                return truncate(nl > 0 ? s.substring(0, nl).trim() : s, 160);
            }
            return null;
        }

        private static String truncate(String s, int max) {
            return s.length() <= max ? s : s.substring(0, max - 1) + "…";
        }
    }

    static final class DeliveredResult {
        final String token;
        final Result result;
        final long elapsedMs;

        DeliveredResult(String token, Result result, long elapsedMs) {
            this.token = token;
            this.result = result;
            this.elapsedMs = elapsedMs;
        }
    }

    static final class DispatchHandle {
        final String token;
        final PendingIntent pendingIntent;

        DispatchHandle(String token, PendingIntent pendingIntent) {
            this.token = token;
            this.pendingIntent = pendingIntent;
        }

        void cancel() {
            if (token != null && !token.isEmpty()) {
                pending.remove(token);
                delivered.remove(token);
            }
            if (pendingIntent != null) {
                try {
                    pendingIntent.cancel();
                } catch (Exception ignored) {}
            }
        }
    }

    static boolean permitted(Context context) {
        return context.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean isInteractive(String op) {
        if (op == null) return false;
        switch (op) {
            case "login":
            case "attach":
            case "mux":
            case "newcli":
            case "resumecli":
            case "newshell":
                return true;
            default:
                return false;
        }
    }

    static long timeoutFor(String op) {
        if (isInteractive(op)) return 5_000L;
        if (op == null) return 25_000L;
        switch (op) {
            case "pair":
            case "link":
            case "start":
            case "restart":
                return 90_000L;
            case "overview":
            case "status":
            case "shutdown-termux":
                return 40_000L;
            case "jump":
            case "jump-favorite":
                return 8_000L;
            default:
                return 25_000L;
        }
    }

    static DispatchHandle dispatch(Main activity, String op, String... args) {
        boolean interactive = isInteractive(op);
        int extraLen = args == null ? 0 : args.length;
        String[] argv = new String[1 + extraLen];
        argv[0] = op;
        if (args != null) {
            System.arraycopy(args, 0, argv, 1, extraLen);
        }

        Intent cmd = new Intent(ACTION_RUN)
                .setClassName(TERMUX_PKG, TERMUX_SERVICE)
                .putExtra(ACTION_RUN + "_PATH", SCRIPT)
                .putExtra(ACTION_RUN + "_ARGUMENTS", argv)
                .putExtra(ACTION_RUN + "_WORKDIR", HOME)
                .putExtra(ACTION_RUN + "_BACKGROUND", !interactive);

        if (interactive) {
            cmd.putExtra(ACTION_RUN + "_SESSION_ACTION", "0");
            startTermuxService(activity, cmd);
            return new DispatchHandle("", null);
        }

        String token = UUID.randomUUID().toString();
        pending.put(token, new WeakReference<>(activity));
        Intent callback = new Intent(activity, Reply.class).setAction(token);
        int flags = PendingIntent.FLAG_ONE_SHOT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent pi = PendingIntent.getBroadcast(
                activity, requestCodes.getAndIncrement(), callback, flags);
        cmd.putExtra(ACTION_RUN + "_PENDING_INTENT", pi);

        try {
            startTermuxService(activity, cmd);
        } catch (RuntimeException e) {
            pending.remove(token);
            pi.cancel();
            throw e;
        }
        return new DispatchHandle(token, pi);
    }

    private static void startTermuxService(Context context, Intent cmd) {
        ComponentName component;
        try {
            component = context.startForegroundService(cmd);
        } catch (RuntimeException first) {
            component = context.startService(cmd);
        }
        if (component == null) {
            throw new IllegalStateException("Termux service unavailable");
        }
    }

    static void bufferResult(String token, Result result) {
        if (token == null || token.isEmpty()) return;
        pruneDelivered();
        delivered.put(token, new DeliveredResult(token, result, SystemClock.elapsedRealtime()));
    }

    static DeliveredResult takeDelivered(String token) {
        pruneDelivered();
        if (token == null || token.isEmpty()) return null;
        return delivered.remove(token);
    }

    static void pruneDelivered() {
        long now = SystemClock.elapsedRealtime();
        Iterator<Map.Entry<String, DeliveredResult>> it = delivered.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, DeliveredResult> entry = it.next();
            if (now - entry.getValue().elapsedMs > DELIVERED_TTL_MS) {
                it.remove();
            }
        }
    }

    static String openApp(Activity activity, String pkg, String label) {
        Intent intent = activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) return "Install " + label + " to continue.";
        try {
            activity.startActivity(intent);
            return null;
        } catch (ActivityNotFoundException | SecurityException e) {
            return "Could not open " + label + ". Check the app in Android settings.";
        }
    }

    static String openTermux(Activity activity) {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(TERMUX_PKG);
        if (launch == null) return "Install Termux first.";
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try {
            activity.startActivity(launch);
            return null;
        } catch (ActivityNotFoundException | SecurityException e) {
            return "Could not open Termux. Check the app in Android settings.";
        }
    }

    static boolean openCodexPairLink(Activity activity, String rawCode) {
        if (rawCode == null || rawCode.trim().isEmpty()) return false;
        Uri link = Uri.parse("https://chatgpt.com/codex/pair")
                .buildUpon()
                .appendQueryParameter("pairing_code", rawCode.trim())
                .build();
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, link)
                    .setPackage(AgentSpec.CODEX.appPackage));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
