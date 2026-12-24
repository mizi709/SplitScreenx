package com.splitscreenx.auto;

import java.util.Set;

/** Chooses the app "Send to car" takes, from the bridge's task list. Pure Java: unit tested. */
final class TaskPicker {
    static final class Task {
        final String component;
        final String pkg;
        /** Android user, -1 = unknown. */
        final int user;

        Task(String component, String pkg, int user) {
            this.component = component;
            this.pkg = pkg;
            this.user = user;
        }
    }

    private TaskPicker() {
    }

    /**
     * @param list        lines "component|userId|visible|activityType", top-most first
     * @param allowHidden false: only the app on screen; true: also the app used last
     */
    static Task pick(String list, Set<String> excluded, boolean allowHidden) {
        if (list == null) return null;
        for (String line : list.split("\n")) {
            String[] f = line.split("\\|");
            if (f.length < 4) continue;
            int slash = f[0].indexOf('/');
            if (slash < 1 || slash == f[0].length() - 1) continue;
            String pkg = f[0].substring(0, slash);
            int type = parse(f[3], 0);
            if (!allowHidden && !"1".equals(f[2])) continue;
            if (type != 0 && type != 1) continue; // 2 home, 3 recents, 4 assistant, 5 dream
            if (excluded.contains(pkg)) continue;
            return new Task(f[0], pkg, Math.max(-1, parse(f[1], -1)));
        }
        return null;
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
