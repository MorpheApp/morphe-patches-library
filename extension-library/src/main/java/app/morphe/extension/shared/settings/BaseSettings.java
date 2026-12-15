package app.morphe.extension.shared.settings;

import static app.morphe.extension.shared.settings.Setting.ImportExport.EXCLUDE;
import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.settings.Setting.parentNot;

import app.morphe.extension.shared.Logger;

/**
 * Settings shared across multiple apps.
 * <p>
 * To ensure this class is loaded when the UI is created, app specific setting bundles should extend
 * or reference this class.
 */
public class BaseSettings {
    /**
     * Use {@link Logger#isDebugEnabled()} or {@link Logger#isVerboseEnabled()} to check if logging is enabled.
     */
    public static final EnumSetting<DebugLevel> DEBUG_LEVEL = new EnumSetting<>("morphe_debug_level", DebugLevel.DISABLED);
    public static final BooleanSetting DEBUG_STACKTRACE = new BooleanSetting("morphe_debug_stacktrace", FALSE, parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final BooleanSetting DEBUG_TOAST_ON_ERROR = new BooleanSetting("morphe_debug_toast_on_error", TRUE, "morphe_debug_toast_on_error_user_dialog_message");

    public static final EnumSetting<AppLanguage> MORPHE_LANGUAGE = new EnumSetting<>("morphe_language", AppLanguage.DEFAULT, true, "morphe_language_user_dialog_message");

    /** The first time the app was launched with no previous app data (either a clean install, or after wiping app data). */
    public static final LongSetting FIRST_TIME_APP_LAUNCHED = new LongSetting("morphe_last_time_app_was_launched", -1L, false, EXCLUDE);

    static {
        final long now = System.currentTimeMillis();

        if (FIRST_TIME_APP_LAUNCHED.get() < 0) {
            Logger.printInfo(() -> "First launch of installation with no prior app data");
            FIRST_TIME_APP_LAUNCHED.save(now);
        }
    }
}
