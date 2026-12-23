package com.patrickbuhagiar.youtv;

import android.app.Application;

import androidx.annotation.NonNull;

import org.mozilla.geckoview.GeckoRuntime;

/** Small process-wide GeckoRuntime holder. No add-ons or background filter lists are loaded. */
public class YouTVApplication extends Application {
    private GeckoRuntime geckoRuntime;

    @NonNull
    public synchronized GeckoRuntime getGeckoRuntime() {
        if (geckoRuntime == null) {
            // Keep the runtime defaults: less startup work and no custom tracking filter that
            // could interfere with Google account sign-in or YouTube session cookies.
            geckoRuntime = GeckoRuntime.create(this);
        }
        return geckoRuntime;
    }
}
