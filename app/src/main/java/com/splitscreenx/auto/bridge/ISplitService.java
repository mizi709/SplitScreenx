package com.splitscreenx.auto.bridge;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.MotionEvent;
import android.view.Surface;

/**
 * Binder contract between the app (normal uid) and {@link SplitUserService}, which Shizuku
 * runs as the shell uid (2000) or root. Hand-written instead of AIDL so the project builds
 * without the aidl tool and the wire format stays explicit.
 *
 * String results use a tiny convention: "OK:...", "WARN:..." or "ERR:...".
 */
public interface ISplitService extends IInterface {

    String DESCRIPTOR = "com.splitscreenx.auto.bridge.ISplitService";
    int PROTOCOL_VERSION = 10;

    /** Shizuku sends this code when the user service must exit. */
    int TX_DESTROY = 16777115;

    int TX_VERSION = IBinder.FIRST_CALL_TRANSACTION;
    int TX_INFO = IBinder.FIRST_CALL_TRANSACTION + 1;
    int TX_CREATE_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 2;
    int TX_RESIZE_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 3;
    int TX_SET_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 4;
    int TX_RELEASE_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 5;
    int TX_LAUNCH = IBinder.FIRST_CALL_TRANSACTION + 6;
    int TX_TOP_PACKAGE = IBinder.FIRST_CALL_TRANSACTION + 7;
    int TX_INJECT_MOTION = IBinder.FIRST_CALL_TRANSACTION + 8; // oneway
    int TX_INJECT_KEY = IBinder.FIRST_CALL_TRANSACTION + 9;    // oneway
    int TX_LOG = IBinder.FIRST_CALL_TRANSACTION + 10;
    int TX_REINSTALL_AS_STORE = IBinder.FIRST_CALL_TRANSACTION + 11;
    int TX_CAR_MODE = IBinder.FIRST_CALL_TRANSACTION + 12;
    int TX_INSTALL_APK = IBinder.FIRST_CALL_TRANSACTION + 13;
    int TX_LIST_OTHER_USER_APPS = IBinder.FIRST_CALL_TRANSACTION + 14;
    int TX_INSTALL_RESULT = IBinder.FIRST_CALL_TRANSACTION + 15;
    int TX_TOP_ACTIVITY = IBinder.FIRST_CALL_TRANSACTION + 16;
    int TX_CAR_CONNECTION = IBinder.FIRST_CALL_TRANSACTION + 17;
    int TX_AUTO_FOR_USER = IBinder.FIRST_CALL_TRANSACTION + 18;
    int TX_TASKS_ON = IBinder.FIRST_CALL_TRANSACTION + 19;
    int TX_COLLAPSE_PANELS = IBinder.FIRST_CALL_TRANSACTION + 20;

    // carMode ops
    int CAR_MODE_QUERY = 0;
    int CAR_MODE_ENABLE = 1;
    int CAR_MODE_DISABLE = 2;

    // createDisplay options
    int DISPLAY_OPT_IME_LOCAL = 1;          // show the soft keyboard on the virtual display
    int DISPLAY_OPT_DESTROY_ON_RELEASE = 2; // close apps (instead of moving them to the phone) on release
    int DISPLAY_OPT_FPS_30 = 4;             // cap the display at 30 Hz (Android 14+): less GPU work / heat
    /** Requested refresh rate in bits 8..15 of the options (0 = display default). Android 14+. */
    int DISPLAY_OPT_FPS_SHIFT = 8;
    /** Private (non-public) display: other apps cannot discover it or open their activities on it. */
    int DISPLAY_OPT_PRIVATE = 8;

    // launch options
    int LAUNCH_OPT_MOVE_EXISTING = 1; // move an already running task of the app onto the display
    int LAUNCH_OPT_FORCE_STOP = 2;    // force-stop the app before launching
    int LAUNCH_OPT_AUTO_FORCE = 4;    // if the app refuses to appear on the display, force-stop and retry

    int version() throws RemoteException;

    String info() throws RemoteException;

    /** @return "OK:&lt;displayId&gt;:&lt;flags&gt;" or "ERR:message" */
    String createDisplay(String name, Surface surface, int width, int height, int dpi, int options,
                         IBinder clientToken) throws RemoteException;

    void resizeDisplay(int displayId, int width, int height, int dpi) throws RemoteException;

    void setSurface(int displayId, Surface surface) throws RemoteException;

    void releaseDisplay(int displayId) throws RemoteException;

    String launch(int displayId, String component, int userId, int options) throws RemoteException;

    /**
     * @return "component|userId" of the activity on top of the display, "" if the display is
     * empty, "?" if unknown. Lets the app log when e.g. Waze swaps its screen during navigation.
     */
    String topActivity(int displayId) throws RemoteException;

    /**
     * What apps of this Android user learn about Android Auto: the androidx.car.app
     * CarConnection provider (0 = not connected, 2 = projection) and whether Android Auto is
     * installed for that user. Apps such as Waze change their phone UI while connected.
     */
    String carConnection(int userId) throws RemoteException;

    /**
     * Root tasks of a display, one per line: "component|userId|visible(1/0)|activityType"
     * ("?" if unknown). Used by "Send to car" to find the app open on the phone (display 0).
     */
    String tasksOn(int displayId) throws RemoteException;

    /** Closes the notification shade / Quick Settings (after the "Send to car" tile). */
    String collapsePanels() throws RemoteException;

    /**
     * Removes (present=false) or restores Android Auto for a secondary user only (Dual apps /
     * work profile), so its app clones stop seeing the car connection. Refused for user 0.
     */
    String setAutoForUser(int userId, boolean present) throws RemoteException;

    /** @return package on top of the display, "" if the display is empty, "?" if unknown. */
    String topPackage(int displayId) throws RemoteException;

    void injectMotion(int displayId, MotionEvent event) throws RemoteException;

    void injectKey(int displayId, int keyCode) throws RemoteException;

    /** Recent log lines of the bridge process. */
    String log() throws RemoteException;

    /**
     * Re-installs this app's own APK with installer = com.android.vending (and package source =
     * store where supported), so Android Auto lists it like a Play Store app. Same effect as
     * KingInstaller. The calling app process is killed by the package manager afterwards.
     */
    String reinstallAsStore(String packageName, String apkPath) throws RemoteException;

    /**
     * Query / change the phone's car mode (UI_MODE_TYPE_CAR, switched on by Android Auto).
     * Apps such as Waze or YT Auto read it and swap their phone UI for a "companion" UI
     * (no map / no video) while it is on.
     * @return "carMode=true|false|?" plus command output
     */
    String carMode(int op) throws RemoteException;

    /**
     * Installs an APK streamed from {@code apk} with installer = com.android.vending, so updates
     * keep Android Auto visibility without KingInstaller. The install runs in a detached process
     * (it survives the app and this bridge being killed while the app is replaced) and reopens
     * the app when done. Returns "OK:started" or "ERR:...".
     */
    String installApk(android.os.ParcelFileDescriptor apk, long size) throws RemoteException;

    /** Log of the last detached install ("" if none); the log is deleted once read. */
    String installResult() throws RemoteException;

    /**
     * Launcher activities of every other user / profile on the phone (Xiaomi Dual apps,
     * work profiles such as Shelter or Island).
     * @return one line per app: "userId\tuserName\tcomponent"
     */
    String listOtherUserApps(int callerUserId) throws RemoteException;

    abstract class Stub extends Binder implements ISplitService {

        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        public static ISplitService asInterface(IBinder obj) {
            if (obj == null) return null;
            IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
            if (iin instanceof ISplitService) return (ISplitService) iin;
            return new Proxy(obj);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        /** Called for {@link #TX_DESTROY}. */
        protected abstract void onDestroyRequested();

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            if (code == TX_DESTROY) {
                onDestroyRequested();
                if (reply != null) reply.writeNoException();
                return true;
            }
            switch (code) {
                case TX_VERSION: {
                    data.enforceInterface(DESCRIPTOR);
                    int r = version();
                    reply.writeNoException();
                    reply.writeInt(r);
                    return true;
                }
                case TX_INFO: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = info();
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_CREATE_DISPLAY: {
                    data.enforceInterface(DESCRIPTOR);
                    String name = data.readString();
                    Surface surface = readSurface(data);
                    int w = data.readInt();
                    int h = data.readInt();
                    int dpi = data.readInt();
                    int opts = data.readInt();
                    IBinder token = data.readStrongBinder();
                    String r = createDisplay(name, surface, w, h, dpi, opts, token);
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_RESIZE_DISPLAY: {
                    data.enforceInterface(DESCRIPTOR);
                    int id = data.readInt();
                    int w = data.readInt();
                    int h = data.readInt();
                    int dpi = data.readInt();
                    resizeDisplay(id, w, h, dpi);
                    reply.writeNoException();
                    return true;
                }
                case TX_SET_SURFACE: {
                    data.enforceInterface(DESCRIPTOR);
                    int id = data.readInt();
                    Surface surface = readSurface(data);
                    setSurface(id, surface);
                    reply.writeNoException();
                    return true;
                }
                case TX_RELEASE_DISPLAY: {
                    data.enforceInterface(DESCRIPTOR);
                    releaseDisplay(data.readInt());
                    reply.writeNoException();
                    return true;
                }
                case TX_LAUNCH: {
                    data.enforceInterface(DESCRIPTOR);
                    int id = data.readInt();
                    String comp = data.readString();
                    int user = data.readInt();
                    int opts = data.readInt();
                    String r = launch(id, comp, user, opts);
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_COLLAPSE_PANELS: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = collapsePanels();
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_TASKS_ON: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = tasksOn(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_CAR_CONNECTION: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = carConnection(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_AUTO_FOR_USER: {
                    data.enforceInterface(DESCRIPTOR);
                    int u = data.readInt();
                    String r = setAutoForUser(u, data.readInt() != 0);
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_TOP_ACTIVITY: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = topActivity(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_TOP_PACKAGE: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = topPackage(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_INJECT_MOTION: {
                    data.enforceInterface(DESCRIPTOR);
                    int id = data.readInt();
                    MotionEvent ev = data.readInt() != 0 ? MotionEvent.CREATOR.createFromParcel(data) : null;
                    if (ev != null) injectMotion(id, ev);
                    return true;
                }
                case TX_INJECT_KEY: {
                    data.enforceInterface(DESCRIPTOR);
                    int id = data.readInt();
                    injectKey(id, data.readInt());
                    return true;
                }
                case TX_LOG: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = log();
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_REINSTALL_AS_STORE: {
                    data.enforceInterface(DESCRIPTOR);
                    String pkg = data.readString();
                    String path = data.readString();
                    String r = reinstallAsStore(pkg, path);
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_INSTALL_RESULT: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = installResult();
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_LIST_OTHER_USER_APPS: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = listOtherUserApps(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_INSTALL_APK: {
                    data.enforceInterface(DESCRIPTOR);
                    android.os.ParcelFileDescriptor pfd = data.readInt() != 0
                            ? android.os.ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
                    long size = data.readLong();
                    String r = installApk(pfd, size);
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_CAR_MODE: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = carMode(data.readInt());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }

        private static Surface readSurface(Parcel data) {
            return data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
        }
    }

    final class Proxy implements ISplitService {
        private final IBinder remote;

        Proxy(IBinder remote) {
            this.remote = remote;
        }

        @Override
        public IBinder asBinder() {
            return remote;
        }

        private static void writeSurface(Parcel p, Surface s) {
            if (s != null) {
                p.writeInt(1);
                s.writeToParcel(p, 0);
            } else {
                p.writeInt(0);
            }
        }

        @Override
        public int version() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_VERSION, d, r, 0);
                r.readException();
                return r.readInt();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String info() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_INFO, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String createDisplay(String name, Surface surface, int width, int height, int dpi,
                                    int options, IBinder clientToken) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeString(name);
                writeSurface(d, surface);
                d.writeInt(width);
                d.writeInt(height);
                d.writeInt(dpi);
                d.writeInt(options);
                d.writeStrongBinder(clientToken);
                remote.transact(TX_CREATE_DISPLAY, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public void resizeDisplay(int displayId, int width, int height, int dpi) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                d.writeInt(width);
                d.writeInt(height);
                d.writeInt(dpi);
                remote.transact(TX_RESIZE_DISPLAY, d, r, 0);
                r.readException();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public void setSurface(int displayId, Surface surface) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                writeSurface(d, surface);
                remote.transact(TX_SET_SURFACE, d, r, 0);
                r.readException();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public void releaseDisplay(int displayId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                remote.transact(TX_RELEASE_DISPLAY, d, r, 0);
                r.readException();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String launch(int displayId, String component, int userId, int options) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                d.writeString(component);
                d.writeInt(userId);
                d.writeInt(options);
                remote.transact(TX_LAUNCH, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String collapsePanels() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_COLLAPSE_PANELS, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String tasksOn(int displayId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                remote.transact(TX_TASKS_ON, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String carConnection(int userId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(userId);
                remote.transact(TX_CAR_CONNECTION, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String setAutoForUser(int userId, boolean present) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(userId);
                d.writeInt(present ? 1 : 0);
                remote.transact(TX_AUTO_FOR_USER, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String topActivity(int displayId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                remote.transact(TX_TOP_ACTIVITY, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String topPackage(int displayId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                remote.transact(TX_TOP_PACKAGE, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public void injectMotion(int displayId, MotionEvent event) throws RemoteException {
            Parcel d = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                d.writeInt(1);
                event.writeToParcel(d, 0);
                remote.transact(TX_INJECT_MOTION, d, null, IBinder.FLAG_ONEWAY);
            } finally {
                d.recycle();
            }
        }

        @Override
        public String installResult() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_INSTALL_RESULT, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String listOtherUserApps(int callerUserId) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(callerUserId);
                remote.transact(TX_LIST_OTHER_USER_APPS, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String installApk(android.os.ParcelFileDescriptor apk, long size) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                if (apk != null) {
                    d.writeInt(1);
                    apk.writeToParcel(d, 0);
                } else {
                    d.writeInt(0);
                }
                d.writeLong(size);
                remote.transact(TX_INSTALL_APK, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String carMode(int op) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(op);
                remote.transact(TX_CAR_MODE, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String log() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_LOG, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public String reinstallAsStore(String packageName, String apkPath) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeString(packageName);
                d.writeString(apkPath);
                remote.transact(TX_REINSTALL_AS_STORE, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                d.recycle();
                r.recycle();
            }
        }

        @Override
        public void injectKey(int displayId, int keyCode) throws RemoteException {
            Parcel d = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeInt(displayId);
                d.writeInt(keyCode);
                remote.transact(TX_INJECT_KEY, d, null, IBinder.FLAG_ONEWAY);
            } finally {
                d.recycle();
            }
        }
    }
}
