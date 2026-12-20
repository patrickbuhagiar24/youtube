package com.patrickbuhagiar.tvplayer;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtensionController;

/** Full-screen, YouTube-only TV shell driven by the remote and YouTube's own UI. */
public class MainActivity extends Activity {
    private static final String YOUTUBE_TV_URL = "https://www.youtube.com/tv";
    private static final String ADBLOCK_EXTENSION_URI = "resource://android/assets/youtv-adblock/";
    private static final String ADBLOCK_EXTENSION_ID = "youtv-video-adblock@youtv.local";
    private static final String DRAWER_TITLE_MARKER = "__YOUTV_VIDEO_LIST_OPEN__ ";
    private GeckoView geckoView;
    private GeckoRuntime geckoRuntime;
    private GeckoSession geckoSession;
    private WebExtensionController extensionController;
    private boolean canGoBack;
    private boolean videoFullscreen;
    private boolean recommendationsOpen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().getDecorView().setBackgroundColor(Color.BLACK);

        ContentBlocking.Settings contentBlocking = new ContentBlocking.Settings.Builder()
                .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
                .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
                .build();
        GeckoRuntimeSettings runtimeSettings = new GeckoRuntimeSettings.Builder()
                .contentBlocking(contentBlocking)
                .build();

        geckoRuntime = GeckoRuntime.create(getApplicationContext(), runtimeSettings);
        extensionController = geckoRuntime.getWebExtensionController();
        geckoSession = new GeckoSession();
        geckoSession.open(geckoRuntime);
        geckoSession.getSettings().setUseTrackingProtection(true);
        configureSession();

        geckoView = new GeckoView(this);
        geckoView.setFocusable(true);
        geckoView.setFocusableInTouchMode(true);
        geckoView.setBackgroundColor(Color.BLACK);
        geckoView.setSession(geckoSession);
        setContentView(geckoView);

        applyImmersiveMode();
        installAdBlocker(() -> geckoSession.loadUri(YOUTUBE_TV_URL));
    }

    private void configureSession() {
        geckoSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onCanGoBack(GeckoSession session, boolean value) {
                canGoBack = value;
            }
        });

        geckoSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onTitleChange(GeckoSession session, String title) {
                recommendationsOpen = title != null && title.startsWith(DRAWER_TITLE_MARKER);
            }

            @Override
            public void onFullScreen(GeckoSession session, boolean fullScreen) {
                videoFullscreen = fullScreen;
                applyImmersiveMode();
            }
        });

        geckoSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStop(GeckoSession session, boolean success) {
                if (success) geckoView.requestFocus();
            }
        });
    }

    private void installAdBlocker(Runnable afterInstall) {
        if (extensionController == null) {
            afterInstall.run();
            return;
        }
        extensionController.ensureBuiltIn(ADBLOCK_EXTENSION_URI, ADBLOCK_EXTENSION_ID).accept(extension -> {
            // Load YouTube only after the built-in filter extension is ready.
            afterInstall.run();
        }, error -> {
            // Gecko's built-in Enhanced Tracking Protection remains enabled if filters fail to install.
            afterInstall.run();
        });
    }

    private void applyImmersiveMode() {
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            return handleBackKey();
        }
        if (geckoView != null && isMediaKey(event.getKeyCode())) {
            geckoView.dispatchKeyEvent(event);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isMediaKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_STOP
                || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
                || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
                || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT
                || keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
    }

    private void dispatchEscapeToYouTube() {
        if (geckoView == null) return;
        geckoView.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE));
        geckoView.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE));
    }

    private boolean handleBackKey() {
        if (recommendationsOpen) {
            dispatchEscapeToYouTube();
            return true;
        }
        if (videoFullscreen) {
            geckoSession.exitFullScreen();
            videoFullscreen = false;
            return true;
        }
        if (canGoBack) {
            geckoSession.goBack();
            return true;
        }
        super.onBackPressed();
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (geckoSession != null) geckoSession.setActive(true);
        applyImmersiveMode();
    }

    @Override
    protected void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override
    protected void onPause() {
        if (geckoSession != null) geckoSession.setActive(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (geckoSession != null) geckoSession.close();
        super.onDestroy();
    }
}
