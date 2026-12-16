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
import android.text.format.DateUtils;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import android.util.LruCache;

/** Remote-friendly YouTube search, subscription uploads, local Watch Later, and playback. */
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(9, 11, 16);
    private static final int SURFACE = Color.rgb(22, 26, 35);
    private static final int SURFACE_FOCUS = Color.rgb(35, 41, 53);
    private static final int TEXT = Color.rgb(246, 247, 250);
    private static final int MUTED = Color.rgb(166, 175, 190);
    private static final int RED = Color.rgb(255, 79, 72);
    private static final int GOLD = Color.rgb(255, 207, 111);
    private static final int REQUEST_IMPORT_CREDENTIALS_JSON = 1001;

    private enum Screen {
        HOME, WATCH_LATER, PLAYLISTS, PLAYLIST_ITEMS, PLAYLIST_PICKER,
        PLAYLIST_CREATE, SETTINGS, AUTHORIZATION, PLAYER
    }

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
    private Screen screenBeforePlayer = Screen.HOME;
    private Screen screenBeforePlaylistPicker = Screen.HOME;
    private Screen screenBeforePlaylistCreate = Screen.PLAYLISTS;
    private Screen screenBeforeAuthorization = Screen.SETTINGS;
    private Runnable playlistAuthorizationAction;
    private boolean authorizationUsesPlaylistScope;
    private String notice = "";
    private String lastQuery = "";
    private boolean loading;
    private boolean showingSubscriptions;
    private long dataRequestId;
    private List<YouTubeApi.Video> videos = new ArrayList<>();
    private List<YouTubeApi.Channel> channels = new ArrayList<>();
    private List<YouTubeApi.Video> latestSubscriptionVideos = new ArrayList<>();
    private String subscriptionFeedNextPageToken = "";
    private long subscriptionFeedLastUpdatedMs;
    private boolean subscriptionFeedLoading;
    private boolean subscriptionFeedLoadingMore;
    private boolean subscriptionFeedLoaded;
    private boolean subscriptionFeedCacheRestored;
    private long subscriptionFeedRequestId;
    private String subscriptionFeedError = "";
    private List<YouTubeApi.Video> watchLaterVideos = new ArrayList<>();
    private final Set<String> watchLaterVideoIds = new HashSet<>();
    private List<YouTubeApi.Playlist> accountPlaylists = new ArrayList<>();
    private boolean accountPlaylistsLoaded;
    private boolean accountPlaylistsLoading;
    private boolean accountPlaylistsLoadingMore;
    private String accountPlaylistsNextPageToken = "";
    private String accountPlaylistsError = "";
    private long accountPlaylistsRequestId;
    private YouTubeApi.Playlist selectedPlaylist;
    private List<YouTubeApi.Video> selectedPlaylistVideos = new ArrayList<>();
    private boolean selectedPlaylistLoaded;
    private boolean selectedPlaylistLoading;
    private boolean selectedPlaylistLoadingMore;
    private String selectedPlaylistNextPageToken = "";
    private String selectedPlaylistError = "";
    private long selectedPlaylistRequestId;
    private YouTubeApi.Video playlistActionVideo;
    private String pendingPlaylistTitle = "";
    private String playlistMutationError = "";
    private boolean playlistMutationLoading;
    private long playlistMutationRequestId;
    private ScrollView homeScrollView;
    private boolean restoreHomeViewStateOnNextRender;
    private int pendingHomeScrollY;
    private String pendingHomeFocusTag;
    private String pendingHomeSearchText;

    private EditText searchField;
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
        watchLaterVideos = WatchLaterStore.load(this);
        for (YouTubeApi.Video video : watchLaterVideos) {
            if (video.id != null && !video.id.isEmpty()) watchLaterVideoIds.add(video.id);
        }
        if (AppPreferences.apiKey(this).isEmpty()) {
            notice = "Import the combined API key and OAuth JSON in Settings to search videos.";
        }
        renderHome();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (activeWebView != null) activeWebView.onResume();
        if (screen == Screen.HOME && lastQuery.isEmpty() && !showingSubscriptions
                && !subscriptionFeedLoading && !subscriptionFeedLoadingMore
                && subscriptionFeedLoaded && subscriptionFeedError.isEmpty()
                && subscriptionFeedLastUpdatedMs > 0L
                && !SubscriptionFeedStore.isFresh(subscriptionFeedLastUpdatedMs,
                        System.currentTimeMillis())) {
            subscriptionFeedLoaded = false;
            captureHomeViewState();
            renderHome();
        }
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
        subscriptionFeedRequestId++;
        accountPlaylistsRequestId++;
        selectedPlaylistRequestId++;
        playlistMutationRequestId++;
        destroyPlayer();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT_CREDENTIALS_JSON) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (screen == Screen.SETTINGS && settingsMessage != null) {
                settingsMessage.setText("Credentials file selection cancelled.");
            }
            return;
        }

        Uri selectedFile = data.getData();
        if (settingsMessage != null) settingsMessage.setText("Reading combined credentials JSON…");
        ioExecutor.execute(() -> {
            OAuthClientConfig.Credentials credentials = null;
            String error = null;
            try {
                credentials = OAuthClientConfig.readCredentials(getContentResolver(), selectedFile);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }

            OAuthClientConfig.Credentials importedCredentials = credentials;
            String importError = error;
            mainHandler.post(() -> {
                if (isFinishing() || screen != Screen.SETTINGS) return;
                if (importError != null) {
                    if (settingsMessage != null) settingsMessage.setText(importError);
                    return;
                }
                if (importedCredentials == null) {
                    if (settingsMessage != null) {
                        settingsMessage.setText("Credentials were read but could not be saved. Please try again.");
                    }
                    return;
                }
                String previousClientId = AppPreferences.clientId(MainActivity.this);
                String previousClientSecret = AppPreferences.clientSecret(MainActivity.this);
                if (!AppPreferences.saveCredentials(MainActivity.this,
                        importedCredentials.apiKey, importedCredentials.clientId,
                        importedCredentials.clientSecret)) {
                    if (settingsMessage != null) {
                        settingsMessage.setText("Credentials were read but could not be saved. Please try again.");
                    }
                    return;
                }
                boolean oauthClientChanged = !previousClientId.equals(importedCredentials.clientId)
                        || !previousClientSecret.equals(importedCredentials.clientSecret);
                if (oauthClientChanged) {
                    authCancelled.set(true);
                    TokenStore.clear(MainActivity.this);
                    AppPreferences.setPlaylistScopeGranted(MainActivity.this, false);
                    clearAccountPlaylistState();
                }
                clearSubscriptionFeedCache();
                notice = "";
                if (oauthClientChanged) {
                    renderSettings("Credentials imported. The OAuth credentials changed, so reconnect your Google account.");
                } else if (settingsMessage != null) {
                    settingsMessage.setText("YouTube API key and OAuth client imported and saved on this device.");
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
            playlistAuthorizationAction = null;
            authorizationUsesPlaylistScope = false;
            renderSettings("Sign-in cancelled.");
        } else if (screen == Screen.PLAYER) {
            returnToHome("Playback closed.");
        } else if (screen == Screen.PLAYLISTS) {
            renderHome();
        } else if (screen == Screen.PLAYLIST_ITEMS) {
            renderAccountPlaylists();
        } else if (screen == Screen.PLAYLIST_PICKER) {
            returnFromPlaylistPicker();
        } else if (screen == Screen.PLAYLIST_CREATE) {
            returnFromPlaylistCreate();
        } else if (screen == Screen.SETTINGS || screen == Screen.WATCH_LATER) {
            renderHome();
        } else {
            super.onBackPressed();
        }
    }

    private void renderHome() {
        screen = Screen.HOME;
        if (lastQuery.isEmpty() && !showingSubscriptions) ensureLatestSubscriptionFeedLoaded();
        LinearLayout root = pageRoot();

        LinearLayout header = horizontal();
        TextView brand = text("YOUTV", 27, TEXT, true);
        header.addView(brand, new LinearLayout.LayoutParams(0, dp(48), 1f));
        if (!lastQuery.isEmpty() || showingSubscriptions) {
            header.addView(taggedButton("Home", SURFACE, "home-nav", this::showHomeFeed),
                    margins(dp(100), dp(48), 10, 0, 0, 0));
        }
        header.addView(taggedButton("Watch later", SURFACE, "watch-later-nav", this::renderWatchLater),
                margins(dp(138), dp(48), 10, 0, 0, 0));
        if (TokenStore.hasToken(this)) {
            header.addView(taggedButton("My playlists", SURFACE, "account-playlists-nav",
                    this::openAccountPlaylists), margins(dp(145), dp(48), 10, 0, 0, 0));
        }
        header.addView(taggedButton("Settings", SURFACE, "settings-nav", this::renderSettings),
                new LinearLayout.LayoutParams(dp(130), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        TextView tagline = text("A simple YouTube player for your TV", 17, MUTED, false);
        root.addView(tagline, margins(-1, -2, 0, 2, 0, 18));

        ScrollView scroll = new ScrollView(this);
        homeScrollView = scroll;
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
        searchField.setTag("home-search-field");
        searchField.setTextSize(17);
        searchField.setTextColor(TEXT);
        searchField.setHintTextColor(MUTED);
        searchField.setHint("Search videos on YouTube");
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        searchField.setPadding(dp(16), dp(10), dp(16), dp(10));
        searchField.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        searchField.setText(restoreHomeViewStateOnNextRender && pendingHomeSearchText != null
                ? pendingHomeSearchText : lastQuery);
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
        searchRow.addView(taggedButton("Search", RED, "home-search-submit",
                () -> performSearch(searchField.getText().toString())),
                margins(dp(126), dp(56), 10, 0, 0, 0));
        content.addView(searchRow, margins(-1, -2, 0, 0, 0, 14));

        LinearLayout quickActions = horizontal();
        if (TokenStore.hasToken(this)) {
            quickActions.addView(taggedButton("My subscriptions", SURFACE,
                    "home-subscriptions", this::loadSubscriptions),
                    new LinearLayout.LayoutParams(dp(210), dp(48)));
            quickActions.addView(taggedButton("My playlists", SURFACE,
                    "home-playlists", this::openAccountPlaylists),
                    margins(dp(150), dp(48), 10, 0, 0, 0));
            quickActions.addView(taggedButton("Google account connected", SURFACE,
                    "home-account", this::renderSettings), margins(-2, dp(48), 10, 0, 0, 0));
        } else {
            quickActions.addView(taggedButton("Connect Google account", SURFACE,
                    "home-connect-account", this::renderSettings),
                    new LinearLayout.LayoutParams(dp(230), dp(48)));
            quickActions.addView(taggedButton("My subscriptions", SURFACE,
                    "home-subscriptions",
                    () -> renderSettings("Connect your Google account first to load subscriptions.")),
                    margins(dp(190), dp(48), 10, 0, 0, 0));
        }
        content.addView(quickActions, margins(-1, -2, 0, 0, 0, 18));

        if (lastQuery.isEmpty() && !showingSubscriptions) {
            addLatestSubscriptionSection(content);
        }

        if (!notice.isEmpty()) {
            TextView noticeView = text(notice, 15, GOLD, false);
            noticeView.setPadding(dp(14), dp(12), dp(14), dp(12));
            noticeView.setBackground(rounded(Color.rgb(42, 34, 23), 10, 0, Color.TRANSPARENT));
            content.addView(noticeView, margins(-1, -2, 0, 0, 0, 18));
        }

        if (showingSubscriptions || !lastQuery.isEmpty() || latestSubscriptionVideos.isEmpty()) {
            TextView section = text(showingSubscriptions ? "YOUR SUBSCRIPTIONS"
                    : (lastQuery.isEmpty() ? "START WATCHING" : "SEARCH RESULTS"),
                    13, MUTED, true);
            section.setLetterSpacing(0.08f);
            content.addView(section, margins(-1, -2, 0, 0, 0, 10));
        }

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
            if (latestSubscriptionVideos.isEmpty()) {
                String prompt = TokenStore.hasToken(this)
                        ? (subscriptionFeedLoaded
                                ? "Search above to find videos."
                                : "Search above or choose a recent upload from your subscriptions.")
                        : "Search for a video, or connect a Google account to browse your subscriptions.";
                content.addView(text(prompt, 16, MUTED, false), margins(-1, -2, 0, 2, 0, 12));
            }
        } else {
            content.addView(text("No videos found. Try another search.", 16, MUTED, false),
                    margins(-1, -2, 0, 2, 0, 12));
        }

        setContentView(root);
        if (restoreHomeViewStateOnNextRender) {
            String focusTag = pendingHomeFocusTag;
            int scrollY = pendingHomeScrollY;
            restoreHomeViewStateOnNextRender = false;
            pendingHomeFocusTag = null;
            pendingHomeSearchText = null;
            mainHandler.post(() -> {
                if (screen != Screen.HOME || homeScrollView != scroll) return;
                scroll.scrollTo(0, scrollY);
                View target = focusTag == null ? null : root.findViewWithTag(focusTag);
                if (target == null && !latestSubscriptionVideos.isEmpty()) {
                    YouTubeApi.Video lastVideo = latestSubscriptionVideos.get(
                            latestSubscriptionVideos.size() - 1);
                    target = root.findViewWithTag("video-card:" + lastVideo.id);
                }
                if (target == null) target = searchField;
                if (target != null) target.requestFocus();
            });
        }
    }

    private void showHomeFeed() {
        dataRequestId++;
        loading = false;
        lastQuery = "";
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        notice = "";
        renderHome();
    }

    private void ensureLatestSubscriptionFeedLoaded() {
        if (!TokenStore.hasToken(this)) return;
        restoreSubscriptionFeedCache();
        if (subscriptionFeedLoaded && subscriptionFeedError.isEmpty()
                && subscriptionFeedLastUpdatedMs > 0L
                && !SubscriptionFeedStore.isFresh(subscriptionFeedLastUpdatedMs,
                        System.currentTimeMillis())) {
            subscriptionFeedLoaded = false;
        }
        if (subscriptionFeedLoading || subscriptionFeedLoadingMore || subscriptionFeedLoaded) return;

        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            subscriptionFeedLoaded = true;
            subscriptionFeedError = "Import the combined credentials JSON in Settings to refresh this feed.";
            return;
        }
        fetchSubscriptionFeedPage("", false, apiKey, clientId);
    }

    private void restoreSubscriptionFeedCache() {
        if (subscriptionFeedCacheRestored) return;
        subscriptionFeedCacheRestored = true;
        SubscriptionFeedStore.Cache cache = SubscriptionFeedStore.load(this);
        if (cache == null) return;
        latestSubscriptionVideos = new ArrayList<>(cache.videos);
        subscriptionFeedNextPageToken = cache.nextPageToken;
        subscriptionFeedLastUpdatedMs = cache.lastUpdatedMs;
        subscriptionFeedLoaded = SubscriptionFeedStore.isFresh(cache, System.currentTimeMillis());
    }

    private void clearSubscriptionFeedCache() {
        subscriptionFeedRequestId++;
        subscriptionFeedLoading = false;
        subscriptionFeedLoadingMore = false;
        subscriptionFeedLoaded = false;
        subscriptionFeedCacheRestored = true;
        subscriptionFeedError = "";
        subscriptionFeedNextPageToken = "";
        subscriptionFeedLastUpdatedMs = 0L;
        latestSubscriptionVideos.clear();
        SubscriptionFeedStore.clear(this);
    }

    private void clearAccountPlaylistState() {
        accountPlaylistsRequestId++;
        selectedPlaylistRequestId++;
        playlistMutationRequestId++;
        accountPlaylists.clear();
        accountPlaylistsLoaded = false;
        accountPlaylistsLoading = false;
        accountPlaylistsLoadingMore = false;
        accountPlaylistsNextPageToken = "";
        accountPlaylistsError = "";
        selectedPlaylist = null;
        selectedPlaylistVideos.clear();
        selectedPlaylistLoaded = false;
        selectedPlaylistLoading = false;
        selectedPlaylistLoadingMore = false;
        selectedPlaylistNextPageToken = "";
        selectedPlaylistError = "";
        playlistActionVideo = null;
        pendingPlaylistTitle = "";
        playlistMutationError = "";
        playlistMutationLoading = false;
    }

    private void refreshLatestSubscriptionFeed() {
        if (subscriptionFeedLoading || subscriptionFeedLoadingMore) return;
        restoreSubscriptionFeedCache();
        subscriptionFeedLoaded = false;
        subscriptionFeedError = "";
        captureHomeViewState();
        ensureLatestSubscriptionFeedLoaded();
        renderHome();
    }

    private void loadMoreSubscriptionChannels() {
        if (subscriptionFeedLoading || subscriptionFeedLoadingMore
                || subscriptionFeedNextPageToken.isEmpty()) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            subscriptionFeedError = "Import the combined credentials JSON in Settings to load more channels.";
            subscriptionFeedLoaded = true;
            captureHomeViewState();
            renderHome();
            return;
        }
        String pageToken = subscriptionFeedNextPageToken;
        captureHomeViewState();
        fetchSubscriptionFeedPage(pageToken, true, apiKey, clientId);
        renderHome();
    }

    private void fetchSubscriptionFeedPage(String pageToken, boolean append,
                                           String apiKey, String clientId) {
        if (append) subscriptionFeedLoadingMore = true;
        else subscriptionFeedLoading = true;
        subscriptionFeedError = "";
        long requestId = ++subscriptionFeedRequestId;
        ioExecutor.execute(() -> {
            YouTubeApi.FeedPage result = null;
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                result = YouTubeApi.latestFromSubscriptions(apiKey, accessToken, pageToken);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }

            YouTubeApi.FeedPage loadedPage = result;
            String loadError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != subscriptionFeedRequestId) return;
                subscriptionFeedLoading = false;
                subscriptionFeedLoadingMore = false;
                subscriptionFeedLoaded = true;
                if (loadError != null) {
                    subscriptionFeedError = (append
                            ? "Couldn't load more subscribed channels. "
                            : "Couldn't refresh the feed. ") + loadError;
                } else if (loadedPage != null) {
                    latestSubscriptionVideos = mergeSubscriptionVideos(
                            append ? latestSubscriptionVideos : new ArrayList<>(), loadedPage.videos);
                    subscriptionFeedNextPageToken = loadedPage.nextPageToken;
                    subscriptionFeedLastUpdatedMs = System.currentTimeMillis();
                    subscriptionFeedError = "";
                    SubscriptionFeedStore.save(this, latestSubscriptionVideos,
                            subscriptionFeedNextPageToken, subscriptionFeedLastUpdatedMs);
                }
                if (screen == Screen.HOME && lastQuery.isEmpty() && !showingSubscriptions) {
                    captureHomeViewState();
                    renderHome();
                }
            });
        });
    }

    private List<YouTubeApi.Video> mergeSubscriptionVideos(List<YouTubeApi.Video> existing,
                                                            List<YouTubeApi.Video> incoming) {
        List<YouTubeApi.Video> merged = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (YouTubeApi.Video video : incoming) {
            if (video != null && video.id != null && !video.id.isEmpty() && seenIds.add(video.id)) {
                merged.add(video);
            }
        }
        for (YouTubeApi.Video video : existing) {
            if (video != null && video.id != null && !video.id.isEmpty() && seenIds.add(video.id)) {
                merged.add(video);
            }
        }
        merged.sort((first, second) -> Long.compare(second.publishedAtMs, first.publishedAtMs));
        if (merged.size() > YouTubeApi.MAX_SUBSCRIPTION_FEED_VIDEOS) {
            return new ArrayList<>(merged.subList(0, YouTubeApi.MAX_SUBSCRIPTION_FEED_VIDEOS));
        }
        return merged;
    }

    private void captureHomeViewState() {
        if (screen != Screen.HOME) return;
        restoreHomeViewStateOnNextRender = true;
        pendingHomeScrollY = homeScrollView == null ? 0 : homeScrollView.getScrollY();
        View focused = getCurrentFocus();
        Object tag = focused == null ? null : focused.getTag();
        pendingHomeFocusTag = tag instanceof String ? (String) tag : null;
        pendingHomeSearchText = searchField == null ? lastQuery : searchField.getText().toString();
    }

    private void addLatestSubscriptionSection(LinearLayout content) {
        LinearLayout header = horizontal();
        TextView title = text("LATEST FROM YOUR SUBSCRIPTIONS", 13, MUTED, true);
        title.setLetterSpacing(0.08f);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(42), 1f));
        if (TokenStore.hasToken(this)) {
            String refreshLabel = subscriptionFeedLoading ? "Refreshing…"
                    : (subscriptionFeedLoadingMore ? "Loading…" : "Refresh");
            header.addView(taggedButton(refreshLabel, SURFACE, "feed-refresh",
                            this::refreshLatestSubscriptionFeed),
                    new LinearLayout.LayoutParams(dp(118), dp(40)));
        }
        content.addView(header, margins(-1, -2, 0, 0, 0, 4));

        if (subscriptionFeedLastUpdatedMs > 0L) {
            String updated = relativeTime(subscriptionFeedLastUpdatedMs);
            content.addView(text("Updated " + updated, 12, MUTED, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }

        if (!TokenStore.hasToken(this)) {
            content.addView(text("Connect a Google account to see recent uploads from your subscriptions.",
                    15, MUTED, false), margins(-1, -2, 0, 0, 0, 14));
            return;
        }

        if (subscriptionFeedLoading) {
            content.addView(text(latestSubscriptionVideos.isEmpty()
                            ? "Loading recent uploads…" : "Refreshing recent uploads…",
                    14, TEXT, false), margins(-1, -2, 0, 0, 0, 8));
        } else if (subscriptionFeedLoadingMore) {
            content.addView(text("Checking more subscribed channels…", 14, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }

        if (!subscriptionFeedError.isEmpty()) {
            content.addView(text(subscriptionFeedError, 14, GOLD, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }

        if (latestSubscriptionVideos.isEmpty()) {
            if (!subscriptionFeedLoading && !subscriptionFeedLoadingMore
                    && subscriptionFeedError.isEmpty()) {
                String emptyMessage = AppPreferences.apiKey(this).isEmpty()
                        || AppPreferences.clientId(this).isEmpty()
                        ? "Import the combined credentials JSON in Settings to load this feed."
                        : "No recent public uploads were found in the channels checked so far.";
                content.addView(text(emptyMessage, 15, MUTED, false),
                        margins(-1, -2, 0, 0, 0, 14));
            }
        } else {
            for (YouTubeApi.Video video : latestSubscriptionVideos) addVideoCard(content, video);
        }

        if (!subscriptionFeedLoading && !subscriptionFeedNextPageToken.isEmpty()) {
            String loadMoreLabel = subscriptionFeedLoadingMore
                    ? "Loading more…" : "Load more channels";
            content.addView(taggedButton(loadMoreLabel, SURFACE, "feed-load-more",
                            this::loadMoreSubscriptionChannels),
                    margins(dp(220), dp(46), 0, 4, 0, 14));
        }
    }

    private void renderWatchLater() {
        screen = Screen.WATCH_LATER;
        notice = "";
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(taggedButton("Back", SURFACE, "watch-later-back", this::renderHome),
                new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Watch later", 26, TEXT, true);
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
        if (watchLaterVideos.isEmpty()) {
            content.addView(text("Your Watch Later list is empty. Save a video from Home or Search.",
                    16, MUTED, false), margins(-1, -2, 0, 4, 0, 12));
        } else {
            for (YouTubeApi.Video video : watchLaterVideos) addVideoCard(content, video);
        }
        setContentView(root);
    }

    private void openAccountPlaylists() {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before opening YouTube playlists.");
            return;
        }
        if (AppPreferences.apiKey(this).isEmpty() || AppPreferences.clientId(this).isEmpty()) {
            renderSettings("Import the combined credentials JSON in Settings to load YouTube playlists.");
            return;
        }
        if (screen == Screen.HOME) captureHomeViewState();
        screen = Screen.PLAYLISTS;
        if (!accountPlaylistsLoaded && !accountPlaylistsLoading) fetchAccountPlaylists(false);
        renderAccountPlaylists();
    }

    private void fetchAccountPlaylists(boolean append) {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before loading YouTube playlists.");
            return;
        }
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            renderSettings("Import the combined credentials JSON in Settings first.");
            return;
        }
        if (accountPlaylistsLoading || accountPlaylistsLoadingMore) return;
        if (append && accountPlaylistsNextPageToken.isEmpty()) return;

        String pageToken = append ? accountPlaylistsNextPageToken : "";
        if (append) accountPlaylistsLoadingMore = true;
        else accountPlaylistsLoading = true;
        accountPlaylistsError = "";
        long requestId = ++accountPlaylistsRequestId;
        renderPlaylistScreenIfVisible();
        ioExecutor.execute(() -> {
            YouTubeApi.PlaylistsPage result = null;
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                result = YouTubeApi.playlists(apiKey, accessToken, pageToken);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }

            YouTubeApi.PlaylistsPage loadedPage = result;
            String loadError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != accountPlaylistsRequestId) return;
                accountPlaylistsLoading = false;
                accountPlaylistsLoadingMore = false;
                accountPlaylistsLoaded = true;
                if (loadError != null) {
                    accountPlaylistsError = loadError;
                } else if (loadedPage != null) {
                    if (!append) accountPlaylists.clear();
                    for (YouTubeApi.Playlist playlist : loadedPage.playlists) {
                        if (findAccountPlaylist(playlist.id) == null) accountPlaylists.add(playlist);
                        else updateAccountPlaylist(playlist);
                    }
                    accountPlaylistsNextPageToken = loadedPage.nextPageToken;
                    accountPlaylistsError = "";
                }
                renderPlaylistScreenIfVisible();
            });
        });
    }

    private YouTubeApi.Playlist findAccountPlaylist(String playlistId) {
        if (playlistId == null) return null;
        for (YouTubeApi.Playlist playlist : accountPlaylists) {
            if (playlistId.equals(playlist.id)) return playlist;
        }
        return null;
    }

    private void updateAccountPlaylist(YouTubeApi.Playlist updated) {
        if (updated == null) return;
        for (int index = 0; index < accountPlaylists.size(); index++) {
            if (updated.id.equals(accountPlaylists.get(index).id)) {
                accountPlaylists.set(index, updated);
                return;
            }
        }
    }

    private void renderPlaylistScreenIfVisible() {
        if (screen == Screen.PLAYLISTS) renderAccountPlaylists();
        else if (screen == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
    }

    private void renderAccountPlaylists() {
        screen = Screen.PLAYLISTS;
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(taggedButton("Home", SURFACE, "playlists-home", this::renderHome),
                new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("My YouTube playlists", 24, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        if (AppPreferences.playlistScopeGranted(this)) {
            header.addView(taggedButton("Create playlist", SURFACE, "playlist-create",
                    this::showCreatePlaylist), new LinearLayout.LayoutParams(dp(170), dp(48)));
        } else {
            header.addView(taggedButton("Enable editing", SURFACE, "playlist-enable-editing",
                    this::enablePlaylistManagement), new LinearLayout.LayoutParams(dp(165), dp(48)));
        }
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        TextView description = text("These playlists belong to your signed-in YouTube account. Watch Later remains a separate local list.",
                14, MUTED, false);
        description.setLineSpacing(dp(2), 1f);
        root.addView(description, margins(-1, -2, 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(8), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout actions = horizontal();
        actions.addView(taggedButton(accountPlaylistsLoading ? "Refreshing…" : "Refresh",
                        SURFACE, "playlists-refresh", () -> fetchAccountPlaylists(false)),
                new LinearLayout.LayoutParams(dp(130), dp(42)));
        if (!AppPreferences.playlistScopeGranted(this)) {
            TextView access = text("Viewing uses YouTube read-only access. Editing requires a separate Google consent.",
                    14, MUTED, false);
            access.setGravity(Gravity.CENTER_VERTICAL);
            actions.addView(access, margins(-1, -2, 0, 0, 0, 0));
        }
        content.addView(actions, margins(-1, -2, 0, 0, 0, 10));

        if (accountPlaylistsLoading) {
            content.addView(text("Loading your playlists…", 16, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (!accountPlaylistsError.isEmpty()) {
            content.addView(text(accountPlaylistsError, 14, GOLD, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (accountPlaylistsLoaded && accountPlaylists.isEmpty() && accountPlaylistsError.isEmpty()
                && !accountPlaylistsLoading) {
            content.addView(text("No playlists were found for this YouTube account.", 16, MUTED, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        for (YouTubeApi.Playlist playlist : accountPlaylists) {
            addPlaylistRow(content, playlist, false);
        }
        if (!accountPlaylistsLoading && !accountPlaylistsNextPageToken.isEmpty()) {
            content.addView(taggedButton(accountPlaylistsLoadingMore
                            ? "Loading more…" : "Load more playlists", SURFACE,
                    "playlists-load-more", () -> fetchAccountPlaylists(true)),
                    margins(dp(220), dp(46), 0, 6, 0, 12));
        }
        if (accountPlaylistsLoadingMore) {
            content.addView(text("Loading more playlists…", 14, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        setContentView(root);
    }

    private void addPlaylistRow(LinearLayout content, YouTubeApi.Playlist playlist, boolean picker) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(12), dp(10));
        row.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnFocusChangeListener((view, hasFocus) ->
                view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 12,
                        hasFocus ? dp(2) : 0, hasFocus ? RED : Color.TRANSPARENT)));

        LinearLayout details = vertical();
        TextView name = text(playlist.title, 17, TEXT, true);
        name.setMaxLines(2);
        String privacy = playlist.privacyStatus == null || playlist.privacyStatus.isEmpty()
                ? "" : " · " + playlist.privacyStatus;
        details.addView(name, margins(-1, -2, 0, 0, 0, 4));
        details.addView(text(playlist.itemCount + " videos" + privacy, 13, MUTED, false),
                new LinearLayout.LayoutParams(-1, -2));
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));
        String actionLabel = picker ? "Add here" : "Open";
        row.addView(button(actionLabel, SURFACE, () -> {
            if (picker) addVideoToPlaylist(playlistActionVideo, playlist);
            else openPlaylistItems(playlist);
        }), margins(dp(120), dp(46), 10, 0, 0, 0));
        row.setOnClickListener(view -> {
            if (picker) addVideoToPlaylist(playlistActionVideo, playlist);
            else openPlaylistItems(playlist);
        });
        content.addView(row, margins(-1, -2, 0, 0, 0, 8));
    }

    private void openPlaylistItems(YouTubeApi.Playlist playlist) {
        selectedPlaylist = playlist;
        selectedPlaylistVideos.clear();
        selectedPlaylistNextPageToken = "";
        selectedPlaylistLoaded = false;
        selectedPlaylistError = "";
        screen = Screen.PLAYLIST_ITEMS;
        loadSelectedPlaylistPage(false);
        renderPlaylistItems();
    }

    private void loadSelectedPlaylistPage(boolean append) {
        if (selectedPlaylist == null || selectedPlaylistLoading || selectedPlaylistLoadingMore) return;
        if (append && selectedPlaylistNextPageToken.isEmpty()) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty() || !TokenStore.hasToken(this)) {
            selectedPlaylistError = "Import credentials and connect a Google account to load this playlist.";
            selectedPlaylistLoaded = true;
            renderPlaylistItems();
            return;
        }
        String selectedPlaylistId = selectedPlaylist.id;
        String pageToken = append ? selectedPlaylistNextPageToken : "";
        if (append) selectedPlaylistLoadingMore = true;
        else selectedPlaylistLoading = true;
        selectedPlaylistError = "";
        long requestId = ++selectedPlaylistRequestId;
        renderPlaylistItems();
        ioExecutor.execute(() -> {
            YouTubeApi.PlaylistItemsPage result = null;
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                result = YouTubeApi.playlistItems(apiKey, accessToken, selectedPlaylistId, pageToken);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            YouTubeApi.PlaylistItemsPage loadedPage = result;
            String loadError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != selectedPlaylistRequestId) return;
                selectedPlaylistLoading = false;
                selectedPlaylistLoadingMore = false;
                selectedPlaylistLoaded = true;
                if (loadError != null) {
                    selectedPlaylistError = loadError;
                } else if (loadedPage != null) {
                    if (!append) selectedPlaylistVideos.clear();
                    selectedPlaylistVideos.addAll(loadedPage.videos);
                    selectedPlaylistNextPageToken = loadedPage.nextPageToken;
                    selectedPlaylistError = "";
                }
                if (screen == Screen.PLAYLIST_ITEMS) renderPlaylistItems();
            });
        });
    }

    private void renderPlaylistItems() {
        screen = Screen.PLAYLIST_ITEMS;
        if (selectedPlaylist == null) {
            renderAccountPlaylists();
            return;
        }
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(taggedButton("Playlists", SURFACE, "playlist-items-back",
                this::renderAccountPlaylists), new LinearLayout.LayoutParams(dp(130), dp(48)));
        TextView title = text(selectedPlaylist.title, 23, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        header.addView(taggedButton("Refresh", SURFACE, "playlist-items-refresh",
                () -> loadSelectedPlaylistPage(false)), new LinearLayout.LayoutParams(dp(115), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(text(selectedPlaylist.itemCount + " videos · " + selectedPlaylist.privacyStatus,
                13, MUTED, false), margins(-1, -2, 0, 0, 0, 10));
        if (playlistMutationLoading) {
            content.addView(text("Updating playlist…", 14, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        if (selectedPlaylistLoading) {
            content.addView(text("Loading playlist videos…", 16, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (!selectedPlaylistError.isEmpty()) {
            content.addView(text(selectedPlaylistError, 14, GOLD, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (selectedPlaylistLoaded && selectedPlaylistVideos.isEmpty()
                && selectedPlaylistError.isEmpty() && !selectedPlaylistLoading) {
            content.addView(text("This playlist is empty.", 16, MUTED, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        for (YouTubeApi.Video video : selectedPlaylistVideos) addVideoCard(content, video);
        if (!selectedPlaylistLoading && !selectedPlaylistNextPageToken.isEmpty()) {
            content.addView(taggedButton(selectedPlaylistLoadingMore
                            ? "Loading more…" : "Load more videos", SURFACE,
                    "playlist-items-load-more", () -> loadSelectedPlaylistPage(true)),
                    margins(dp(200), dp(46), 0, 6, 0, 12));
        }
        if (selectedPlaylistLoadingMore) {
            content.addView(text("Loading more videos…", 14, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        setContentView(root);
    }

    private void openPlaylistPicker(YouTubeApi.Video video) {
        if (video == null) return;
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before adding videos to its playlists.");
            return;
        }
        if (AppPreferences.apiKey(this).isEmpty() || AppPreferences.clientId(this).isEmpty()) {
            renderSettings("Import the combined credentials JSON in Settings first.");
            return;
        }
        if (screen == Screen.HOME) captureHomeViewState();
        screenBeforePlaylistPicker = screen;
        playlistActionVideo = video;
        playlistMutationError = "";
        screen = Screen.PLAYLIST_PICKER;
        if (!accountPlaylistsLoaded && !accountPlaylistsLoading) fetchAccountPlaylists(false);
        renderPlaylistPicker();
    }

    private void renderPlaylistPicker() {
        screen = Screen.PLAYLIST_PICKER;
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(taggedButton("Back", SURFACE, "playlist-picker-back",
                this::returnFromPlaylistPicker), new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Add to a YouTube playlist", 24, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        header.addView(taggedButton("Create playlist", SURFACE, "playlist-picker-create",
                this::showCreatePlaylist), new LinearLayout.LayoutParams(dp(170), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        String videoTitle = playlistActionVideo == null ? "" : playlistActionVideo.title;
        TextView subtitle = text("Choose a destination for “" + videoTitle + "”.",
                15, MUTED, false);
        subtitle.setMaxLines(2);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(subtitle, margins(-1, -2, 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(8), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (!AppPreferences.playlistScopeGranted(this)) {
            content.addView(text("Selecting a playlist will ask Google for permission to manage YouTube playlists.",
                    14, MUTED, false), margins(-1, -2, 0, 0, 0, 10));
        }
        if (playlistMutationLoading) {
            content.addView(text("Updating playlist…", 15, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        if (!playlistMutationError.isEmpty()) {
            content.addView(text(playlistMutationError, 14, GOLD, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        if (accountPlaylistsLoading) {
            content.addView(text("Loading your playlists…", 16, TEXT, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (!accountPlaylistsError.isEmpty()) {
            content.addView(text(accountPlaylistsError, 14, GOLD, false),
                    margins(-1, -2, 0, 0, 0, 10));
            content.addView(taggedButton("Retry loading playlists", SURFACE,
                    "playlist-picker-retry", () -> fetchAccountPlaylists(false)),
                    margins(dp(220), dp(46), 0, 0, 0, 10));
        }
        if (accountPlaylistsLoaded && accountPlaylists.isEmpty()
                && accountPlaylistsError.isEmpty() && !accountPlaylistsLoading) {
            content.addView(text("No YouTube playlists yet. Create one to add this video.",
                    16, MUTED, false), margins(-1, -2, 0, 0, 0, 10));
        }
        for (YouTubeApi.Playlist playlist : accountPlaylists) addPlaylistRow(content, playlist, true);
        if (!accountPlaylistsLoading && !accountPlaylistsNextPageToken.isEmpty()) {
            content.addView(taggedButton(accountPlaylistsLoadingMore
                            ? "Loading more…" : "Load more playlists", SURFACE,
                    "playlist-picker-load-more", () -> fetchAccountPlaylists(true)),
                    margins(dp(220), dp(46), 0, 6, 0, 12));
        }
        setContentView(root);
    }

    private void returnFromPlaylistPicker() {
        playlistActionVideo = null;
        playlistMutationError = "";
        renderPreviousPlaylistScreen(screenBeforePlaylistPicker);
    }

    private void showCreatePlaylist() {
        if (playlistMutationLoading) return;
        if (!AppPreferences.playlistScopeGranted(this)) {
            requestPlaylistManagement(this::showCreatePlaylist);
            return;
        }
        screenBeforePlaylistCreate = screen;
        pendingPlaylistTitle = "";
        playlistMutationError = "";
        screen = Screen.PLAYLIST_CREATE;
        renderCreatePlaylist();
    }

    private void renderCreatePlaylist() {
        screen = Screen.PLAYLIST_CREATE;
        LinearLayout root = pageRoot();
        LinearLayout header = horizontal();
        header.addView(taggedButton("Back", SURFACE, "playlist-create-back",
                this::returnFromPlaylistCreate), new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Create YouTube playlist", 24, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        TextView help = text("New playlists are created as private. You can change their visibility on YouTube.",
                15, MUTED, false);
        help.setLineSpacing(dp(2), 1f);
        root.addView(help, margins(-1, -2, 0, 10, 0, 14));
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(18);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setHint("Playlist name");
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(150)});
        input.setPadding(dp(16), dp(10), dp(16), dp(10));
        input.setBackground(rounded(SURFACE, 12, 0, Color.TRANSPARENT));
        input.setText(pendingPlaylistTitle);
        root.addView(input, new LinearLayout.LayoutParams(-1, dp(56)));

        if (!playlistMutationError.isEmpty()) {
            root.addView(text(playlistMutationError, 14, GOLD, false),
                    margins(-1, -2, 0, 12, 0, 8));
        }
        root.addView(button(playlistMutationLoading ? "Creating…" : "Create playlist", RED, () -> {
            pendingPlaylistTitle = input.getText().toString().trim();
            input.setText(pendingPlaylistTitle);
            createAccountPlaylist();
        }), margins(dp(220), dp(50), 0, 14, 0, 8));
        setContentView(root);
        if (!playlistMutationLoading && pendingPlaylistTitle.isEmpty()) input.requestFocus();
    }

    private void returnFromPlaylistCreate() {
        pendingPlaylistTitle = "";
        playlistMutationError = "";
        renderPreviousPlaylistScreen(screenBeforePlaylistCreate);
    }

    private void renderPreviousPlaylistScreen(Screen target) {
        if (target == Screen.PLAYLIST_ITEMS && selectedPlaylist != null) renderPlaylistItems();
        else if (target == Screen.PLAYLISTS) renderAccountPlaylists();
        else if (target == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
        else if (target == Screen.WATCH_LATER) renderWatchLater();
        else renderHome();
    }

    private void requestPlaylistManagement(Runnable afterAuthorization) {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before managing its playlists.");
            return;
        }
        if (AppPreferences.apiKey(this).isEmpty() || AppPreferences.clientId(this).isEmpty()) {
            renderSettings("Import the combined credentials JSON in Settings first.");
            return;
        }
        if (AppPreferences.playlistScopeGranted(this)) {
            if (afterAuthorization != null) afterAuthorization.run();
        } else {
            startGoogleSignIn(true, afterAuthorization);
        }
    }

    private void enablePlaylistManagement() {
        requestPlaylistManagement(() -> {
            accountPlaylistsLoaded = false;
            accountPlaylistsError = "";
            screen = Screen.PLAYLISTS;
            fetchAccountPlaylists(false);
        });
    }

    private void addVideoToPlaylist(YouTubeApi.Video video, YouTubeApi.Playlist playlist) {
        if (video == null || playlist == null) return;
        requestPlaylistManagement(() -> submitAddVideoToPlaylist(video, playlist));
    }

    private void submitAddVideoToPlaylist(YouTubeApi.Video video, YouTubeApi.Playlist playlist) {
        if (playlistMutationLoading) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            playlistMutationError = "Import the combined credentials JSON in Settings first.";
            if (screen == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
            return;
        }
        playlistMutationLoading = true;
        playlistMutationError = "";
        if (screen == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
        long requestId = ++playlistMutationRequestId;
        ioExecutor.execute(() -> {
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                YouTubeApi.addVideoToPlaylist(apiKey, accessToken, playlist.id, video.id);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            String mutationError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != playlistMutationRequestId) return;
                playlistMutationLoading = false;
                if (mutationError != null) {
                    playlistMutationError = mutationError;
                    if (screen == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
                    else Toast.makeText(this, mutationError, Toast.LENGTH_LONG).show();
                    return;
                }
                YouTubeApi.Playlist updated = findAccountPlaylist(playlist.id);
                if (selectedPlaylist != null && playlist.id.equals(selectedPlaylist.id)) {
                    selectedPlaylist.itemCount++;
                    if (updated != null && updated != selectedPlaylist) updated.itemCount++;
                } else if (updated != null) {
                    updated.itemCount++;
                }
                Toast.makeText(this, "Added to “" + playlist.title + "”.", Toast.LENGTH_SHORT).show();
                if (screen == Screen.PLAYLIST_PICKER) returnFromPlaylistPicker();
            });
        });
    }

    private void createAccountPlaylist() {
        if (!AppPreferences.playlistScopeGranted(this)) {
            requestPlaylistManagement(this::createAccountPlaylist);
            return;
        }
        String title = pendingPlaylistTitle == null ? "" : pendingPlaylistTitle.trim();
        if (title.isEmpty()) {
            playlistMutationError = "Enter a playlist name first.";
            renderCreatePlaylist();
            return;
        }
        if (title.length() > 150) {
            playlistMutationError = "Playlist names must be 150 characters or fewer.";
            renderCreatePlaylist();
            return;
        }
        if (playlistMutationLoading) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            playlistMutationError = "Import the combined credentials JSON in Settings first.";
            renderCreatePlaylist();
            return;
        }
        playlistMutationLoading = true;
        playlistMutationError = "";
        renderCreatePlaylist();
        long requestId = ++playlistMutationRequestId;
        ioExecutor.execute(() -> {
            YouTubeApi.Playlist result = null;
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                result = YouTubeApi.createPlaylist(apiKey, accessToken, title);
                if (result == null) throw new java.io.IOException("YouTube returned no playlist details.");
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            YouTubeApi.Playlist createdPlaylist = result;
            String mutationError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != playlistMutationRequestId) return;
                playlistMutationLoading = false;
                if (mutationError != null) {
                    playlistMutationError = mutationError;
                    renderCreatePlaylist();
                    return;
                }
                accountPlaylistsRequestId++;
                accountPlaylistsLoading = false;
                accountPlaylistsLoadingMore = false;
                if (findAccountPlaylist(createdPlaylist.id) == null) {
                    accountPlaylists.add(0, createdPlaylist);
                } else {
                    updateAccountPlaylist(createdPlaylist);
                }
                accountPlaylistsLoaded = true;
                accountPlaylistsError = "";
                pendingPlaylistTitle = "";
                playlistMutationError = "";
                Toast.makeText(this, "Playlist created.", Toast.LENGTH_SHORT).show();
                renderPreviousPlaylistScreen(screenBeforePlaylistCreate);
            });
        });
    }

    private void removeVideoFromPlaylist(YouTubeApi.Video video) {
        if (video == null || video.playlistItemId.isEmpty() || selectedPlaylist == null) return;
        requestPlaylistManagement(() -> submitRemoveVideoFromPlaylist(video));
    }

    private void submitRemoveVideoFromPlaylist(YouTubeApi.Video video) {
        if (playlistMutationLoading || selectedPlaylist == null) return;
        String playlistId = selectedPlaylist.id;
        String clientId = AppPreferences.clientId(this);
        String apiKey = AppPreferences.apiKey(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            selectedPlaylistError = "Import the combined credentials JSON in Settings first.";
            renderPlaylistItems();
            return;
        }
        playlistMutationLoading = true;
        selectedPlaylistRequestId++;
        selectedPlaylistLoading = false;
        selectedPlaylistLoadingMore = false;
        renderPlaylistItems();
        long requestId = ++playlistMutationRequestId;
        ioExecutor.execute(() -> {
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                YouTubeApi.removePlaylistItem(apiKey, accessToken, video.playlistItemId);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            String mutationError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != playlistMutationRequestId) return;
                playlistMutationLoading = false;
                if (mutationError != null) {
                    if (selectedPlaylist != null && playlistId.equals(selectedPlaylist.id)) {
                        selectedPlaylistError = mutationError;
                        if (screen == Screen.PLAYLIST_ITEMS) renderPlaylistItems();
                        else Toast.makeText(this, mutationError, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, mutationError, Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                boolean removingFromSelectedPlaylist = selectedPlaylist != null
                        && playlistId.equals(selectedPlaylist.id);
                YouTubeApi.Playlist accountPlaylist = findAccountPlaylist(playlistId);
                if (removingFromSelectedPlaylist) {
                    selectedPlaylistVideos.removeIf(item -> video.playlistItemId.equals(item.playlistItemId));
                    selectedPlaylist.itemCount = Math.max(0, selectedPlaylist.itemCount - 1);
                    if (accountPlaylist != null && accountPlaylist != selectedPlaylist) {
                        accountPlaylist.itemCount = Math.max(0, accountPlaylist.itemCount - 1);
                    }
                    selectedPlaylistError = "";
                    if (screen == Screen.PLAYLIST_ITEMS) renderPlaylistItems();
                } else if (accountPlaylist != null) {
                    accountPlaylist.itemCount = Math.max(0, accountPlaylist.itemCount - 1);
                }
            });
        });
    }

    private String relativeTime(long timestampMs) {
        return DateUtils.getRelativeTimeSpanString(timestampMs, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS).toString();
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
        TextView help = text("Youtv has no bundled Google credentials. Import one combined JSON file containing the YouTube Data API v3 key and an OAuth client for TVs / limited-input devices. For a personal account, set the OAuth audience to External (testing) and add that account as a test user. Follow the project's Personal OAuth setup guide.",
                15, MUTED, false);
        help.setLineSpacing(dp(3), 1f);
        content.addView(help, margins(-1, -2, 0, 0, 0, 18));

        content.addView(text("Combined API and OAuth credentials", 15, TEXT, true),
                margins(-1, -2, 0, 0, 0, 7));
        content.addView(button("Import credentials JSON", SURFACE, this::chooseCredentialsJson),
                margins(dp(250), dp(48), 0, 0, 0, 8));
        TextView importHelp = text("The file needs client_id, client_secret, and youtube_api_key. The OAuth ID and secret must come from the same TV / limited-input client.",
                14, MUTED, false);
        importHelp.setLineSpacing(dp(2), 1f);
        content.addView(importHelp, margins(-1, -2, 0, 0, 0, 16));

        TextView security = text("The API key and OAuth client credentials stay in app-private storage. OAuth tokens are encrypted with Android Keystore. Keep the combined JSON file private and never commit it.",
                14, MUTED, false);
        content.addView(security, margins(-1, -2, 0, 0, 0, 16));

        content.addView(button("Sign in with Google", SURFACE, this::startGoogleSignIn),
                margins(dp(220), dp(50), 0, 0, 0, 10));
        TextView playlistHelp = text("Account playlist browsing uses read-only YouTube access. Creating playlists, adding videos, or removing playlist items asks for a separate Google permission when you first use those actions. Youtv does not access watch history.",
                14, MUTED, false);
        playlistHelp.setLineSpacing(dp(2), 1f);
        content.addView(playlistHelp, margins(-1, -2, 0, 0, 0, 12));

        if (TokenStore.hasToken(this)) {
            TextView account = text("Google account is connected. You can load subscriptions and YouTube playlists from the home screen.",
                    15, MUTED, false);
            content.addView(account, margins(-1, -2, 0, 0, 0, 10));
            if (AppPreferences.playlistScopeGranted(this)) {
                content.addView(text("YouTube playlist management is enabled for this account.",
                        14, MUTED, false), margins(-1, -2, 0, 0, 0, 8));
            } else {
                content.addView(button("Enable playlist management", SURFACE,
                        () -> startGoogleSignIn(true, null)),
                        margins(dp(270), dp(48), 0, 0, 0, 10));
            }
            content.addView(button("Sign out on this device", SURFACE, this::signOut),
                    margins(dp(230), dp(48), 0, 0, 0, 12));
        }

        settingsMessage = text(message, 15, GOLD, false);
        settingsMessage.setLineSpacing(dp(2), 1f);
        content.addView(settingsMessage, margins(-1, -2, 0, 8, 0, 12));
        setContentView(root);
    }

    private void chooseCredentialsJson() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Leave MIME type broad because some Android file providers report JSON as text/plain
        // or application/octet-stream. OAuthClientConfig validates the selected document.
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_IMPORT_CREDENTIALS_JSON);
        } catch (ActivityNotFoundException exception) {
            if (settingsMessage != null) {
                settingsMessage.setText("No Android file picker is available on this device.");
            }
        }
    }

    private void signOut() {
        TokenStore.clear(this);
        AppPreferences.setPlaylistScopeGranted(this, false);
        dataRequestId++;
        clearSubscriptionFeedCache();
        clearAccountPlaylistState();
        loading = false;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        notice = "";
        authCancelled.set(true);
        playlistAuthorizationAction = null;
        authorizationUsesPlaylistScope = false;
        renderSettings("Google account disconnected on this device.");
    }

    private void startGoogleSignIn() {
        startGoogleSignIn(false, null);
    }

    private void startGoogleSignIn(boolean playlistManagement, Runnable afterAuthorization) {
        String clientId = AppPreferences.clientId(this);
        String clientSecret = AppPreferences.clientSecret(this);
        if (clientId.isEmpty() || clientSecret.isEmpty()) {
            if (settingsMessage != null) {
                settingsMessage.setText("Import the combined credentials JSON, including client_secret, first.");
            } else {
                renderSettings("Import the combined credentials JSON, including client_secret, first.");
            }
            return;
        }

        screenBeforeAuthorization = screen;
        authorizationUsesPlaylistScope = playlistManagement;
        playlistAuthorizationAction = afterAuthorization;
        authCancelled.set(false);
        if (settingsMessage != null) {
            settingsMessage.setText(playlistManagement
                    ? "Requesting Google permission to manage YouTube playlists…"
                    : "Requesting a Google device sign-in code…");
        }
        ioExecutor.execute(() -> {
            try {
                GoogleOAuth.DeviceCode code = GoogleOAuth.requestDeviceCode(clientId, playlistManagement);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) renderAuthorization(code);
                });
                GoogleOAuth.Token token = GoogleOAuth.waitForToken(
                        clientId, clientSecret, code, authCancelled);
                TokenStore.save(this, token);
                mainHandler.post(() -> {
                    if (authCancelled.get()) return;
                    clearSubscriptionFeedCache();
                    if (playlistManagement) {
                        AppPreferences.setPlaylistScopeGranted(this, true);
                        screen = screenBeforeAuthorization;
                        Runnable action = playlistAuthorizationAction;
                        playlistAuthorizationAction = null;
                        if (action != null) {
                            action.run();
                        } else if (screen == Screen.PLAYLISTS) {
                            accountPlaylistsLoaded = false;
                            fetchAccountPlaylists(false);
                        } else {
                            renderSettings("YouTube playlist management is enabled for this account.");
                        }
                    } else {
                        AppPreferences.setPlaylistScopeGranted(this, false);
                        clearAccountPlaylistState();
                        playlistAuthorizationAction = null;
                        notice = "Google account connected. Your sign-in token is encrypted on this device.";
                        renderHome();
                    }
                });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception exception) {
                String error = friendlyError(exception);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) {
                        playlistAuthorizationAction = null;
                        renderSettings(error);
                    }
                });
            }
        });
    }

    private void renderAuthorization(GoogleOAuth.DeviceCode code) {
        screen = Screen.AUTHORIZATION;
        LinearLayout root = pageRoot();
        root.addView(text(authorizationUsesPlaylistScope
                        ? "Enable YouTube playlist management" : "Connect Google account",
                26, TEXT, true), margins(-1, -2, 0, 2, 0, 10));
        String prompt = authorizationUsesPlaylistScope
                ? "Youtv will request permission to create playlists, add videos, and remove playlist items. It does not request watch history. Review Google's consent screen, then enter this code:"
                : "On a phone or computer, open this address and enter the code below:";
        root.addView(text(prompt, 16, MUTED, false), margins(-1, -2, 0, 0, 0, 8));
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
            playlistAuthorizationAction = null;
            authorizationUsesPlaylistScope = false;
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
            renderSettings("Import the combined API key and OAuth JSON in Settings first.");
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
            notice = "Import the combined API key and OAuth JSON in Settings to search.";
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
        card.setTag("video-card:" + video.id);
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
        if (video.publishedAtMs > 0L) {
            details.addView(text("Uploaded " + relativeTime(video.publishedAtMs), 12, MUTED, false),
                    margins(-1, -2, 0, 3, 0, 0));
        }
        card.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));

        boolean alreadySaved = watchLaterVideoIds.contains(video.id);
        TextView saveButton = button(alreadySaved ? "Saved" : "Save", SURFACE, () -> { });
        saveButton.setTag("watch-later-toggle:" + video.id);
        saveButton.setContentDescription(alreadySaved
                ? "Remove " + video.title + " from Watch Later"
                : "Save " + video.title + " to Watch Later");
        saveButton.setOnClickListener(view -> {
            boolean saved = toggleWatchLater(video);
            ((TextView) view).setText(saved ? "Saved" : "Save");
            view.setContentDescription(saved
                    ? "Remove " + video.title + " from Watch Later"
                    : "Save " + video.title + " to Watch Later");
            if (!saved && screen == Screen.WATCH_LATER) {
                if (card.getParent() instanceof ViewGroup) {
                    ViewGroup list = (ViewGroup) card.getParent();
                    int removedIndex = list.indexOfChild(card);
                    list.removeView(card);
                    if (list.getChildCount() == 0 && list instanceof LinearLayout) {
                        ((LinearLayout) list).addView(text(
                                "Your Watch Later list is empty. Save a video from Home or Search.",
                                16, MUTED, false), margins(-1, -2, 0, 4, 0, 12));
                        View back = getWindow().getDecorView().findViewWithTag("watch-later-back");
                        if (back != null) back.requestFocus();
                    } else if (list.getChildCount() > 0) {
                        int nextIndex = Math.max(0, Math.min(removedIndex, list.getChildCount() - 1));
                        View next = list.getChildAt(nextIndex);
                        if (next != null) next.requestFocus();
                    }
                }
            }
        });
        card.addView(saveButton, margins(dp(100), dp(48), 10, 0, 0, 0));
        boolean inAccountPlaylist = screen == Screen.PLAYLIST_ITEMS;
        TextView playlistButton = button(inAccountPlaylist ? "Remove" : "Add to playlist",
                SURFACE, () -> { });
        playlistButton.setTag((inAccountPlaylist ? "playlist-remove:" : "playlist-add:") + video.id);
        playlistButton.setContentDescription(inAccountPlaylist
                ? "Remove " + video.title + " from "
                        + (selectedPlaylist == null ? "this playlist" : selectedPlaylist.title)
                : "Add " + video.title + " to a YouTube playlist");
        playlistButton.setOnClickListener(view -> {
            if (inAccountPlaylist) removeVideoFromPlaylist(video);
            else openPlaylistPicker(video);
        });
        card.addView(playlistButton, margins(dp(142), dp(48), 0, 0, 0, 0));
        card.setOnClickListener(view -> playVideo(video));
        content.addView(card, margins(-1, -2, 0, 0, 0, 9));
    }

    private boolean toggleWatchLater(YouTubeApi.Video video) {
        if (video.id == null || video.id.isEmpty()) return false;
        if (watchLaterVideoIds.remove(video.id)) {
            for (int index = watchLaterVideos.size() - 1; index >= 0; index--) {
                if (video.id.equals(watchLaterVideos.get(index).id)) {
                    watchLaterVideos.remove(index);
                }
            }
            WatchLaterStore.save(this, watchLaterVideos);
            return false;
        }
        watchLaterVideoIds.add(video.id);
        watchLaterVideos.add(0, video);
        WatchLaterStore.save(this, watchLaterVideos);
        return true;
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
        screenBeforePlayer = screen;
        screen = Screen.PLAYER;
        authCancelled.set(false);
        playerRoot = vertical();
        playerRoot.setBackgroundColor(Color.BLACK);
        playerBar = horizontal();
        playerBar.setGravity(Gravity.CENTER_VERTICAL);
        playerBar.setPadding(dp(18), dp(8), dp(18), dp(8));
        playerBar.setBackgroundColor(BG);
        String backLabel;
        if (screenBeforePlayer == Screen.WATCH_LATER) backLabel = "Back to Watch Later";
        else if (screenBeforePlayer == Screen.PLAYLIST_ITEMS) backLabel = "Back to playlist";
        else if (screenBeforePlayer == Screen.PLAYLISTS) backLabel = "Back to playlists";
        else backLabel = "Back to results";
        playerBar.addView(button(backLabel, SURFACE,
                () -> returnToHome("Playback closed.")), new LinearLayout.LayoutParams(dp(190), dp(48)));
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
        if (screenBeforePlayer == Screen.WATCH_LATER) renderWatchLater();
        else if (screenBeforePlayer == Screen.PLAYLIST_ITEMS) renderPlaylistItems();
        else if (screenBeforePlayer == Screen.PLAYLISTS) renderAccountPlaylists();
        else if (screenBeforePlayer == Screen.PLAYLIST_PICKER) renderPlaylistPicker();
        else if (screenBeforePlayer == Screen.PLAYLIST_CREATE) renderCreatePlaylist();
        else renderHome();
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

    private TextView taggedButton(String label, int color, String tag, Runnable action) {
        TextView view = button(label, color, action);
        view.setTag(tag);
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
