package com.patrickbuhagiar.youtv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import android.util.LruCache;

/** Remote-friendly YouTube search, account subscriptions, and official embedded playback. */
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(9, 11, 16);
    private static final int SURFACE = Color.rgb(22, 26, 35);
    private static final int SURFACE_FOCUS = Color.rgb(35, 41, 53);
    private static final int TEXT = Color.rgb(246, 247, 250);
    private static final int MUTED = Color.rgb(166, 175, 190);
    private static final int RED = Color.rgb(255, 79, 72);
    private static final int GOLD = Color.rgb(255, 207, 111);
    private static final int REQUEST_IMPORT_OAUTH_CLIENT_JSON = 1001;

    private enum Screen { HOME, SETTINGS, AUTHORIZATION, PLAYER }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(3);
    private final AtomicBoolean authCancelled = new AtomicBoolean(false);
    private final LruCache<String, Bitmap> thumbnailCache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount());
        }
    };

    private Screen screen = Screen.HOME;
    private String notice = "";
    private String lastQuery = "";
    private boolean loading;
    private boolean showingSubscriptions;
    private long dataRequestId;
    private List<YouTubeApi.Video> videos = new ArrayList<>();
    private List<YouTubeApi.Channel> channels = new ArrayList<>();

    private EditText searchField;
    private EditText apiKeyField;
    private EditText clientIdField;
    private TextView settingsMessage;
    private WebView activeWebView;
    private LinearLayout playerRoot;
    private LinearLayout playerBar;
    private FrameLayout videoSlot;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (AppPreferences.apiKey(this).isEmpty()) {
            notice = "Add your YouTube Data API key in Settings to search videos.";
        }
        renderHome();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (activeWebView != null) activeWebView.onResume();
    }

    @Override
    protected void onPause() {
        if (activeWebView != null) activeWebView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        authCancelled.set(true);
        dataRequestId++;
        destroyPlayer();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT_OAUTH_CLIENT_JSON) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (screen == Screen.SETTINGS && settingsMessage != null) {
                settingsMessage.setText("OAuth client file selection cancelled.");
            }
            return;
        }

        Uri selectedFile = data.getData();
        if (settingsMessage != null) settingsMessage.setText("Reading OAuth client JSON…");
        ioExecutor.execute(() -> {
            String clientId = null;
            String error = null;
            try {
                clientId = OAuthClientConfig.readClientId(getContentResolver(), selectedFile);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }

            String importedClientId = clientId;
            String importError = error;
            mainHandler.post(() -> {
                if (isFinishing() || screen != Screen.SETTINGS || clientIdField == null) return;
                if (importError != null) {
                    if (settingsMessage != null) settingsMessage.setText(importError);
                    return;
                }
                clientIdField.setText(importedClientId);
                if (settingsMessage != null) {
                    settingsMessage.setText("OAuth client ID loaded. Save settings to use it.");
                }
            });
        });
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            hideCustomView();
            return;
        }
        if (screen == Screen.AUTHORIZATION) {
            authCancelled.set(true);
            renderSettings("Sign-in cancelled.");
        } else if (screen == Screen.PLAYER) {
            returnToHome("Playback closed.");
        } else if (screen == Screen.SETTINGS) {
            renderHome();
        } else {
            super.onBackPressed();
        }
    }

    private void renderHome() {
        screen = Screen.HOME;
        LinearLayout root = pageRoot();

        LinearLayout header = horizontal();
        TextView brand = text("YOUTV", 27, TEXT, true);
        header.addView(brand, new LinearLayout.LayoutParams(0, dp(48), 1f));
        header.addView(button("Settings", SURFACE, this::renderSettings),
                new LinearLayout.LayoutParams(dp(130), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        TextView tagline = text("A simple YouTube player for your TV", 17, MUTED, false);
        root.addView(tagline, margins(-1, -2, 0, 2, 0, 18));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView searchLabel = text("FIND SOMETHING TO WATCH", 13, MUTED, true);
        searchLabel.setLetterSpacing(0.08f);
        content.addView(searchLabel, margins(-1, -2, 0, 10, 0, 8));

        LinearLayout searchRow = horizontal();
        searchField = new EditText(this);
        searchField.setSingleLine(true);
        searchField.setTextSize(17);
        searchField.setTextColor(TEXT);
        searchField.setHintTextColor(MUTED);
        searchField.setHint("Search videos on YouTube");
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        searchField.setPadding(dp(16), dp(10), dp(16), dp(10));
        searchField.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        searchField.setText(lastQuery);
        searchField.setOnEditorActionListener((view, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                performSearch(searchField.getText().toString());
                return true;
            }
            return false;
        });
        searchRow.addView(searchField, new LinearLayout.LayoutParams(0, dp(56), 1f));
        searchRow.addView(button("Search", RED, () -> performSearch(searchField.getText().toString())),
                margins(dp(126), dp(56), 10, 0, 0, 0));
        content.addView(searchRow, margins(-1, -2, 0, 0, 0, 14));

        LinearLayout quickActions = horizontal();
        if (TokenStore.hasToken(this)) {
            quickActions.addView(button("My subscriptions", SURFACE,
                    this::loadSubscriptions), new LinearLayout.LayoutParams(dp(210), dp(48)));
            quickActions.addView(button("Google account connected", SURFACE,
                    this::renderSettings), margins(-2, dp(48), 10, 0, 0, 0));
        } else {
            quickActions.addView(button("Connect Google account", SURFACE,
                    this::renderSettings), new LinearLayout.LayoutParams(dp(230), dp(48)));
            quickActions.addView(button("My subscriptions", SURFACE,
                    () -> renderSettings("Connect your Google account first to load subscriptions.")),
                    margins(dp(190), dp(48), 10, 0, 0, 0));
        }
        content.addView(quickActions, margins(-1, -2, 0, 0, 0, 18));

        if (!notice.isEmpty()) {
            TextView noticeView = text(notice, 15, GOLD, false);
            noticeView.setPadding(dp(14), dp(12), dp(14), dp(12));
            noticeView.setBackground(rounded(Color.rgb(42, 34, 23), 10, 0, Color.TRANSPARENT));
            content.addView(noticeView, margins(-1, -2, 0, 0, 0, 18));
        }

        TextView section = text(showingSubscriptions ? "YOUR SUBSCRIPTIONS" : (lastQuery.isEmpty() ? "START WATCHING" : "SEARCH RESULTS"),
                13, MUTED, true);
        section.setLetterSpacing(0.08f);
        content.addView(section, margins(-1, -2, 0, 0, 0, 10));

        if (loading) {
            content.addView(text("Loading…", 17, TEXT, false), margins(-1, -2, 0, 8, 0, 8));
        } else if (showingSubscriptions) {
            if (channels.isEmpty()) {
                content.addView(text("No subscriptions were returned for this account.", 16, MUTED, false),
                        margins(-1, -2, 0, 6, 0, 12));
            } else {
                for (YouTubeApi.Channel channel : channels) addChannelCard(content, channel);
            }
        } else if (!videos.isEmpty()) {
            for (YouTubeApi.Video video : videos) addVideoCard(content, video);
        } else if (lastQuery.isEmpty()) {
            content.addView(text("Search for a video, or connect a Google account to browse your subscriptions.",
                    16, MUTED, false), margins(-1, -2, 0, 2, 0, 12));
        } else {
            content.addView(text("No videos found. Try another search.", 16, MUTED, false),
                    margins(-1, -2, 0, 2, 0, 12));
        }

        setContentView(root);
    }

    private void renderSettings() {
        renderSettings("");
    }

    private void renderSettings(String message) {
        screen = Screen.SETTINGS;
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(button("Back", SURFACE, this::renderHome),
                new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Settings", 26, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        titleParams.setMargins(dp(18), 0, 0, 0);
        header.addView(title, titleParams);
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView intro = text("Connect your own Google Cloud project", 20, TEXT, true);
        content.addView(intro, margins(-1, -2, 0, 4, 0, 8));
        TextView help = text("Youtv has no bundled API key or OAuth secret. Add your YouTube Data API v3 key and a Google OAuth client ID for TVs / limited-input devices. For a personal account, set the OAuth audience to External (testing) and add that account as a test user. Follow the project's Personal OAuth setup guide.",
                15, MUTED, false);
        help.setLineSpacing(dp(3), 1f);
        content.addView(help, margins(-1, -2, 0, 0, 0, 18));

        content.addView(text("YouTube Data API key", 15, TEXT, true), margins(-1, -2, 0, 0, 0, 7));
        apiKeyField = editField("AIza…", AppPreferences.apiKey(this));
        content.addView(apiKeyField, margins(-1, dp(54), 0, 0, 0, 16));

        content.addView(text("OAuth client ID (TV / limited-input device)", 15, TEXT, true),
                margins(-1, -2, 0, 0, 0, 7));
        clientIdField = editField("…apps.googleusercontent.com", AppPreferences.clientId(this));
        content.addView(clientIdField, margins(-1, dp(54), 0, 0, 0, 8));

        content.addView(button("Import OAuth client JSON", SURFACE, this::chooseOAuthClientJson),
                margins(dp(250), dp(48), 0, 0, 0, 12));
        TextView importHelp = text("Select a Google Cloud OAuth client JSON file. Youtv reads only the client ID; any client secret is ignored.",
                14, MUTED, false);
        importHelp.setLineSpacing(dp(2), 1f);
        content.addView(importHelp, margins(-1, -2, 0, 0, 0, 16));

        TextView security = text("Tokens are encrypted with Android Keystore on this device. The API key and client ID stay in app-private storage; never paste a client secret here.",
                14, MUTED, false);
        content.addView(security, margins(-1, -2, 0, 0, 0, 16));

        LinearLayout actions = horizontal();
        actions.addView(button("Save settings", RED, this::saveSettings),
                new LinearLayout.LayoutParams(dp(170), dp(50)));
        actions.addView(button("Sign in with Google", SURFACE, this::startGoogleSignIn),
                margins(dp(220), dp(50), 10, 0, 0, 0));
        content.addView(actions, margins(-1, -2, 0, 0, 0, 10));

        if (TokenStore.hasToken(this)) {
            TextView account = text("Google account is connected. You can load subscriptions from the home screen.",
                    15, MUTED, false);
            content.addView(account, margins(-1, -2, 0, 0, 0, 10));
            content.addView(button("Sign out on this device", SURFACE, this::signOut),
                    margins(dp(230), dp(48), 0, 0, 0, 12));
        }

        settingsMessage = text(message, 15, GOLD, false);
        settingsMessage.setLineSpacing(dp(2), 1f);
        content.addView(settingsMessage, margins(-1, -2, 0, 8, 0, 12));
        setContentView(root);
    }

    private EditText editField(String hint, String initialValue) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextSize(16);
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setPadding(dp(15), dp(10), dp(15), dp(10));
        field.setBackground(rounded(SURFACE, 10, 0, Color.TRANSPARENT));
        field.setText(initialValue);
        return field;
    }

    private void saveSettings() {
        if (apiKeyField == null || clientIdField == null) return;
        boolean saved = AppPreferences.save(this,
                apiKeyField.getText().toString(), clientIdField.getText().toString());
        if (saved) notice = "";
        if (settingsMessage != null) {
            settingsMessage.setText(saved ? "Settings saved on this device." : "Could not save settings. Please try again.");
        }
    }

    private void chooseOAuthClientJson() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Leave MIME type broad because some Android file providers report JSON as text/plain
        // or application/octet-stream. OAuthClientConfig validates the selected document.
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_IMPORT_OAUTH_CLIENT_JSON);
        } catch (ActivityNotFoundException exception) {
            if (settingsMessage != null) {
                settingsMessage.setText("No Android file picker is available on this device.");
            }
        }
    }

    private void signOut() {
        TokenStore.clear(this);
        dataRequestId++;
        loading = false;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        notice = "";
        authCancelled.set(true);
        renderSettings("Google account disconnected on this device.");
    }

    private void startGoogleSignIn() {
        saveSettings();
        String clientId = clientIdField == null ? "" : clientIdField.getText().toString().trim();
        if (clientId.isEmpty()) {
            if (settingsMessage != null) settingsMessage.setText("Enter the TV / limited-input OAuth client ID first.");
            if (clientIdField != null) clientIdField.requestFocus();
            return;
        }

        authCancelled.set(false);
        if (settingsMessage != null) settingsMessage.setText("Requesting a Google device sign-in code…");
        ioExecutor.execute(() -> {
            try {
                GoogleOAuth.DeviceCode code = GoogleOAuth.requestDeviceCode(clientId);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) renderAuthorization(code);
                });
                GoogleOAuth.Token token = GoogleOAuth.waitForToken(clientId, code, authCancelled);
                TokenStore.save(this, token);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) {
                        notice = "Google account connected. Your sign-in token is encrypted on this device.";
                        renderHome();
                    }
                });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception exception) {
                String error = friendlyError(exception);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) renderSettings(error);
                });
            }
        });
    }

    private void renderAuthorization(GoogleOAuth.DeviceCode code) {
        screen = Screen.AUTHORIZATION;
        LinearLayout root = pageRoot();
        root.addView(text("Connect Google account", 26, TEXT, true),
                margins(-1, -2, 0, 2, 0, 10));
        root.addView(text("On a phone or computer, open this address and enter the code below:",
                16, MUTED, false), margins(-1, -2, 0, 0, 0, 8));
        TextView url = text(code.verificationUrl, 18, TEXT, true);
        url.setTextIsSelectable(true);
        root.addView(url, margins(-1, -2, 0, 0, 0, 6));

        TextView codeText = text(code.userCode, 38, Color.WHITE, true);
        codeText.setGravity(Gravity.CENTER);
        codeText.setLetterSpacing(0.16f);
        codeText.setPadding(dp(18), dp(18), dp(18), dp(18));
        codeText.setBackground(rounded(SURFACE, 16, dp(2), RED));
        codeText.setTextIsSelectable(true);
        root.addView(codeText, margins(-1, dp(106), 0, 8, 0, 14));

        TextView waiting = text("Waiting for approval… This screen will update automatically. The code expires in about "
                + Math.max(1, code.expiresInSeconds / 60) + " minutes.", 15, MUTED, false);
        root.addView(waiting, margins(-1, -2, 0, 0, 0, 18));
        LinearLayout actions = horizontal();
        actions.addView(button("Open sign-in page", SURFACE, () -> openVerificationPage(code.verificationUrl)),
                new LinearLayout.LayoutParams(dp(210), dp(50)));
        actions.addView(button("Cancel", SURFACE, () -> {
            authCancelled.set(true);
            renderSettings("Sign-in cancelled.");
        }), margins(dp(130), dp(50), 10, 0, 0, 0));
        root.addView(actions, new LinearLayout.LayoutParams(-1, dp(52)));
        setContentView(root);
    }

    private void openVerificationPage(String address) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(address));
            startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, "No browser is available. Enter the URL on another device.", Toast.LENGTH_LONG).show();
        }
    }

    private void loadSubscriptions() {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before loading subscriptions.");
            return;
        }
        String clientId = AppPreferences.clientId(this);
        if (clientId.isEmpty()) {
            renderSettings("Add your OAuth client ID in Settings first.");
            return;
        }
        loading = true;
        showingSubscriptions = true;
        long requestId = ++dataRequestId;
        videos.clear();
        channels.clear();
        notice = "Loading subscriptions from your Google account…";
        renderHome();
        ioExecutor.execute(() -> {
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                List<YouTubeApi.Channel> result = YouTubeApi.subscriptions(accessToken);
                mainHandler.post(() -> {
                    if (requestId != dataRequestId) return;
                    channels = result;
                    loading = false;
                    notice = "";
                    if (screen == Screen.HOME) renderHome();
                });
            } catch (Exception exception) {
                String error = friendlyError(exception);
                mainHandler.post(() -> {
                    if (requestId != dataRequestId) return;
                    loading = false;
                    notice = error;
                    if (screen == Screen.HOME) renderHome();
                });
            }
        });
    }

    private void performSearch(String query) {
        performSearch(query, "");
    }

    private void performSearch(String query, String channelId) {
        long requestId = ++dataRequestId;
        loading = false;
        String cleaned = query == null ? "" : query.trim();
        if (cleaned.isEmpty()) {
            notice = "Type a video title, topic, or channel name to search.";
            renderHome();
            if (searchField != null) searchField.requestFocus();
            return;
        }
        String apiKey = AppPreferences.apiKey(this);
        if (apiKey.isEmpty()) {
            notice = "Add your YouTube Data API key in Settings to search.";
            renderSettings(notice);
            return;
        }
        lastQuery = cleaned;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        loading = true;
        notice = "Searching YouTube…";
        renderHome();
        ioExecutor.execute(() -> {
            try {
                List<YouTubeApi.Video> result = YouTubeApi.searchVideos(apiKey, cleaned, channelId);
                mainHandler.post(() -> {
                    if (requestId != dataRequestId) return;
                    videos = result;
                    loading = false;
                    notice = "";
                    if (screen == Screen.HOME) renderHome();
                });
            } catch (Exception exception) {
                String error = friendlyError(exception);
                mainHandler.post(() -> {
                    if (requestId != dataRequestId) return;
                    loading = false;
                    notice = error;
                    if (screen == Screen.HOME) renderHome();
                });
            }
        });
    }

    private void addVideoCard(LinearLayout content, YouTubeApi.Video video) {
        LinearLayout card = horizontal();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((view, hasFocus) ->
                view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 12,
                        hasFocus ? dp(2) : 0, hasFocus ? RED : Color.TRANSPARENT)));

        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setBackground(rounded(Color.rgb(39, 43, 53), 8, 0, Color.TRANSPARENT));
        thumbnail.setContentDescription("Thumbnail for " + video.title);
        card.addView(thumbnail, new LinearLayout.LayoutParams(dp(168), dp(95)));
        loadThumbnail(video.thumbnailUrl, thumbnail);

        LinearLayout details = vertical();
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(video.title, 16, TEXT, true);
        title.setMaxLines(2);
        TextView channel = text(video.channel, 13, MUTED, false);
        channel.setMaxLines(1);
        details.addView(title, margins(-1, -2, 0, 0, 0, 5));
        details.addView(channel, new LinearLayout.LayoutParams(-1, -2));
        card.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));
        card.setOnClickListener(view -> playVideo(video));
        content.addView(card, margins(-1, -2, 0, 0, 0, 9));
    }

    private void addChannelCard(LinearLayout content, YouTubeApi.Channel channel) {
        LinearLayout card = horizontal();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(14), dp(12));
        card.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        TextView initial = text(channel.title.isEmpty() ? "Y" : channel.title.substring(0, 1).toUpperCase(),
                20, RED, true);
        initial.setGravity(Gravity.CENTER);
        initial.setBackground(rounded(Color.rgb(43, 31, 34), 40, 0, Color.TRANSPARENT));
        card.addView(initial, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout details = vertical();
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(channel.title, 16, TEXT, true);
        title.setMaxLines(1);
        details.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView description = text(channel.description.isEmpty() ? "YouTube subscription" : channel.description,
                12, MUTED, false);
        description.setMaxLines(1);
        details.addView(description, margins(-1, -2, 0, 3, 0, 0));
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        detailsParams.setMargins(dp(14), 0, dp(14), 0);
        card.addView(details, detailsParams);
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((view, hasFocus) ->
                view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 12,
                        hasFocus ? dp(2) : 0, hasFocus ? RED : Color.TRANSPARENT)));
        card.setOnClickListener(view -> performSearch(channel.title, channel.id));
        content.addView(card, margins(-1, -2, 0, 0, 0, 9));
    }

    private void loadThumbnail(String address, ImageView target) {
        target.setTag(address);
        Bitmap cached = thumbnailCache.get(address);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        ioExecutor.execute(() -> {
            HttpURLConnection connection = null;
            Bitmap bitmap = null;
            try {
                connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(7000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("User-Agent", "Youtv/1.0 (Android TV)");
                if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    try (InputStream input = connection.getInputStream()) {
                        bitmap = BitmapFactory.decodeStream(input);
                    }
                }
            } catch (Exception ignored) {
                // A missing thumbnail should not block search results or playback.
            } finally {
                if (connection != null) connection.disconnect();
            }
            if (bitmap != null) {
                thumbnailCache.put(address, bitmap);
                Bitmap result = bitmap;
                mainHandler.post(() -> {
                    if (address.equals(target.getTag())) target.setImageBitmap(result);
                });
            }
        });
    }

    private void playVideo(YouTubeApi.Video video) {
        if (video.id == null || !video.id.matches("[A-Za-z0-9_-]{6,20}")) {
            Toast.makeText(this, "This video has an invalid ID.", Toast.LENGTH_SHORT).show();
            return;
        }
        screen = Screen.PLAYER;
        authCancelled.set(false);
        playerRoot = vertical();
        playerRoot.setBackgroundColor(Color.BLACK);
        playerBar = horizontal();
        playerBar.setGravity(Gravity.CENTER_VERTICAL);
        playerBar.setPadding(dp(18), dp(8), dp(18), dp(8));
        playerBar.setBackgroundColor(BG);
        playerBar.addView(button("Back to results", SURFACE,
                () -> returnToHome("Playback closed.")), new LinearLayout.LayoutParams(dp(176), dp(48)));
        TextView title = text(video.title, 16, TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams playerTitleParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        playerTitleParams.setMargins(dp(16), 0, 0, 0);
        playerBar.addView(title, playerTitleParams);
        playerRoot.addView(playerBar, new LinearLayout.LayoutParams(-1, dp(64)));

        videoSlot = new FrameLayout(this);
        videoSlot.setBackgroundColor(Color.BLACK);
        playerRoot.addView(videoSlot, new LinearLayout.LayoutParams(-1, 0, 1f));

        activeWebView = new WebView(this);
        activeWebView.setBackgroundColor(Color.BLACK);
        activeWebView.setFocusable(true);
        activeWebView.setFocusableInTouchMode(true);
        WebSettings webSettings = activeWebView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setMediaPlaybackRequiresUserGesture(false);
        webSettings.setSupportZoom(false);
        webSettings.setBuiltInZoomControls(false);
        webSettings.setAllowFileAccess(false);
        webSettings.setAllowContentAccess(false);
        webSettings.setJavaScriptCanOpenWindowsAutomatically(false);
        webSettings.setSupportMultipleWindows(false);
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (android.os.Build.VERSION.SDK_INT >= 26) webSettings.setSafeBrowsingEnabled(true);
        activeWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (request.isForMainFrame()) {
                    mainHandler.post(() -> Toast.makeText(MainActivity.this,
                            "Could not load the YouTube player. Check the network and WebView version.",
                            Toast.LENGTH_LONG).show());
                }
            }
        });
        activeWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                playerBar.setVisibility(View.GONE);
                videoSlot.removeAllViews();
                videoSlot.addView(view, new FrameLayout.LayoutParams(-1, -1));
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            @Override
            public void onHideCustomView() {
                closeCustomView(false);
            }
        });
        videoSlot.addView(activeWebView, new FrameLayout.LayoutParams(-1, -1));
        setContentView(playerRoot);
        String html = "<!doctype html><html><head>"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"
                + "<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}iframe{border:0}</style>"
                + "</head><body><iframe title=\"YouTube video player\" width=\"100%\" height=\"100%\" "
                + "src=\"https://www.youtube-nocookie.com/embed/" + video.id
                + "?autoplay=1&amp;controls=1&amp;playsinline=1&amp;rel=0\" "
                + "allow=\"accelerometer; autoplay; encrypted-media; gyroscope; picture-in-picture; fullscreen\" "
                + "referrerpolicy=\"strict-origin-when-cross-origin\" allowfullscreen></iframe></body></html>";
        activeWebView.loadDataWithBaseURL("https://www.youtube-nocookie.com/", html,
                "text/html", "UTF-8", null);
    }

    private void hideCustomView() {
        closeCustomView(true);
    }

    private void closeCustomView(boolean notifyPage) {
        if (customView == null) return;
        if (videoSlot != null) {
            videoSlot.removeAllViews();
            if (activeWebView != null) videoSlot.addView(activeWebView, new FrameLayout.LayoutParams(-1, -1));
        }
        customView = null;
        WebChromeClient.CustomViewCallback callback = customViewCallback;
        customViewCallback = null;
        if (playerBar != null) playerBar.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(0);
        if (notifyPage && callback != null) callback.onCustomViewHidden();
    }

    private void returnToHome(String message) {
        if (customView != null) hideCustomView();
        destroyPlayer();
        notice = message;
        renderHome();
    }

    private void destroyPlayer() {
        if (activeWebView != null) {
            activeWebView.stopLoading();
            activeWebView.loadUrl("about:blank");
            if (videoSlot != null) videoSlot.removeView(activeWebView);
            activeWebView.removeAllViews();
            activeWebView.destroy();
            activeWebView = null;
        }
        playerRoot = null;
        playerBar = null;
        videoSlot = null;
        customView = null;
        customViewCallback = null;
    }

    private String friendlyError(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.trim().isEmpty()) return "Request failed. Check the network and project setup.";
        return message;
    }

    private LinearLayout pageRoot() {
        LinearLayout root = vertical();
        root.setBackgroundColor(BG);
        root.setPadding(dp(28), dp(18), dp(28), dp(18));
        return root;
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value == null ? "" : value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setIncludeFontPadding(true);
        return view;
    }

    private TextView button(String label, int color, Runnable action) {
        TextView view = text(label, 15, TEXT, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(13), dp(8), dp(13), dp(8));
        view.setBackground(rounded(color, 11, 0, Color.TRANSPARENT));
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setClickable(true);
        view.setOnFocusChangeListener((target, hasFocus) -> {
            int base = color == RED ? RED : (hasFocus ? SURFACE_FOCUS : color);
            target.setBackground(rounded(base, 11, hasFocus ? dp(2) : 0,
                    hasFocus ? Color.WHITE : Color.TRANSPARENT));
            target.setScaleX(hasFocus ? 1.02f : 1f);
            target.setScaleY(hasFocus ? 1.02f : 1f);
        });
        view.setOnClickListener(target -> action.run());
        return view;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) drawable.setStroke(dp(strokeWidthDp), strokeColor);
        return drawable;
    }

    private LinearLayout.LayoutParams margins(int width, int height,
                                              int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
