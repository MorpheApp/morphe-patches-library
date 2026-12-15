/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library/pull/63
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * merchantability and fitness for a particular purpose, are disclaimed.
 */

package app.morphe.extension.shared.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Looper;
import android.os.Process;
import android.provider.MediaStore;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Writes a text file to the device Documents folder when the app crashes.
 * <p>
 * Android 10+ uses MediaStore, which does not require any storage permission.
 * Android 8 and 9 write directly to the public Documents folder,
 * which requires the WRITE_EXTERNAL_STORAGE permission to be granted.
 * If the public folder cannot be written to, the app specific
 * external files folder is used instead (Android/data/[package]/files/Documents).
 * <p>
 * Native crashes kill the process without calling the uncaught exception handler.
 * On Android 11+ they are found on the next launch using the process exit reasons
 * kept by the system, and on Android 12+ the log includes the native backtrace.
 */
@SuppressWarnings("unused")
public final class CrashLogPatch {

    private static final String CRASH_LOG_SUB_FOLDER = "Morphe";

    /**
     * Must match the package names added to the manifest queries by the crash log patch.
     */
    private static final String MANAGER_PACKAGE_NAME = "app.morphe.manager";
    private static final String MICROG_PACKAGE_NAME = "app.revanced.android.gms";

    /**
     * How long to keep the crashed process alive so the toast can be seen.
     */
    private static final long TOAST_DISPLAY_MILLISECONDS = 2000;

    private static final String PREFERENCES_NAME = "morphe_crash_log";

    /**
     * Timestamp of the newest process exit already checked for native crashes.
     */
    private static final String PREFERENCE_LAST_EXIT_TIMESTAMP = "last_exit_timestamp";

    /**
     * Maximum process exits to check. The system keeps a limited history per app.
     */
    private static final int MAX_EXIT_REASONS = 16;

    /**
     * Tombstones are usually well under 1 MB, but can include memory dumps.
     */
    private static final int MAX_TOMBSTONE_BYTES = 16 * 1024 * 1024;

    private static volatile boolean handlerInstalled;

    /**
     * Prevents recursive crash handling if writing the crash log itself crashes.
     */
    private static volatile boolean handlingCrash;

    /**
     * Injection point.
     */
    public static void setUncaughtExceptionHandler(Activity activity) {
        // Utils.context is not set yet and must use activity for context.
        try {
            // Activity can be recreated, but the handler is process wide.
            if (handlerInstalled) {
                return;
            }
            handlerInstalled = true;

            Context appContext = activity.getApplicationContext();
            Thread.UncaughtExceptionHandler originalHandler = Thread.getDefaultUncaughtExceptionHandler();

            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    if (!handlingCrash) {
                        handlingCrash = true;
                        String toastMessage = writeCrashLog(appContext, thread, throwable);
                        showToastAndWait(appContext, toastMessage);
                    }
                } catch (Throwable ex) {
                    Logger.printException(() -> "uncaughtException failure", ex);
                } finally {
                    // Must always be called, otherwise the app can be left frozen instead of closing.
                    if (originalHandler != null) {
                        originalHandler.uncaughtException(thread, throwable);
                    }
                }
            });

            Logger.printDebug(() -> "Crash log handler installed");

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Utils.runOnBackgroundThread(() -> checkForNativeCrashes(appContext));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setUncaughtExceptionHandler failure", ex);
        }
    }

    /**
     * @return Toast message describing where the crash log was saved.
     */
    private static String writeCrashLog(Context context, Thread thread, Throwable throwable) throws IOException {
        Date now = new Date();
        String crashLog = buildCrashLog(context, now, thread, throwable);
        return saveCrashLog(context, now, crashLog, false);
    }

    /**
     * @param nativeCrash If the crash is a native crash found on a later launch.
     * @return Toast message describing where the crash log was saved.
     */
    private static String saveCrashLog(Context context, Date crashTime, String crashLog,
                                       boolean nativeCrash) throws IOException {
        String fileTimestamp = formatUtc("yyyy-MM-dd_HH-mm-ss", crashTime);
        String fileName = "crash_" + context.getPackageName() + "_" + fileTimestamp + ".txt";
        byte[] contents = crashLog.getBytes(StandardCharsets.UTF_8);

        String savedLocation = null;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            savedLocation = writeToMediaStoreDocuments(context, fileName, contents);
        } else if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            File documents = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
            savedLocation = writeToFolder(new File(documents, CRASH_LOG_SUB_FOLDER), fileName, contents);
        }

        if (savedLocation != null) {
            String finalSavedLocation = savedLocation;
            Logger.printInfo(() -> "Crash log saved: " + finalSavedLocation);
            return nativeCrash
                    ? getString("morphe_crash_log_native_saved_documents",
                            "Native crash log saved to user documents: %s", fileName)
                    : getString("morphe_crash_log_saved_documents",
                            "Crash log saved to user documents: %s", fileName);
        }

        // Public Documents folder is not available. Use the app specific folder that never needs permissions.
        File appDocuments = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        if (appDocuments == null) {
            throw new IOException("External storage is not available");
        }
        savedLocation = writeToFolder(appDocuments, fileName, contents);
        if (savedLocation == null) {
            throw new IOException("Could not write crash log");
        }

        String finalSavedLocation = savedLocation;
        Logger.printInfo(() -> "Crash log saved: " + finalSavedLocation);
        return nativeCrash
                ? getString("morphe_crash_log_native_saved", "Native crash log saved: %s", savedLocation)
                : getString("morphe_crash_log_saved", "Crash log saved: %s", savedLocation);
    }

    /**
     * Writes a crash log for each native crash since the last check, and shows a toast for the newest.
     * <p>
     * The first check after patching only records the newest exit,
     * so crashes from before the app was patched are not reported.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private static void checkForNativeCrashes(Context context) {
        try {
            ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (activityManager == null) {
                Logger.printDebug(() -> "ActivityManager is not available");
                return;
            }

            List<ExitInfo> exitInfos = getHistoricalProcessExitReasons(activityManager, context.getPackageName());

            SharedPreferences preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
            final long lastTimestamp = preferences.getLong(PREFERENCE_LAST_EXIT_TIMESTAMP, -1);
            long newestTimestamp = lastTimestamp;
            for (ExitInfo exitInfo : exitInfos) {
                newestTimestamp = Math.max(newestTimestamp, exitInfo.timestamp);
            }

            if (newestTimestamp != lastTimestamp) {
                // Saved before writing any logs, so a crash while writing does not report the same crash again.
                if (!preferences.edit().putLong(PREFERENCE_LAST_EXIT_TIMESTAMP, newestTimestamp).commit()) {
                    Logger.printDebug(() -> "Could not save last exit timestamp");
                    return;
                }
            }

            if (lastTimestamp < 0) {
                Logger.printDebug(() -> "First exit reasons check, ignoring previous exits");
                return;
            }

            long newestCrashTimestamp = -1;
            String newestCrashToast = null;
            for (ExitInfo exitInfo : exitInfos) {
                long timestamp = exitInfo.timestamp;
                if (timestamp <= lastTimestamp || exitInfo.reason != ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    continue;
                }

                Date crashTime = new Date(timestamp);
                String toastMessage = saveCrashLog(context, crashTime,
                        buildNativeCrashLog(context, crashTime, exitInfo), true);
                if (timestamp > newestCrashTimestamp) {
                    newestCrashTimestamp = timestamp;
                    newestCrashToast = toastMessage;
                }
            }

            if (newestCrashToast != null) {
                String finalToast = newestCrashToast;
                Utils.runOnMainThread(() -> Toast.makeText(context, finalToast, Toast.LENGTH_LONG).show());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "checkForNativeCrashes failure", ex);
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private static String buildNativeCrashLog(Context context, Date crashTime, ExitInfo exitInfo) {
        String crashLog = "Morphe native crash log\n\n"
                + buildAppAndDeviceInfo(context, crashTime)
                + "Crashed process: " + exitInfo.processName + " (pid " + exitInfo.pid + ")\n"
                + "Exit description: " + exitInfo.description + "\n"
                + "\n";

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return crashLog + "Native backtrace is only available on Android 12 and newer\n";
        }

        byte[] tombstone = readTombstone(exitInfo);
        if (tombstone == null) {
            return crashLog + "Native backtrace is not available\n";
        }

        try {
            return crashLog + TombstoneFormatter.format(tombstone);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not parse tombstone", ex);
            return crashLog + "Could not parse native backtrace: " + ex + "\n";
        }
    }

    /**
     * @return The protobuf tombstone of a native crash, or null if not available.
     */
    @Nullable
    @RequiresApi(Build.VERSION_CODES.R)
    private static byte[] readTombstone(ExitInfo exitInfo) {
        try (InputStream stream = exitInfo.getTraceInputStream()) {
            if (stream == null) {
                return null;
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                if (output.size() + read > MAX_TOMBSTONE_BYTES) {
                    throw new IOException("Tombstone is too large");
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "readTombstone failure", ex);
            return null;
        }
    }

    /**
     * Android 11 APIs are called with reflection, because calling them directly makes R8
     * outline them into synthetic classes named after this class (see {@link #getInstalledVersion}).
     *
     * @return Previous process exits of the app.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private static List<ExitInfo> getHistoricalProcessExitReasons(ActivityManager activityManager,
                                                                  String packageName) throws Exception {
        Method getExitReasons = ActivityManager.class.getMethod("getHistoricalProcessExitReasons",
                String.class, int.class, int.class);
        List<?> exitInfoObjects = (List<?>) getExitReasons.invoke(activityManager, packageName, 0, MAX_EXIT_REASONS);
        List<ExitInfo> exitInfos = new ArrayList<>();
        if (exitInfoObjects == null) {
            return exitInfos;
        }

        Class<?> exitInfoClass = Class.forName("android.app.ApplicationExitInfo");
        Method getTimestamp = exitInfoClass.getMethod("getTimestamp");
        Method getReason = exitInfoClass.getMethod("getReason");
        Method getProcessName = exitInfoClass.getMethod("getProcessName");
        Method getPid = exitInfoClass.getMethod("getPid");
        Method getDescription = exitInfoClass.getMethod("getDescription");
        Method getTraceInputStream = exitInfoClass.getMethod("getTraceInputStream");

        for (Object exitInfo : exitInfoObjects) {
            exitInfos.add(new ExitInfo(
                    exitInfo,
                    getTraceInputStream,
                    (Long) getTimestamp.invoke(exitInfo),
                    (Integer) getReason.invoke(exitInfo),
                    (String) getProcessName.invoke(exitInfo),
                    (Integer) getPid.invoke(exitInfo),
                    (String) getDescription.invoke(exitInfo)
            ));
        }
        return exitInfos;
    }

    /**
     * Fields of an ApplicationExitInfo.
     */
    private static final class ExitInfo {
        private final Object exitInfo;
        private final Method getTraceInputStream;
        final long timestamp;
        final int reason;
        @Nullable
        final String processName;
        final int pid;
        @Nullable
        final String description;

        ExitInfo(Object exitInfo, Method getTraceInputStream, long timestamp, int reason,
                 @Nullable String processName, int pid, @Nullable String description) {
            this.exitInfo = exitInfo;
            this.getTraceInputStream = getTraceInputStream;
            this.timestamp = timestamp;
            this.reason = reason;
            this.processName = processName;
            this.pid = pid;
            this.description = description;
        }

        /**
         * @return The tombstone of a native crash (Android 12+) or the trace of an ANR, or null if not available.
         */
        @Nullable
        InputStream getTraceInputStream() throws Exception {
            return (InputStream) getTraceInputStream.invoke(exitInfo);
        }
    }

    /**
     * Localized string resources are not present if the patches do not include them,
     * so this falls back to hard coded English instead of logging a missing resource exception.
     *
     * @param key String resource name.
     * @param englishFormat English string format to use if the resource does not exist.
     */
    private static String getString(String key, String englishFormat, Object... args) {
        // Context is not set if the app crashed before the extension hooks ran.
        if (!Utils.isContextSet() || ResourceUtils.getIdentifier(ResourceType.STRING, key) == 0) {
            return String.format(englishFormat, args);
        }

        return str(key, args);
    }

    /**
     * Shows a toast and blocks the calling thread so the toast is visible before the app closes.
     * <p>
     * The toast is shown on a new thread with its own looper, because this is called on the crashed thread:
     * <ul>
     * <li>If the main thread crashed, its looper is no longer running. Toasts posted to the main thread
     *     (such as {@link app.morphe.extension.shared.Utils#showToast(String, int)}) never show,
     *     and Android 10 and lower cannot show a toast directly on the main thread either.
     * <li>If a background thread crashed, it usually has no looper and creating a toast throws an exception.
     * </ul>
     */
    private static void showToastAndWait(Context context, String message) throws InterruptedException {
        Thread toastThread = new Thread(() -> {
            try {
                // A toast requires a looper on the thread that shows it.
                Looper.prepare();
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                Looper.loop();
            } catch (Exception ex) {
                Logger.printException(() -> "showToastAndWait failure", ex);
            }
        }, "Morphe crash log toast");
        toastThread.setDaemon(true);
        toastThread.start();

        // Keep the process alive while the toast is visible, otherwise the original handler closes the app immediately.
        Thread.sleep(TOAST_DISPLAY_MILLISECONDS);
    }

    @Nullable
    @RequiresApi(Build.VERSION_CODES.Q)
    private static String writeToMediaStoreDocuments(Context context, String fileName, byte[] contents) {
        Uri uri = null;
        ContentResolver resolver = context.getContentResolver();
        String relativePath = Environment.DIRECTORY_DOCUMENTS + File.separator + CRASH_LOG_SUB_FOLDER;

        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);

            uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
            if (uri == null) {
                Logger.printDebug(() -> "MediaStore insert returned null");
                return null;
            }

            try (OutputStream stream = resolver.openOutputStream(uri)) {
                if (stream == null) {
                    throw new IOException("Could not open output stream: " + uri);
                }
                stream.write(contents);
            }

            return relativePath + File.separator + fileName;
        } catch (Exception ex) {
            Logger.printException(() -> "writeToMediaStoreDocuments failure", ex);

            if (uri != null) {
                resolver.delete(uri, null, null);
            }

            return null;
        }
    }

    @Nullable
    private static String writeToFolder(File folder, String fileName, byte[] contents) {
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) {
                throw new IOException("Could not create folder: " + folder);
            }

            File file = new File(folder, fileName);
            try (OutputStream stream = new FileOutputStream(file)) {
                stream.write(contents);
            }

            return file.getAbsolutePath();
        } catch (Exception ex) {
            Logger.printException(() -> "writeToFolder failure: " + folder, ex);
            return null;
        }
    }

    /**
     * Uses UTC so the crash log and file name do not reveal the user's time zone.
     */
    private static String formatUtc(String pattern, Date date) {
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(date);
    }

    private static String buildCrashLog(Context context, Date time, Thread thread, Throwable throwable) {
        StringWriter stackTrace = new StringWriter();
        throwable.printStackTrace(new PrintWriter(stackTrace));

        String crashLog = "Morphe crash log\n\n"
                + buildAppAndDeviceInfo(context, time)
                + "RAM: " + getRamInfo(context) + "\n"
                + "Heap: " + getHeapInfo() + "\n"
                + "Thread: " + thread.getName() + "\n"
                + "\nStack trace:\n" + stackTrace;

        String debugLogs = Logger.getFilteredLogs();
        if (!debugLogs.isEmpty()) {
            crashLog += "\nMorphe logs:\n" + debugLogs + "\n";
        }

        return crashLog;
    }

    private static String buildAppAndDeviceInfo(Context context, Date time) {
        return "Time: " + formatUtc("yyyy-MM-dd HH:mm:ss.SSS", time) + " UTC\n"
                + "App: " + context.getPackageName() + " " + getInstalledVersion(context, context.getPackageName()) + "\n"
                + "Patches: " + Utils.getPatchesReleaseVersion() + "\n"
                + "Manager: " + getInstalledVersion(context, MANAGER_PACKAGE_NAME) + "\n"
                + "MicroG: " + getInstalledVersion(context, MICROG_PACKAGE_NAME) + "\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ")\n"
                + "Android: " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n"
                + "ABIs: " + Arrays.toString(Build.SUPPORTED_ABIS) + "\n"
                + "Process: " + (Process.is64Bit() ? "64-bit" : "32-bit") + "\n";
    }

    private static String getRamInfo(Context context) {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (activityManager == null) {
            return "Unknown";
        }

        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(memoryInfo);

        long availMb = memoryInfo.availMem / (1024 * 1024);
        long totalMb = memoryInfo.totalMem / (1024 * 1024);

        return availMb + " MB available / " + totalMb + " MB" + (memoryInfo.lowMemory ? " (low memory)" : "");
    }

    private static String getHeapInfo() {
        Runtime runtime = Runtime.getRuntime();
        long usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        long maxMb = runtime.maxMemory() / (1024 * 1024);

        return usedMb + " MB used / " + maxMb + " MB";
    }

    /**
     * Only APIs available on the minimum SDK are used here. Newer API calls are
     * outlined by R8 into synthetic classes named after this class, and those names
     * collide with the different synthetic classes of other extensions that also
     * contain this class.
     */
    @SuppressWarnings("deprecation")
    private static String getInstalledVersion(Context context, String packageName) {
        PackageManager packageManager = context.getPackageManager();
        try {
            PackageInfo packageInfo = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? packageManager.getPackageInfo(packageName,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES))
                    : packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);

            String versionName = packageInfo.versionName != null ? packageInfo.versionName : "Unknown";
            String signatureHash = getSignatureHash(packageInfo.signatures);
            String signatureInfo = signatureHash != null ? ", sig: " + signatureHash : "";

            return versionName + " (" + packageInfo.versionCode + signatureInfo + ")";
        } catch (PackageManager.NameNotFoundException ex) {
            return "Not installed";
        }
    }

    /**
     * @return The first 16 hex characters of the SHA-256 digest of the first signature.
     */
    @Nullable
    private static String getSignatureHash(@Nullable Signature[] signatures) {
        if (signatures == null || signatures.length == 0 || signatures[0] == null) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            Logger.printException(() -> "getSignatureHash failure", ex);
            return null;
        }
    }
}
