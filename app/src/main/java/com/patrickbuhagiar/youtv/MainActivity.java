package com.patrickbuhagiar.youtv;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebRequestError;

import java.util.List;

/** Full-screen, YouTube-only TV shell driven by the remote and YouTube's own UI. */
public class MainActivity extends AppCompatActivity {
    private static final String TAG = "YouTVMainActivity";
    private static final String MESSAGE_TYPE_DRAWER_STATE = "drawerState";
    private static final String MESSAGE_TYPE_CLOSE_DRAWER = "closeDrawer";

    private YouTVApplication app;
    private GeckoRuntime geckoRuntime;
    private GeckoView geckoView;
    private GeckoSession geckoSession;
    private ProgressBar loadingIndicator;
    private View errorOverlay;
    private TextView errorTitle;
    private TextView errorMessage;
    private Button retryButton;

    private WebExtension adBlockerExtension;
    private WebExtension.Port contentPort;
    private OnBackPressedCallback backPressedCallback;

    private boolean canGoBack;
    private boolean videoFullscreen;
    private boolean recommendationsOpen;
    private boolean errorOverlayVisible;
    private boolean isResumed;
    private boolean needsReloadOnResume;
    private String lastUri = UrlPolicy.YOUTUBE_HOME_URL;
    private String lastFailedUri;

    private final WebExtension.PortDelegate portDelegate = new WebExtension.PortDelegate() {
        @Override
        public void onPortMessage(@NonNull Object message, @NonNull WebExtension.Port port) {
            handleExtensionMessage(message);
        }

        @Override
        public void onDisconnect(@NonNull WebExtension.Port port) {
            if (contentPort == port) {
                contentPort = null;
                recommendationsOpen = false;
                updateBackCallbackState();
            }
        }
    };

    private final WebExtension.MessageDelegate messageDelegate = new WebExtension.MessageDelegate() {
        @Nullable
        @Override
        public GeckoResult<Object> onMessage(
                @NonNull String nativeApp,
                @NonNull Object message,
                @NonNull WebExtension.MessageSender sender) {
            if (YouTVApplication.NATIVE_APP_NAME.equals(nativeApp)) {
                handleExtensionMessage(message);
            }
            return null;
        }

        @Override
        public void onConnect(@NonNull WebExtension.Port port) {
            if (!YouTVApplication.NATIVE_APP_NAME.equals(port.name)) {
                return;
            }
            if (port.sender.environmentType != WebExtension.MessageSender.ENV_TYPE_CONTENT_SCRIPT) {
                return;
            }
            contentPort = port;
            contentPort.setDelegate(portDelegate);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        app = (YouTVApplication) getApplication();
        geckoRuntime = app.getGeckoRuntime();

        geckoView = findViewById(R.id.gecko_view);
        loadingIndicator = findViewById(R.id.loading_indicator);
        errorOverlay = findViewById(R.id.error_overlay);
        errorTitle = findViewById(R.id.error_title);
        errorMessage = findViewById(R.id.error_message);
        retryButton = findViewById(R.id.retry_button);
        Button homeButton = findViewById(R.id.home_button);

        geckoView.setFocusable(true);
        geckoView.setFocusableInTouchMode(true);

        retryButton.setOnClickListener(v -> reloadAfterError());
        homeButton.setOnClickListener(v -> loadUrl(UrlPolicy.YOUTUBE_HOME_URL));

        backPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backPressedCallback);

        applyImmersiveMode();
        createAndAttachSession();

        // Start YouTube immediately; extension setup must not block first paint.
        loadUrl(UrlPolicy.YOUTUBE_HOME_URL);
        app.ensureAdBlockerExtension(extension -> {
            if (isFinishing() || isDestroyed()) return;
            adBlockerExtension = extension;
            bindExtensionMessaging();
        });
    }

    private void createAndAttachSession() {
        releaseCurrentSession();
        geckoSession = new GeckoSession();
        geckoSession.open(geckoRuntime);
        geckoSession.getSettings().setUseTrackingProtection(true);
        configureSession(geckoSession);
        geckoView.setSession(geckoSession);
        bindExtensionMessaging();
    }

    private void releaseCurrentSession() {
        if (contentPort != null) {
            try {
                contentPort.disconnect();
            } catch (RuntimeException ignored) {
                // Port may already be closed after a crash or navigation.
            }
            contentPort = null;
        }
        if (geckoSession != null) {
            if (adBlockerExtension != null && geckoSession.isOpen()) {
                geckoSession.getWebExtensionController().setMessageDelegate(
                        adBlockerExtension, null, YouTVApplication.NATIVE_APP_NAME);
            }
            if (geckoSession.isOpen()) {
                geckoSession.close();
            }
            geckoSession = null;
        }
        canGoBack = false;
        videoFullscreen = false;
        recommendationsOpen = false;
        updateBackCallbackState();
    }

    private void bindExtensionMessaging() {
        if (geckoSession == null || adBlockerExtension == null) return;
        geckoSession.getWebExtensionController().setMessageDelegate(
                adBlockerExtension, messageDelegate, YouTVApplication.NATIVE_APP_NAME);
    }

    private void configureSession(@NonNull GeckoSession session) {
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onCanGoBack(@NonNull GeckoSession s, boolean value) {
                canGoBack = value;
                updateBackCallbackState();
            }

            @Override
            public void onLocationChange(
                    @NonNull GeckoSession s,
                    @Nullable String url,
                    @NonNull List<GeckoSession.PermissionDelegate.ContentPermission> perms,
                    @NonNull Boolean hasUserGesture) {
                if (url != null && UrlPolicy.isHttpOrHttps(url)) {
                    lastUri = url;
                }
            }

            @Nullable
            @Override
            public GeckoResult<AllowOrDeny> onLoadRequest(
                    @NonNull GeckoSession s,
                    @NonNull GeckoSession.NavigationDelegate.LoadRequest request) {
                boolean opensNewWindow = request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW;
                UrlPolicy.Action action = UrlPolicy.classifyNavigation(request.uri, opensNewWindow);
                switch (action) {
                    case LOAD_IN_CURRENT_SESSION:
                        s.loadUri(request.uri);
                        return GeckoResult.fromValue(AllowOrDeny.DENY);
                    case OPEN_EXTERNAL:
                        openExternally(request.uri);
                        return GeckoResult.fromValue(AllowOrDeny.DENY);
                    case DENY:
                        Log.w(TAG, "Blocked unsupported navigation target: " + request.uri);
                        return GeckoResult.fromValue(AllowOrDeny.DENY);
                    case ALLOW:
                    default:
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
            }

            @Nullable
            @Override
            public GeckoResult<GeckoSession> onNewSession(@NonNull GeckoSession s, @NonNull String uri) {
                // TARGET_WINDOW_NEW links are handled inside onLoadRequest.
                return null;
            }

            @Nullable
            @Override
            public GeckoResult<String> onLoadError(
                    @NonNull GeckoSession s,
                    @Nullable String uri,
                    @NonNull WebRequestError error) {
                Log.w(TAG, "Load error category=" + error.category + " code=" + error.code + " uri=" + uri);
                lastFailedUri = (uri != null && UrlPolicy.isHttpOrHttps(uri)) ? uri : lastUri;
                showErrorOverlay(
                        getString(R.string.error_title_load),
                        resolveLoadErrorMessage(error)
                );
                return GeckoResult.fromValue(null);
            }
        });

        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(@NonNull GeckoSession s, boolean fullScreen) {
                videoFullscreen = fullScreen;
                updateBackCallbackState();
                applyImmersiveMode();
            }

            @Override
            public void onCrash(@NonNull GeckoSession s) {
                Log.e(TAG, "Gecko content process crashed; recreating session.");
                lastFailedUri = lastUri;
                needsReloadOnResume = false;
                createAndAttachSession();
                showErrorOverlay(
                        getString(R.string.error_title_crash),
                        getString(R.string.error_message_crash)
                );
            }

            @Override
            public void onKill(@NonNull GeckoSession s) {
                Log.w(TAG, "Gecko content process killed; recreating session.");
                String restoreUrl = lastUri != null ? lastUri : UrlPolicy.YOUTUBE_HOME_URL;
                createAndAttachSession();
                if (isResumed) {
                    loadUrl(restoreUrl);
                } else {
                    lastUri = restoreUrl;
                    needsReloadOnResume = true;
                }
            }
        });

        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(@NonNull GeckoSession s, @NonNull String url) {
                if (UrlPolicy.isHttpOrHttps(url)) {
                    recommendationsOpen = false;
                    updateBackCallbackState();
                    hideErrorOverlay();
                    loadingIndicator.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onProgressChange(@NonNull GeckoSession s, int progress) {
                if (progress >= 100) {
                    loadingIndicator.setVisibility(View.GONE);
                }
            }

            @Override
            public void onPageStop(@NonNull GeckoSession s, boolean success) {
                loadingIndicator.setVisibility(View.GONE);
                if (success && !errorOverlayVisible) {
                    geckoView.requestFocus();
                }
            }
        });
    }

    private void handleExtensionMessage(@NonNull Object message) {
        if (!(message instanceof JSONObject)) return;
        JSONObject json = (JSONObject) message;
        String type = json.optString("type", "");
        if (MESSAGE_TYPE_DRAWER_STATE.equals(type)) {
            recommendationsOpen = json.optBoolean("open", false);
            updateBackCallbackState();
        }
    }

    private void closeDrawerFromNative() {
        if (contentPort != null) {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", MESSAGE_TYPE_CLOSE_DRAWER);
                contentPort.postMessage(payload);
                return;
            } catch (JSONException | RuntimeException err) {
                Log.w(TAG, "Failed to send closeDrawer message; falling back to Escape key.", err);
                contentPort = null;
            }
        }
        dispatchEscapeToYouTube();
    }

    private void loadUrl(@NonNull String url) {
        hideErrorOverlay();
        loadingIndicator.setVisibility(View.VISIBLE);
        needsReloadOnResume = false;
        lastFailedUri = null;
        lastUri = url;
        if (geckoSession == null || !geckoSession.isOpen()) {
            createAndAttachSession();
        }
        geckoSession.loadUri(url);
    }

    private void reloadAfterError() {
        String target = (lastFailedUri != null && UrlPolicy.isHttpOrHttps(lastFailedUri))
                ? lastFailedUri
                : UrlPolicy.YOUTUBE_HOME_URL;
        loadUrl(target);
    }

    private void showErrorOverlay(@NonNull String title, @NonNull String message) {
        recommendationsOpen = false;
        if (videoFullscreen && geckoSession != null && geckoSession.isOpen()) {
            geckoSession.exitFullScreen();
        }
        videoFullscreen = false;
        loadingIndicator.setVisibility(View.GONE);
        errorTitle.setText(title);
        errorMessage.setText(message);
        errorOverlay.setVisibility(View.VISIBLE);
        errorOverlayVisible = true;
        updateBackCallbackState();
        retryButton.requestFocus();
    }

    private void hideErrorOverlay() {
        if (!errorOverlayVisible && errorOverlay.getVisibility() == View.GONE) return;
        errorOverlay.setVisibility(View.GONE);
        errorOverlayVisible = false;
        updateBackCallbackState();
    }

    private String resolveLoadErrorMessage(@NonNull WebRequestError error) {
        switch (error.category) {
            case WebRequestError.ERROR_CATEGORY_NETWORK:
            case WebRequestError.ERROR_CATEGORY_PROXY:
                return getString(R.string.error_message_network);
            case WebRequestError.ERROR_CATEGORY_SECURITY:
            case WebRequestError.ERROR_CATEGORY_SAFEBROWSING:
                return getString(R.string.error_message_security);
            default:
                return getString(R.string.error_message_generic);
        }
    }

    private void openExternally(@NonNull String rawUri) {
        if (!UrlPolicy.isSafeExternalUri(rawUri)) return;
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(rawUri));
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException err) {
            Log.w(TAG, "No external browser available for URI: " + rawUri);
        }
    }

    private void applyImmersiveMode() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void updateBackCallbackState() {
        if (backPressedCallback != null) {
            backPressedCallback.setEnabled(recommendationsOpen || videoFullscreen || canGoBack);
        }
    }

    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK && shouldInterceptBack()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                handleBackNavigation();
            }
            // Consume both ACTION_DOWN and ACTION_UP to avoid double handling or dangling events.
            return true;
        }
        if (geckoView != null && !errorOverlayVisible && isMediaKey(keyCode)) {
            geckoView.dispatchKeyEvent(event);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean shouldInterceptBack() {
        return recommendationsOpen || videoFullscreen || canGoBack;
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

    private void handleBackNavigation() {
        if (recommendationsOpen) {
            closeDrawerFromNative();
            return;
        }
        if (videoFullscreen && geckoSession != null) {
            geckoSession.exitFullScreen();
            videoFullscreen = false;
            updateBackCallbackState();
            return;
        }
        if (canGoBack && geckoSession != null) {
            hideErrorOverlay();
            geckoSession.goBack();
            return;
        }
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumed = true;
        if (geckoSession != null && geckoSession.isOpen()) {
            geckoSession.setActive(true);
        }
        if (needsReloadOnResume) {
            needsReloadOnResume = false;
            loadUrl(lastUri != null ? lastUri : UrlPolicy.YOUTUBE_HOME_URL);
        }
        applyImmersiveMode();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override
    protected void onPause() {
        isResumed = false;
        if (geckoSession != null && geckoSession.isOpen()) {
            geckoSession.setActive(false);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        releaseCurrentSession();
        super.onDestroy();
    }
}
