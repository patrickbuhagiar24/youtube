package com.patrickbuhagiar.youtv;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebExtensionController;

import java.util.ArrayList;
import java.util.List;

/** Process-wide holder for GeckoRuntime and the built-in ad-block WebExtension. */
public class YouTVApplication extends Application {
    private static final String TAG = "YouTVApplication";
    public static final String ADBLOCK_EXTENSION_URI = "resource://android/assets/youtv-adblock/";
    public static final String ADBLOCK_EXTENSION_ID = "youtv-video-adblock@youtv.local";
    public static final String NATIVE_APP_NAME = "youtv";

    public interface ExtensionCallback {
        void onReady(@NonNull WebExtension extension);
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<ExtensionCallback> pendingCallbacks = new ArrayList<>();
    private GeckoRuntime geckoRuntime;
    private WebExtension adBlockerExtension;
    private boolean installInFlight;

    @NonNull
    public synchronized GeckoRuntime getGeckoRuntime() {
        if (geckoRuntime == null) {
            ContentBlocking.Settings contentBlocking = new ContentBlocking.Settings.Builder()
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                    .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
                    .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
                    .build();
            GeckoRuntimeSettings runtimeSettings = new GeckoRuntimeSettings.Builder()
                    .contentBlocking(contentBlocking)
                    .build();
            geckoRuntime = GeckoRuntime.create(this, runtimeSettings);
            configureExtensionPrompts(geckoRuntime.getWebExtensionController());
        }
        return geckoRuntime;
    }

    private void configureExtensionPrompts(@NonNull WebExtensionController controller) {
        controller.setPromptDelegate(new WebExtensionController.PromptDelegate() {
            @Nullable
            @Override
            public GeckoResult<AllowOrDeny> onUpdatePrompt(
                    @NonNull WebExtension updatedExtension,
                    @NonNull String[] newPermissions,
                    @NonNull String[] newOrigins,
                    @NonNull String[] newDataCollectionPermissions) {
                if (ADBLOCK_EXTENSION_ID.equals(updatedExtension.id)) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
        });
    }

    public void ensureAdBlockerExtension(@NonNull ExtensionCallback callback) {
        WebExtension cached;
        synchronized (this) {
            cached = adBlockerExtension;
            if (cached == null) {
                pendingCallbacks.add(callback);
                if (installInFlight) {
                    return;
                }
                installInFlight = true;
            }
        }

        if (cached != null) {
            postOnMain(() -> callback.onReady(cached));
            return;
        }

        GeckoRuntime runtime = getGeckoRuntime();
        WebExtensionController controller = runtime.getWebExtensionController();
        controller.ensureBuiltIn(ADBLOCK_EXTENSION_URI, ADBLOCK_EXTENSION_ID).accept(
                extension -> {
                    List<ExtensionCallback> callbacksToNotify;
                    synchronized (this) {
                        installInFlight = false;
                        adBlockerExtension = extension;
                        callbacksToNotify = new ArrayList<>(pendingCallbacks);
                        pendingCallbacks.clear();
                    }
                    if (extension != null) {
                        Log.i(TAG, "Built-in extension ready: " + extension.id);
                        postOnMain(() -> {
                            for (ExtensionCallback pending : callbacksToNotify) {
                                pending.onReady(extension);
                            }
                        });
                    } else {
                        Log.w(TAG, "ensureBuiltIn completed with null extension");
                    }
                },
                error -> {
                    synchronized (this) {
                        installInFlight = false;
                        pendingCallbacks.clear();
                    }
                    Log.e(TAG, "Failed to install built-in ad-blocker extension; relying on Gecko ETP.", error);
                }
        );
    }

    private void postOnMain(@NonNull Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }
}
