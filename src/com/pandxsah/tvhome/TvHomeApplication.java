package com.pandxsah.tvhome;

/** Recover interrupted restores before any activity, service, or receiver reads settings. */
public final class TvHomeApplication extends android.app.Application {
    /** The TV Home activity currently in front (launcher, settings, editor...), or null. */
    static volatile android.app.Activity top;

    @Override public void onCreate() {
        super.onCreate();
        try {
            SettingsBackup.recoverPending(this);
        } catch (Exception e) {
            android.util.Log.e("TVHome", "Settings recovery remains pending", e);
            android.widget.Toast.makeText(this, "TV Home settings recovery needs free storage. Please retry.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
        registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(android.app.Activity a) { top = a; }
            @Override public void onActivityPaused(android.app.Activity a) { if (top == a) top = null; }
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityStarted(android.app.Activity a) { }
            @Override public void onActivityStopped(android.app.Activity a) { }
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(android.app.Activity a) { if (top == a) top = null; }
        });
        PhoneRemote.ensure(this);
        Doorbell.ensure(this);
    }
}
