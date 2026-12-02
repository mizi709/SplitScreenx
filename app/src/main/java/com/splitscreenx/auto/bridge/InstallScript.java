package com.splitscreenx.auto.bridge;

/** Builds the detached "install as Play Store" shell script (pure Java: unit-testable on a JVM). */
final class InstallScript {
    private InstallScript() {
    }

    /**
     * @param pm        pm binary ("/system/bin/pm" on a device)
     * @param am        am binary ("/system/bin/am" on a device)
     * @param relaunch  component to start after a successful install ("pkg/.MainActivity")
     */
    static String build(String apkPath, boolean deleteApk, String logPath, String scriptPath,
                        String pm, String am, String relaunch) {
        return "#!/system/bin/sh\n"
                + "APK='" + apkPath + "'\n"
                + "LOG='" + logPath + "'\n"
                + "echo \"start $(date)\" > \"$LOG\"\n"
                + "R=fail\n"
                + "for OPTS in '--install-reason 0 --package-source 2' '--install-reason 0 --pkg-source 2' '--install-reason 0' ''; do\n"
                + "  OUT=$(" + pm + " install -r -i com.android.vending $OPTS \"$APK\" 2>&1)\n"
                + "  echo \"[$OPTS] $OUT\" >> \"$LOG\"\n"
                + "  case \"$OUT\" in *Success*) R=ok; break;; esac\n"
                + "  case \"$OUT\" in *\"nknown option\"*|*\"nknown argument\"*|*\"llegal option\"*|*\"nvalid option\"*) continue;; esac\n"
                + "  break\n"
                + "done\n"
                + (deleteApk ? "rm -f \"$APK\"\n" : "")
                + "echo \"result=$R\" >> \"$LOG\"\n"
                + "if [ \"$R\" = ok ]; then sleep 2; " + am + " start -n " + relaunch
                + " --ez splitx_updated true >/dev/null 2>&1; fi\n"
                + "rm -f '" + scriptPath + "'\n";
    }
}
