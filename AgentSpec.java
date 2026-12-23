package dev.rohit.phoneagents;

/** Agent metadata and pure state classification helpers. */
enum AgentSpec {
    AGY("agy", "Antigravity", "com.google.android.apps.antigravity", "Antigravity", "Antigravity"),
    CODEX("codex", "Codex", "com.openai.chatgpt", "ChatGPT", "Codex CLI"),
    CLAUDE("claude", "Claude Code", "com.anthropic.claude", "Claude", "Claude Code");

    static final AgentSpec[] ALL = values();

    final String id;
    final String name;
    final String appPackage;
    final String targetApp;
    final String cliLabel;

    AgentSpec(String id, String name, String appPackage, String targetApp, String cliLabel) {
        this.id = id;
        this.name = name;
        this.appPackage = appPackage;
        this.targetApp = targetApp;
        this.cliLabel = cliLabel;
    }

    static AgentSpec fromId(String id) {
        if (id == null) return null;
        for (AgentSpec spec : ALL) {
            if (spec.id.equals(id)) return spec;
        }
        return null;
    }

    static AgentSpec fromShortcutAction(String action) {
        if (action == null || !action.startsWith("start.")) return null;
        return fromId(action.substring(6));
    }

    static boolean isLive(String state) {
        if (state == null || state.isEmpty()) return false;
        if (state.startsWith("host ")) return true;
        switch (state) {
            case "running":
            case "connected":
            case "connecting":
            case "pair":
            case "prompt":
            case "errored":
            case "disabled":
            case "unverified":
                return true;
            default:
                return false;
        }
    }

    static boolean isReady(String state) {
        if (state == null) return false;
        return state.startsWith("host ") || "connected".equals(state) || "running".equals(state);
    }

    static boolean needsAction(String state) {
        if (state == null) return false;
        switch (state) {
            case "pair":
            case "login":
            case "prompt":
            case "unverified":
                return true;
            default:
                return false;
        }
    }

    static boolean isError(String state) {
        if (state == null) return false;
        switch (state) {
            case "failed":
            case "errored":
            case "disabled":
            case "missing":
            case "auth-unavailable":
            case "exited":
                return true;
            default:
                return false;
        }
    }

    static boolean isRestartableError(String state) {
        if (state == null) return false;
        return "errored".equals(state) || "disabled".equals(state) || "failed".equals(state);
    }

    static String hostname(String state) {
        if (state != null && state.startsWith("host ")) {
            return state.substring(5).trim();
        }
        return "";
    }

    static String statusText(String state, boolean loaded, boolean hasProblem) {
        if (!loaded) return hasProblem ? "Status unavailable" : "Checking…";
        if (state == null || state.isEmpty() || "off".equals(state) || "stopped".equals(state)) {
            return "Stopped";
        }
        if (state.startsWith("host ")) return hostname(state);
        switch (state) {
            case "connected":
                return "Paired · localhost";
            case "running":
                return "Running in Termux";
            case "connecting":
                return "Connecting…";
            case "pair":
                return "Ready to pair";
            case "login":
                return "Sign in required";
            case "missing":
                return "Claude CLI missing";
            case "auth-unavailable":
                return "Sign-in check failed";
            case "prompt":
                return "Check Termux";
            case "unverified":
                return "Pairing unverified";
            case "failed":
                return "Session failed";
            case "errored":
                return "Connection error";
            case "disabled":
                return "Remote disabled";
            case "exited":
                return "Session exited";
            default:
                return "Session " + state;
        }
    }

    static String primaryLabel(AgentSpec spec, String state, boolean waiting, String busy) {
        if (waiting) {
            return "restart".equals(busy) ? "Restarting…" : "Connecting…";
        }
        if (spec == CODEX && ("link".equals(busy) || "pair".equals(busy))) {
            return "Pairing…";
        }
        if (isReady(state)) return spec.targetApp;
        if ("pair".equals(state)) return "Pair";
        if ("login".equals(state)) return "Sign in";
        if ("prompt".equals(state)) return "Review";
        if (isRestartableError(state)) return "Restart";
        if ("missing".equals(state) || "auth-unavailable".equals(state)) return "Retry";
        if ("unverified".equals(state) || "connecting".equals(state)) return "Refresh";
        return "Start";
    }

    static String primaryIcon(String state) {
        if (isReady(state) || "login".equals(state) || "prompt".equals(state)) return "open";
        if (isRestartableError(state)) return "restart";
        if ("unverified".equals(state) || "connecting".equals(state)
                || "missing".equals(state) || "auth-unavailable".equals(state)) {
            return "refresh";
        }
        return "start";
    }

    String openDescription(String actionTitle, String state) {
        if (isReady(state)) {
            return targetApp.equals(name) ? "Open " + targetApp : "Open " + targetApp + " for " + name;
        }
        return actionTitle + " " + name;
    }
}
