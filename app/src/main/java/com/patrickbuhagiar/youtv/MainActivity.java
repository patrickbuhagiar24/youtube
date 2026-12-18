package com.patrickbuhagiar.youtv;

import android.app.Activity;
import android.app.AlertDialog;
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
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import android.util.LruCache;

/** Remote-friendly YouTube search, subscription uploads, local Watch Later, and playback. */
@UnstableApi
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(10, 12, 16);
    private static final int BG_TOP = Color.rgb(18, 23, 32);
    private static final int SURFACE = Color.rgb(24, 29, 38);
    private static final int SURFACE_ALT = Color.rgb(33, 39, 50);
    private static final int SURFACE_FOCUS = Color.rgb(44, 52, 66);
    private static final int OUTLINE = Color.rgb(54, 63, 78);
    private static final int TEXT = Color.rgb(247, 248, 250);
    private static final int MUTED = Color.rgb(162, 173, 190);
    private static final int RED = Color.rgb(255, 78, 68);
    private static final int GOLD = Color.rgb(255, 207, 111);
    private static final int REQUEST_IMPORT_CREDENTIALS_JSON = 1001;

    private enum Screen {
        HOME, WATCH_LATER, PLAYLISTS, PLAYLIST_ITEMS, PLAYLIST_PICKER,
        PLAYLIST_CREATE, SETTINGS, AUTHORIZATION, PLAYER
    }

    private enum SearchMode {
        VIDEOS, CHANNELS, PLAYLISTS
    }

    private static final class BrowsePage {
        final LinearLayout root;
        final LinearLayout body;

        BrowsePage(LinearLayout root, LinearLayout body) {
            this.root = root;
            this.body = body;
        }
    }

    private static final class AspectRatioFrameLayout extends FrameLayout {
        AspectRatioFrameLayout(android.content.Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            if (widthMode == MeasureSpec.UNSPECIFIED) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int height = Math.round(width * 9f / 16f);
            super.onMeasure(widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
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
    private Screen screenBeforePlaylistItems = Screen.PLAYLISTS;
    private Screen screenBeforePlaylistCreate = Screen.PLAYLISTS;
    private Screen screenBeforeAuthorization = Screen.SETTINGS;
    private Runnable playlistAuthorizationAction;
    private boolean authorizationUsesWriteScope;
    private String notice = "";
    private String lastQuery = "";
    private boolean browsingSearch;
    private SearchMode searchMode = SearchMode.VIDEOS;
    private boolean loading;
    private boolean showingSubscriptions;
    private long dataRequestId;
    private long subscriptionMutationRequestId;
    private boolean subscriptionMutationLoading;
    private List<YouTubeApi.Video> videos = new ArrayList<>();
    private List<YouTubeApi.Channel> channels = new ArrayList<>();
    private String subscriptionListNextPageToken = "";
    private boolean subscriptionListLoadingMore;
    private List<YouTubeApi.Channel> searchChannels = new ArrayList<>();
    private List<YouTubeApi.Playlist> searchPlaylists = new ArrayList<>();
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
    private boolean selectedPlaylistIsAccountOwned;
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
    private ExoPlayer activePlayer;
    private PlayerView activePlayerView;
    private TextView playerStatusView;
    private YouTubeStreamResolver.ResolvedStream resolvedStream;
    private int playerMaxVideoHeight;
    private long playerResolutionRequestId;
    private boolean resumePlaybackOnResume;
    private LinearLayout playerRoot;
    private LinearLayout playerBar;
    private FrameLayout videoSlot;
    private TextView playerSettingsButton;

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
        if (resumePlaybackOnResume && screen == Screen.PLAYER && activePlayer != null) {
            resumePlaybackOnResume = false;
            activePlayer.play();
        }
        if (screen == Screen.HOME && lastQuery.isEmpty() && !showingSubscriptions && !browsingSearch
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
        resumePlaybackOnResume = activePlayer != null && activePlayer.getPlayWhenReady();
        if (resumePlaybackOnResume) activePlayer.pause();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && screen == Screen.PLAYER && activePlayerView != null) {
            enterPlaybackFullscreen();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (screen == Screen.PLAYER) {
            int keyCode = event.getKeyCode();
            boolean keyDown = event.getAction() == KeyEvent.ACTION_DOWN;
            boolean firstPress = keyDown && event.getRepeatCount() == 0;
            switch (keyCode) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    if (firstPress) togglePlayback();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                    if (firstPress) setPlaybackPaused(false);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    if (firstPress) setPlaybackPaused(true);
                    return true;
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_SETTINGS:
                    if (firstPress) showVideoSettings();
                    return true;
                default:
                    break;
            }

            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (playerSettingsButton != null && playerSettingsButton.hasFocus()) {
                    if (firstPress) showVideoSettings();
                    return true;
                }
            }

            boolean playerControlHasFocus = activePlayerView != null
                    && activePlayerView.hasFocus() && !activePlayerView.isFocused();
            if (!playerControlHasFocus) {
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        if (firstPress) seekPlayback(-10);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        if (firstPress) seekPlayback(10);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_NUMPAD_ENTER:
                        if (firstPress) togglePlayback();
                        return true;
                    default:
                        break;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        authCancelled.set(true);
        dataRequestId++;
        subscriptionFeedRequestId++;
        accountPlaylistsRequestId++;
        selectedPlaylistRequestId++;
        playlistMutationRequestId++;
        subscriptionMutationRequestId++;
        destroyPlayer();
        exitPlaybackFullscreen();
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
                    subscriptionMutationRequestId++;
                    subscriptionMutationLoading = false;
                    TokenStore.clear(MainActivity.this);
                    AppPreferences.setWriteScopeGranted(MainActivity.this, false);
                    clearSubscriptionListState();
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
        if (screen == Screen.AUTHORIZATION) {
            authCancelled.set(true);
            playlistAuthorizationAction = null;
            authorizationUsesWriteScope = false;
            renderSettings("Sign-in cancelled.");
        } else if (screen == Screen.PLAYER) {
            returnToHome("Playback closed.");
        } else if (screen == Screen.PLAYLISTS) {
            renderHome();
        } else if (screen == Screen.PLAYLIST_ITEMS) {
            renderPreviousPlaylistScreen(screenBeforePlaylistItems);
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
        if (lastQuery.isEmpty() && !showingSubscriptions && !browsingSearch) {
            ensureLatestSubscriptionFeedLoaded();
        }
        String activeSection = showingSubscriptions ? "subscriptions"
                : (browsingSearch || !lastQuery.isEmpty() ? "search" : "home");
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;

        String heading = showingSubscriptions ? "Subscriptions"
                : (activeSection.equals("search") ? "Search YouTube" : "Home");
        String subtitle = showingSubscriptions ? "Channels you follow on YouTube"
                : (activeSection.equals("search")
                        ? "Find videos, channels and playlists"
                        : "Fresh videos, ready for the big screen");
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout headerCopy = vertical();
        TextView sectionLabel = text(showingSubscriptions ? "YOUR CHANNELS"
                : (activeSection.equals("search") ? "DISCOVER" : "YOUTV · HOME"), 10, RED, true);
        sectionLabel.setLetterSpacing(0.16f);
        headerCopy.addView(sectionLabel);
        headerCopy.addView(text(heading, 25, TEXT, true));
        headerCopy.addView(text(subtitle, 13, MUTED, false));
        header.addView(headerCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        String accountLabel = TokenStore.hasToken(this) ? "Google connected  ✓" : "Connect Google";
        header.addView(taggedButton(accountLabel, SURFACE_ALT, "home-account",
                        this::renderSettings),
                new LinearLayout.LayoutParams(TokenStore.hasToken(this) ? dp(180) : dp(152), dp(44)));
        body.addView(header, margins(-1, -2, 0, 0, 0, 14));

        ScrollView scroll = new ScrollView(this);
        homeScrollView = scroll;
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = vertical();
        content.setClipChildren(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        if (browsingSearch || !lastQuery.isEmpty()) {
            addSearchControls(content);
        }
        if (!notice.isEmpty()) addNoticeCard(content, notice);

        if (showingSubscriptions) {
            LinearLayout sectionHeader = horizontal();
            sectionHeader.setGravity(Gravity.CENTER_VERTICAL);
            sectionHeader.addView(text("Channels you follow", 21, TEXT, true),
                    new LinearLayout.LayoutParams(0, dp(44), 1f));
            sectionHeader.addView(taggedButton(loading ? "Refreshing…" : "Refresh",
                            SURFACE_ALT, "subscriptions-refresh", this::loadSubscriptions),
                    new LinearLayout.LayoutParams(dp(118), dp(40)));
            content.addView(sectionHeader, margins(-1, -2, 0, 2, 0, 10));
            if (loading) {
                content.addView(text("Loading your channels…", 14, MUTED, false),
                        margins(-1, -2, 0, 0, 0, 12));
            }
            if (channels.isEmpty() && !loading && notice.isEmpty()) {
                content.addView(emptyState("No subscriptions yet",
                        "Search for a channel and follow it to see new uploads here."),
                        margins(-1, -2, 0, 0, 0, 14));
            }
            for (YouTubeApi.Channel channel : channels) addChannelCard(content, channel);
            if (!subscriptionListLoadingMore && !subscriptionListNextPageToken.isEmpty()) {
                content.addView(taggedButton("Load more channels", SURFACE_ALT,
                                "subscriptions-load-more", this::loadMoreSubscriptions),
                        margins(dp(190), dp(44), 0, 8, 0, 12));
            }
            if (subscriptionListLoadingMore) {
                content.addView(text("Loading more channels…", 13, MUTED, false),
                        margins(-1, -2, 0, 4, 0, 10));
            }
        } else if (browsingSearch || !lastQuery.isEmpty()) {
            if (loading) {
                content.addView(text("Searching YouTube…", 15, MUTED, false),
                        margins(-1, -2, 0, 2, 0, 12));
            } else if (lastQuery.isEmpty()) {
                content.addView(emptyState("Search YouTube",
                        "Type a title, creator or playlist name to get started."),
                        margins(-1, -2, 0, 0, 0, 14));
            } else if (searchMode == SearchMode.VIDEOS) {
                if (videos.isEmpty()) {
                    content.addView(emptyState("No videos found", "Try another search phrase."),
                            margins(-1, -2, 0, 0, 0, 14));
                } else {
                    addVideoShelf(content, "Video results", videos);
                }
            } else if (searchMode == SearchMode.CHANNELS) {
                content.addView(text("Channel results", 21, TEXT, true),
                        margins(-1, -2, 0, 2, 0, 10));
                if (searchChannels.isEmpty()) {
                    content.addView(emptyState("No channels found", "Try a channel name or handle."),
                            margins(-1, -2, 0, 0, 0, 14));
                } else {
                    for (YouTubeApi.Channel channel : searchChannels) addChannelCard(content, channel);
                }
            } else {
                content.addView(text("Playlist results", 21, TEXT, true),
                        margins(-1, -2, 0, 2, 0, 10));
                if (searchPlaylists.isEmpty()) {
                    content.addView(emptyState("No playlists found", "Try another search phrase."),
                            margins(-1, -2, 0, 0, 0, 14));
                } else {
                    for (YouTubeApi.Playlist playlist : searchPlaylists) {
                        addPlaylistRow(content, playlist, false);
                    }
                }
            }
        } else {
            addHomeHero(content);
            addLatestSubscriptionSection(content);
        }

        setContentView(root);
        if (activeSection.equals("search")) {
            setMenuContentTarget(root, "home-search-field", "home-account");
        } else if (activeSection.equals("subscriptions")) {
            String firstChannelTag = channels.isEmpty() ? "subscriptions-refresh"
                    : "channel-card:" + channels.get(0).id;
            setMenuContentTarget(root, firstChannelTag, "subscriptions-refresh");
        } else {
            setMenuContentTarget(root, "home-featured-hero", "home-account");
        }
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
        } else {
            focusBrowseItem(root, null);
        }
    }

    private BrowsePage browsePage() {
        LinearLayout root = pageRoot();
        root.setPadding(dp(24), dp(12), dp(24), dp(14));
        root.setClipChildren(false);

        LinearLayout topBar = horizontal();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView playMark = text("▶", 14, TEXT, true);
        playMark.setGravity(Gravity.CENTER);
        playMark.setBackground(rounded(RED, 12, 0, Color.TRANSPARENT));
        topBar.addView(playMark, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout brand = vertical();
        brand.setPadding(dp(10), 0, 0, 0);
        brand.addView(text("YOUTV", 19, TEXT, true));
        TextView caption = text("TV VIDEO PLAYER", 8, MUTED, true);
        caption.setLetterSpacing(0.12f);
        brand.addView(caption);
        topBar.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView menuButton = taggedButton("☰  Menu", SURFACE_ALT, "nav-menu",
                this::showNavigationMenu);
        menuButton.setContentDescription("Open navigation menu");
        topBar.addView(menuButton, new LinearLayout.LayoutParams(dp(126), dp(46)));
        root.addView(topBar, margins(-1, dp(50), 0, 0, 0, 12));

        LinearLayout body = vertical();
        body.setClipChildren(false);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        return new BrowsePage(root, body);
    }

    private void showNavigationMenu() {
        String[] items = {"Home", "Search", "Subscriptions", "Watch later", "Playlists", "Settings"};
        new AlertDialog.Builder(this)
                .setTitle("Youtv navigation")
                .setItems(items, (dialog, index) -> {
                    if (index == 0) showHomeFeed();
                    else if (index == 1) openSearch();
                    else if (index == 2) loadSubscriptions();
                    else if (index == 3) renderWatchLater();
                    else if (index == 4) openAccountPlaylists();
                    else if (index == 5) renderSettings();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private String currentFocusTag() {
        View focused = getCurrentFocus();
        Object tag = focused == null ? null : focused.getTag();
        return tag instanceof String ? (String) tag : null;
    }

    private void focusBrowseItem(LinearLayout root, String preferredTag) {
        if (root == null) return;
        if (preferredTag != null && preferredTag.startsWith("nav-")
                && !preferredTag.equals("nav-menu")) {
            preferredTag = null;
        }
        String focusTag = preferredTag;
        mainHandler.post(() -> {
            if (!root.isAttachedToWindow()) return;
            View item = focusTag == null ? null : root.findViewWithTag(focusTag);
            if (item == null) item = root.findViewWithTag("nav-menu");
            if (item != null) item.requestFocus();
        });
    }

    private void setMenuContentTarget(LinearLayout root, String... targetTags) {
        View navigationButton = root.findViewWithTag("nav-menu");
        if (navigationButton == null) return;
        if (navigationButton.getId() == View.NO_ID) {
            navigationButton.setId(View.generateViewId());
        }
        for (String tag : targetTags) {
            View target = root.findViewWithTag(tag);
            if (target == null || !target.isFocusable()) continue;
            if (target.getId() == View.NO_ID) target.setId(View.generateViewId());
            navigationButton.setNextFocusDownId(target.getId());
            target.setNextFocusUpId(navigationButton.getId());
            return;
        }
    }

    private void addSearchControls(LinearLayout content) {
        TextView label = text("SEARCH YOUTUBE", 10, MUTED, true);
        label.setLetterSpacing(0.14f);
        content.addView(label, margins(-1, -2, 0, 0, 0, 7));

        LinearLayout searchRow = horizontal();
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchField = new EditText(this);
        searchField.setSingleLine(true);
        searchField.setTag("home-search-field");
        searchField.setTextSize(17);
        searchField.setTextColor(TEXT);
        searchField.setHintTextColor(MUTED);
        searchField.setHint("Video, channel or playlist");
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        searchField.setPadding(dp(16), dp(10), dp(16), dp(10));
        searchField.setBackground(rounded(SURFACE_ALT, 15, dp(1), OUTLINE));
        searchField.setText(restoreHomeViewStateOnNextRender && pendingHomeSearchText != null
                ? pendingHomeSearchText : lastQuery);
        searchField.setOnFocusChangeListener((view, hasFocus) ->
                view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE_ALT, 15,
                        hasFocus ? dp(2) : dp(1), hasFocus ? RED : OUTLINE)));
        searchField.setOnEditorActionListener((view, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                performSearch(searchField.getText().toString());
                return true;
            }
            return false;
        });
        searchRow.addView(searchField, new LinearLayout.LayoutParams(0, dp(54), 1f));
        searchRow.addView(taggedButton("Search  →", RED, "home-search-submit",
                        () -> performSearch(searchField.getText().toString())),
                margins(dp(132), dp(54), 9, 0, 0, 0));
        content.addView(searchRow, margins(-1, -2, 0, 0, 0, 10));

        HorizontalScrollView modeScroll = new HorizontalScrollView(this);
        modeScroll.setHorizontalScrollBarEnabled(false);
        modeScroll.setClipToPadding(false);
        LinearLayout modes = horizontal();
        modes.setGravity(Gravity.CENTER_VERTICAL);
        modes.addView(text("SEARCH IN", 9, MUTED, true),
                margins(-2, dp(38), 0, 0, 8, 0));
        modes.addView(searchModeChip("Videos", SearchMode.VIDEOS, "search-mode-videos"),
                margins(dp(92), dp(38), 0, 0, 7, 0));
        modes.addView(searchModeChip("Channels", SearchMode.CHANNELS, "search-mode-channels"),
                margins(dp(104), dp(38), 0, 0, 7, 0));
        modes.addView(searchModeChip("Playlists", SearchMode.PLAYLISTS, "search-mode-playlists"),
                new LinearLayout.LayoutParams(dp(100), dp(38)));
        modeScroll.addView(modes, new HorizontalScrollView.LayoutParams(-2, -2));
        content.addView(modeScroll, margins(-1, dp(40), 0, 0, 0, 16));
    }

    private void addNoticeCard(LinearLayout content, String message) {
        TextView noticeView = text(message, 13, GOLD, false);
        noticeView.setPadding(dp(16), dp(13), dp(16), dp(13));
        noticeView.setLineSpacing(dp(2), 1f);
        noticeView.setBackground(rounded(Color.rgb(48, 40, 27), 14, dp(1),
                Color.rgb(92, 72, 44)));
        content.addView(noticeView, margins(-1, -2, 0, 0, 0, 14));
    }

    private void addHomeHero(LinearLayout content) {
        YouTubeApi.Video featured = latestSubscriptionVideos.isEmpty()
                ? null : latestSubscriptionVideos.get(0);
        LinearLayout hero = horizontal();
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(24), dp(20), dp(20), dp(20));
        GradientDrawable heroBackground = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(50, 34, 40), Color.rgb(25, 31, 41), Color.rgb(19, 23, 31)});
        heroBackground.setCornerRadius(dp(24));
        heroBackground.setStroke(dp(1), Color.rgb(76, 55, 63));
        hero.setBackground(heroBackground);
        hero.setClipChildren(false);
        hero.setTag("home-featured-hero");
        hero.setFocusable(true);
        hero.setFocusableInTouchMode(true);
        hero.setClickable(true);
        hero.setContentDescription(featured == null ? "Open YouTube search"
                : "Play featured video: " + featured.title);
        hero.setOnFocusChangeListener((view, hasFocus) -> {
            heroBackground.setStroke(dp(hasFocus ? 2 : 1),
                    hasFocus ? Color.WHITE : Color.rgb(76, 55, 63));
            view.animate().scaleX(hasFocus ? 1.012f : 1f)
                    .scaleY(hasFocus ? 1.012f : 1f).setDuration(110).start();
        });

        LinearLayout copy = vertical();
        TextView eyebrow = text(featured == null
                        ? (TokenStore.hasToken(this) ? "YOUR SUBSCRIPTION FEED" : "WELCOME TO YOUTV")
                        : "PICKED FROM YOUR SUBSCRIPTIONS",
                10, RED, true);
        eyebrow.setLetterSpacing(0.15f);
        copy.addView(eyebrow, margins(-1, -2, 0, 0, 0, 7));
        TextView title = text(featured == null ? "Your next favorite is waiting."
                : featured.title, featured == null ? 25 : 22, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(title, margins(-1, -2, 0, 0, 0, 7));
        String detail = featured == null
                ? (TokenStore.hasToken(this)
                        ? "Catch up on new uploads, or search YouTube for something different."
                        : "Search videos, channels and playlists from one simple TV-friendly screen.")
                : featured.channel + (featured.publishedAtMs > 0L
                        ? "  ·  " + relativeTime(featured.publishedAtMs) : "");
        TextView description = text(detail, 13, MUTED, false);
        description.setMaxLines(2);
        description.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(description, margins(-1, -2, 0, 0, 0, 13));

        boolean compact = getResources().getConfiguration().screenWidthDp < 760;
        LinearLayout actions = horizontal();
        if (compact) actions.setOrientation(LinearLayout.VERTICAL);
        int primaryWidth = compact ? 154 : 136;
        actions.addView(button(featured == null ? "Browse videos" : "Play now", RED,
                        featured == null ? this::openSearch : () -> playVideo(featured)),
                new LinearLayout.LayoutParams(dp(primaryWidth), dp(44)));
        if (featured != null) {
            actions.addView(button("Details", SURFACE_ALT, () -> showVideoDetails(featured)),
                    margins(dp(compact ? 154 : 112), dp(44), compact ? 0 : 8,
                            compact ? 6 : 0, 0, 0));
        } else if (!TokenStore.hasToken(this)) {
            actions.addView(button("Connect Google", SURFACE_ALT, this::renderSettings),
                    margins(dp(compact ? 154 : 142), dp(44), compact ? 0 : 8,
                            compact ? 6 : 0, 0, 0));
        }
        copy.addView(actions);
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, -2, 1f);
        hero.addView(copy, copyParams);

        if (getResources().getConfiguration().screenWidthDp >= 760) {
            FrameLayout artwork = new FrameLayout(this);
            artwork.setBackground(rounded(SURFACE_ALT, 18, 0, Color.TRANSPARENT));
            artwork.setClipToOutline(true);
            if (featured != null && !featured.thumbnailUrl.isEmpty()) {
                ImageView thumbnail = new ImageView(this);
                thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbnail.setContentDescription("Featured video: " + featured.title);
                artwork.addView(thumbnail, new FrameLayout.LayoutParams(-1, -1));
                loadThumbnail(featured.thumbnailUrl, thumbnail);
            } else {
                GradientDrawable artBackground = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{Color.rgb(85, 42, 48), Color.rgb(33, 44, 59)});
                artwork.setBackground(artBackground);
                TextView mark = text("▶", 36, TEXT, true);
                mark.setGravity(Gravity.CENTER);
                artwork.addView(mark, new FrameLayout.LayoutParams(-1, -1));
            }
            if (featured != null) {
                TextView playOverlay = text("▶", 17, TEXT, true);
                playOverlay.setGravity(Gravity.CENTER);
                playOverlay.setBackground(rounded(Color.argb(210, 7, 9, 12), 32, 0,
                        Color.TRANSPARENT));
                FrameLayout.LayoutParams playParams = new FrameLayout.LayoutParams(dp(48), dp(48),
                        Gravity.CENTER);
                artwork.addView(playOverlay, playParams);
            }
            LinearLayout.LayoutParams artworkParams = new LinearLayout.LayoutParams(dp(280), dp(158));
            artworkParams.setMargins(dp(20), 0, 0, 0);
            hero.addView(artwork, artworkParams);
        }
        hero.setOnClickListener(view -> {
            if (featured != null) playVideo(featured);
            else openSearch();
        });
        content.addView(hero, margins(-1, -2, 0, 0, 0, 24));
    }

    private void addVideoShelf(LinearLayout content, String title, List<YouTubeApi.Video> shelfVideos) {
        if (shelfVideos == null || shelfVideos.isEmpty()) return;
        if (title != null && !title.isEmpty()) {
            LinearLayout heading = horizontal();
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(text(title, 21, TEXT, true),
                    new LinearLayout.LayoutParams(0, dp(44), 1f));
            heading.addView(text(String.valueOf(shelfVideos.size()), 12, MUTED, true));
            content.addView(heading, margins(-1, -2, 0, 0, 0, 5));
        }
        LinearLayout videoList = vertical();
        videoList.setClipChildren(false);
        videoList.setPadding(0, dp(5), 0, dp(4));
        for (YouTubeApi.Video video : shelfVideos) addShelfVideoCard(videoList, video);
        content.addView(videoList, margins(-1, -2, 0, 0, 0, 12));
    }

    private void addShelfVideoCard(LinearLayout videoList, YouTubeApi.Video video) {
        LinearLayout card = vertical();
        card.setTag("video-card:" + video.id);
        card.setFocusable(true);
        card.setFocusableInTouchMode(true);
        card.setClickable(true);
        card.setPadding(dp(8), dp(8), dp(8), dp(9));
        card.setBackground(rounded(SURFACE, 18, dp(1), OUTLINE));
        card.setContentDescription("Play " + video.title);
        card.setOnFocusChangeListener((view, hasFocus) -> {
            view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 18,
                    hasFocus ? dp(2) : dp(1), hasFocus ? RED : OUTLINE));
            view.animate().scaleX(hasFocus ? 1.01f : 1f).scaleY(hasFocus ? 1.01f : 1f)
                    .setDuration(110).start();
        });

        AspectRatioFrameLayout thumbnailFrame = new AspectRatioFrameLayout(this);
        thumbnailFrame.setBackground(rounded(SURFACE_ALT, 13, 0, Color.TRANSPARENT));
        thumbnailFrame.setClipToOutline(true);
        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setContentDescription("Thumbnail for " + video.title);
        thumbnailFrame.addView(thumbnail, new FrameLayout.LayoutParams(-1, -1));
        loadThumbnail(video.thumbnailUrl, thumbnail);
        String duration = formatDuration(video.duration);
        if (!duration.isEmpty()) {
            TextView durationTag = text(duration, 11, TEXT, true);
            durationTag.setPadding(dp(6), dp(3), dp(6), dp(3));
            durationTag.setBackground(rounded(Color.rgb(7, 9, 12), 6, 0, Color.TRANSPARENT));
            FrameLayout.LayoutParams durationParams = new FrameLayout.LayoutParams(-2, -2,
                    Gravity.BOTTOM | Gravity.END);
            durationParams.setMargins(0, 0, dp(7), dp(7));
            thumbnailFrame.addView(durationTag, durationParams);
        }
        card.addView(thumbnailFrame, new LinearLayout.LayoutParams(-1, -2));

        TextView name = text(video.title, 15, TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(name, margins(-1, dp(44), 0, 8, 0, 3));
        TextView channel = text(video.channel, 12, MUTED, true);
        channel.setMaxLines(1);
        channel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(channel, margins(-1, -2, 0, 0, 0, 3));
        StringBuilder statsText = new StringBuilder();
        if (video.viewCount > 0L) statsText.append(formatCount(video.viewCount)).append(" views");
        if (video.publishedAtMs > 0L) {
            if (statsText.length() > 0) statsText.append("  ·  ");
            statsText.append(relativeTime(video.publishedAtMs));
        }
        TextView stats = text(statsText.length() == 0 ? "YouTube video" : statsText.toString(),
                11, MUTED, false);
        stats.setMaxLines(1);
        stats.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(stats, margins(-1, -2, 0, 0, 0, 8));

        LinearLayout actions = horizontal();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setClipChildren(false);
        TextView details = shelfActionButton("Details", "Details for " + video.title,
                SURFACE_ALT, () -> showVideoDetails(video));
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, dp(36), 1f);
        detailsParams.setMargins(0, 0, dp(6), 0);
        actions.addView(details, detailsParams);
        boolean alreadySaved = watchLaterVideoIds.contains(video.id);
        TextView save = shelfActionButton(alreadySaved ? "Saved ✓" : "Save",
                alreadySaved ? "Remove " + video.title + " from Watch Later"
                        : "Save " + video.title + " to Watch Later",
                SURFACE_ALT, () -> { });
        save.setTag("watch-later-toggle:" + video.id);
        save.setOnClickListener(view -> {
            boolean saved = toggleWatchLater(video);
            save.setText(saved ? "Saved ✓" : "Save");
            save.setContentDescription(saved ? "Remove " + video.title + " from Watch Later"
                    : "Save " + video.title + " to Watch Later");
            if (!saved && screen == Screen.WATCH_LATER) renderWatchLater();
        });
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(36), 1f);
        saveParams.setMargins(0, 0, dp(6), 0);
        actions.addView(save, saveParams);
        boolean inAccountPlaylist = screen == Screen.PLAYLIST_ITEMS && selectedPlaylistIsAccountOwned;
        TextView playlist = shelfActionButton(inAccountPlaylist ? "Remove" : "List",
                inAccountPlaylist ? "Remove " + video.title + " from this playlist"
                        : "Add " + video.title + " to a YouTube playlist",
                SURFACE_ALT, () -> { });
        playlist.setOnClickListener(view -> {
            if (inAccountPlaylist) removeVideoFromPlaylist(video);
            else openPlaylistPicker(video);
        });
        actions.addView(playlist, new LinearLayout.LayoutParams(0, dp(36), 1f));
        card.addView(actions, new LinearLayout.LayoutParams(-1, dp(38)));
        card.setOnClickListener(view -> playVideo(video));
        videoList.addView(card, margins(-1, -2, 4, 0, 4, 12));
    }

    private TextView shelfActionButton(String label, String description, int color,
                                       Runnable action) {
        TextView view = button(label, color, action);
        view.setTextSize(11);
        view.setPadding(dp(3), dp(5), dp(3), dp(5));
        view.setContentDescription(description);
        return view;
    }

    private void showHomeFeed() {
        dataRequestId++;
        loading = false;
        restoreHomeViewStateOnNextRender = false;
        pendingHomeFocusTag = null;
        pendingHomeSearchText = null;
        pendingHomeScrollY = 0;
        lastQuery = "";
        browsingSearch = false;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        notice = "";
        renderHome();
    }

    private void openSearch() {
        dataRequestId++;
        loading = false;
        restoreHomeViewStateOnNextRender = false;
        pendingHomeFocusTag = null;
        pendingHomeSearchText = null;
        pendingHomeScrollY = 0;
        lastQuery = "";
        browsingSearch = true;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        searchChannels.clear();
        searchPlaylists.clear();
        notice = "";
        renderHome();
        mainHandler.post(() -> {
            if (screen == Screen.HOME && searchField != null) searchField.requestFocus();
        });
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

    private void clearSubscriptionListState() {
        dataRequestId++;
        loading = false;
        showingSubscriptions = false;
        channels.clear();
        subscriptionListNextPageToken = "";
        subscriptionListLoadingMore = false;
        for (YouTubeApi.Channel channel : searchChannels) {
            channel.subscriptionId = "";
            channel.subscriptionStatusKnown = false;
        }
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
        selectedPlaylistIsAccountOwned = false;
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
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCopy = vertical();
        titleCopy.addView(text("Latest from your subscriptions", 21, TEXT, true));
        if (subscriptionFeedLastUpdatedMs > 0L) {
            titleCopy.addView(text("Updated " + relativeTime(subscriptionFeedLastUpdatedMs),
                    11, MUTED, false));
        }
        header.addView(titleCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        if (TokenStore.hasToken(this)) {
            String refreshLabel = subscriptionFeedLoading ? "Refreshing…"
                    : (subscriptionFeedLoadingMore ? "Loading…" : "Refresh");
            header.addView(taggedButton(refreshLabel, SURFACE_ALT, "feed-refresh",
                            this::refreshLatestSubscriptionFeed),
                    new LinearLayout.LayoutParams(dp(116), dp(40)));
        }
        content.addView(header, margins(-1, -2, 0, 0, 0, 7));

        if (!TokenStore.hasToken(this)) {
            content.addView(emptyState("Follow your favorite channels",
                    "Connect Google to see recent public uploads from channels you subscribe to."),
                    margins(-1, -2, 0, 0, 0, 14));
            return;
        }
        if (subscriptionFeedLoading) {
            content.addView(text(latestSubscriptionVideos.isEmpty()
                            ? "Loading recent uploads…" : "Refreshing recent uploads…",
                    13, MUTED, false), margins(-1, -2, 0, 2, 0, 8));
        } else if (subscriptionFeedLoadingMore) {
            content.addView(text("Checking more subscribed channels…", 13, MUTED, false),
                    margins(-1, -2, 0, 2, 0, 8));
        }
        if (!subscriptionFeedError.isEmpty()) {
            addNoticeCard(content, subscriptionFeedError);
        }
        if (latestSubscriptionVideos.isEmpty()) {
            if (!subscriptionFeedLoading && !subscriptionFeedLoadingMore
                    && subscriptionFeedError.isEmpty()) {
                String emptyMessage = AppPreferences.apiKey(this).isEmpty()
                        || AppPreferences.clientId(this).isEmpty()
                        ? "Import credentials in Settings to load your subscription feed."
                        : "No recent public uploads were found in the channels checked so far.";
                content.addView(emptyState("Nothing new just yet", emptyMessage),
                        margins(-1, -2, 0, 0, 0, 14));
            }
        } else {
            addVideoShelf(content, "", latestSubscriptionVideos);
        }
        if (!subscriptionFeedLoading && !subscriptionFeedNextPageToken.isEmpty()) {
            content.addView(taggedButton(subscriptionFeedLoadingMore
                            ? "Loading more…" : "Load more channels", SURFACE_ALT,
                            "feed-load-more", this::loadMoreSubscriptionChannels),
                    margins(dp(220), dp(44), 0, 2, 0, 12));
        }
    }

    private void renderWatchLater() {
        String previousFocusTag = currentFocusTag();
        screen = Screen.WATCH_LATER;
        notice = "";
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = vertical();
        heading.addView(text("Watch later", 25, TEXT, true));
        heading.addView(text("Your saved videos · stored on this device", 13, MUTED, false));
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(text(String.valueOf(watchLaterVideos.size()) + " saved", 12, MUTED, true));
        body.addView(header, margins(-1, -2, 0, 0, 0, 14));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = vertical();
        content.setClipChildren(false);
        if (watchLaterVideos.isEmpty()) {
            content.addView(emptyState("Nothing saved yet",
                    "Save a video from Home or Search and it will be kept on this device."),
                    margins(-1, -2, 0, 4, 0, 12));
        } else {
            addVideoShelf(content, "Saved videos", watchLaterVideos);
        }
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        if (!watchLaterVideos.isEmpty()) {
            setMenuContentTarget(root, "video-card:" + watchLaterVideos.get(0).id);
        }
        focusBrowseItem(root, previousFocusTag);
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
        else renderAccountPlaylists();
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
        String previousFocusTag = currentFocusTag();
        screen = Screen.PLAYLISTS;
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = vertical();
        heading.addView(text("Your playlists", 25, TEXT, true));
        heading.addView(text("Collections from your YouTube account", 13, MUTED, false));
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        if (AppPreferences.writeScopeGranted(this)) {
            header.addView(taggedButton("＋  Create playlist", RED, "playlist-create",
                    this::showCreatePlaylist), new LinearLayout.LayoutParams(dp(178), dp(44)));
        } else {
            header.addView(taggedButton("Enable editing", SURFACE_ALT, "playlist-enable-editing",
                    this::enablePlaylistManagement), new LinearLayout.LayoutParams(dp(160), dp(44)));
        }
        body.addView(header, margins(-1, -2, 0, 0, 0, 10));

        TextView description = text("Your YouTube playlists, separate from the Watch Later list stored on this device.",
                13, MUTED, false);
        description.setLineSpacing(dp(2), 1f);
        body.addView(description, margins(-1, -2, 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = vertical();
        content.setClipChildren(false);
        content.setPadding(0, dp(4), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout actions = horizontal();
        actions.addView(taggedButton(accountPlaylistsLoading ? "Refreshing…" : "Refresh playlists",
                        SURFACE_ALT, "playlists-refresh", () -> fetchAccountPlaylists(false)),
                new LinearLayout.LayoutParams(dp(150), dp(42)));
        if (!AppPreferences.writeScopeGranted(this)) {
            TextView access = text("Browsing is read-only. Editing asks for a separate Google consent.",
                    13, MUTED, false);
            access.setGravity(Gravity.CENTER_VERTICAL);
            actions.addView(access, margins(-1, -2, 0, 0, 0, 0));
        }
        content.addView(actions, margins(-1, -2, 0, 0, 0, 12));

        if (accountPlaylistsLoading) {
            content.addView(text("Loading your playlists…", 15, MUTED, false),
                    margins(-1, -2, 0, 0, 0, 10));
        }
        if (!accountPlaylistsError.isEmpty()) {
            addNoticeCard(content, accountPlaylistsError);
        }
        if (accountPlaylistsLoaded && accountPlaylists.isEmpty() && accountPlaylistsError.isEmpty()
                && !accountPlaylistsLoading) {
            content.addView(emptyState("No playlists found",
                            "Create your first playlist or check back after adding one on YouTube."),
                    margins(-1, -2, 0, 0, 0, 12));
        }
        for (YouTubeApi.Playlist playlist : accountPlaylists) {
            addPlaylistRow(content, playlist, false);
        }
        if (!accountPlaylistsLoading && !accountPlaylistsNextPageToken.isEmpty()) {
            content.addView(taggedButton(accountPlaylistsLoadingMore
                            ? "Loading more…" : "Load more playlists", SURFACE_ALT,
                    "playlists-load-more", () -> fetchAccountPlaylists(true)),
                    margins(dp(220), dp(44), 0, 6, 0, 12));
        }
        if (accountPlaylistsLoadingMore) {
            content.addView(text("Loading more playlists…", 13, MUTED, false),
                    margins(-1, -2, 0, 0, 0, 8));
        }
        setContentView(root);
        if (!accountPlaylists.isEmpty()) {
            setMenuContentTarget(root,
                    "playlist-card:" + accountPlaylists.get(0).id, "playlists-refresh");
        } else {
            setMenuContentTarget(root, "playlist-create",
                    "playlist-enable-editing", "playlists-refresh");
        }
        focusBrowseItem(root, previousFocusTag);
    }

    private void addPlaylistRow(LinearLayout content, YouTubeApi.Playlist playlist, boolean picker) {
        LinearLayout row = horizontal();
        row.setTag("playlist-card:" + playlist.id);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(rounded(SURFACE, 18, dp(1), OUTLINE));
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnFocusChangeListener((view, hasFocus) -> {
            view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 18,
                    hasFocus ? dp(2) : dp(1), hasFocus ? RED : OUTLINE));
            view.animate().scaleX(hasFocus ? 1.008f : 1f).scaleY(hasFocus ? 1.008f : 1f)
                    .setDuration(110).start();
        });

        FrameLayout cover = new FrameLayout(this);
        cover.setBackground(rounded(SURFACE_ALT, 12, 0, Color.TRANSPARENT));
        cover.setClipToOutline(true);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(image, new FrameLayout.LayoutParams(-1, -1));
        if (!playlist.thumbnailUrl.isEmpty()) loadThumbnail(playlist.thumbnailUrl, image);
        else {
            TextView icon = text("▶", 18, RED, true);
            icon.setGravity(Gravity.CENTER);
            cover.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        }
        row.addView(cover, new LinearLayout.LayoutParams(dp(92), dp(56)));

        LinearLayout details = vertical();
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(playlist.title, 16, TEXT, true);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        String privacy = playlist.privacyStatus == null || playlist.privacyStatus.isEmpty()
                ? "" : "  ·  " + playlist.privacyStatus;
        details.addView(name, margins(-1, -2, 0, 0, 0, 4));
        details.addView(text(playlist.itemCount + " videos" + privacy
                        + (playlist.channelTitle.isEmpty() ? "" : "  ·  " + playlist.channelTitle),
                12, MUTED, false), margins(-1, -2, 0, 0, 0, 3));
        if (!playlist.description.isEmpty()) {
            TextView description = text(playlist.description, 11, MUTED, false);
            description.setMaxLines(1);
            description.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details.addView(description, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        detailsParams.setMargins(dp(14), 0, dp(12), 0);
        row.addView(details, detailsParams);
        String actionLabel = picker ? "Add here" : "Open";
        row.addView(button(actionLabel, SURFACE_ALT, () -> {
            if (picker) addVideoToPlaylist(playlistActionVideo, playlist);
            else openPlaylistItems(playlist);
        }), new LinearLayout.LayoutParams(dp(104), dp(40)));
        row.setOnClickListener(view -> {
            if (picker) addVideoToPlaylist(playlistActionVideo, playlist);
            else openPlaylistItems(playlist);
        });
        content.addView(row, margins(-1, -2, 0, 0, 0, 8));
    }

    private void openPlaylistItems(YouTubeApi.Playlist playlist) {
        if (playlist == null) return;
        screenBeforePlaylistItems = screen;
        if (screen == Screen.HOME) captureHomeViewState();
        selectedPlaylist = playlist;
        selectedPlaylistIsAccountOwned = findAccountPlaylist(playlist.id) != null;
        selectedPlaylistVideos.clear();
        selectedPlaylistNextPageToken = "";
        selectedPlaylistLoaded = false;
        selectedPlaylistError = "";
        screen = Screen.PLAYLIST_ITEMS;
        loadSelectedPlaylistPage(false);
    }

    private void loadSelectedPlaylistPage(boolean append) {
        if (selectedPlaylist == null || selectedPlaylistLoading || selectedPlaylistLoadingMore) return;
        if (append && selectedPlaylistNextPageToken.isEmpty()) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        boolean requiresAccountAccess = selectedPlaylistIsAccountOwned;
        if (apiKey.isEmpty() || (requiresAccountAccess
                && (clientId.isEmpty() || !TokenStore.hasToken(this)))) {
            selectedPlaylistError = requiresAccountAccess
                    ? "Import credentials and connect your Google account to load this playlist."
                    : "Import a YouTube API key in Settings to open this public playlist.";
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
                String accessToken = requiresAccountAccess
                        ? GoogleOAuth.freshAccessToken(this, clientId) : "";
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
        String previousFocusTag = currentFocusTag();
        screen = Screen.PLAYLIST_ITEMS;
        if (selectedPlaylist == null) {
            renderAccountPlaylists();
            return;
        }
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(taggedButton("← Back", SURFACE_ALT, "playlist-items-back",
                () -> renderPreviousPlaylistScreen(screenBeforePlaylistItems)),
                new LinearLayout.LayoutParams(dp(112), dp(44)));
        TextView title = text(selectedPlaylist.title, 23, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        header.addView(taggedButton("Refresh", SURFACE_ALT, "playlist-items-refresh",
                () -> loadSelectedPlaylistPage(false)), new LinearLayout.LayoutParams(dp(112), dp(44)));
        body.addView(header, margins(-1, dp(52), 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(12), 0, dp(24));
        scroll.setClipToPadding(false);
        content.setClipChildren(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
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
        if (!selectedPlaylistVideos.isEmpty()) {
            setMenuContentTarget(root,
                    "video-card:" + selectedPlaylistVideos.get(0).id, "playlist-items-refresh");
        } else {
            setMenuContentTarget(root, "playlist-items-refresh",
                    "playlist-items-back");
        }
        focusBrowseItem(root, previousFocusTag);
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
        else renderPlaylistPicker();
    }

    private void renderPlaylistPicker() {
        String previousFocusTag = currentFocusTag();
        screen = Screen.PLAYLIST_PICKER;
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(taggedButton("Back", SURFACE, "playlist-picker-back",
                this::returnFromPlaylistPicker), new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Add to a YouTube playlist", 24, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        header.addView(taggedButton("Create playlist", SURFACE, "playlist-picker-create",
                this::showCreatePlaylist), new LinearLayout.LayoutParams(dp(170), dp(48)));
        body.addView(header, margins(-1, dp(52), 0, 0, 0, 8));

        String videoTitle = playlistActionVideo == null ? "" : playlistActionVideo.title;
        TextView subtitle = text("Choose a destination for “" + videoTitle + "”.",
                15, MUTED, false);
        subtitle.setMaxLines(2);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.addView(subtitle, margins(-1, -2, 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(8), 0, dp(24));
        content.setClipChildren(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (!AppPreferences.writeScopeGranted(this)) {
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
        if (!accountPlaylists.isEmpty()) {
            setMenuContentTarget(root,
                    "playlist-card:" + accountPlaylists.get(0).id, "playlist-picker-create");
        } else {
            setMenuContentTarget(root, "playlist-picker-create",
                    "playlist-picker-back");
        }
        focusBrowseItem(root, previousFocusTag);
    }

    private void returnFromPlaylistPicker() {
        playlistActionVideo = null;
        playlistMutationError = "";
        renderPreviousPlaylistScreen(screenBeforePlaylistPicker);
    }

    private void showCreatePlaylist() {
        if (playlistMutationLoading) return;
        if (!AppPreferences.writeScopeGranted(this)) {
            requestYouTubeWriteAccess(this::showCreatePlaylist);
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
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(taggedButton("Back", SURFACE, "playlist-create-back",
                this::returnFromPlaylistCreate), new LinearLayout.LayoutParams(dp(110), dp(48)));
        TextView title = text("Create YouTube playlist", 24, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        body.addView(header, margins(-1, dp(52), 0, 0, 0, 12));

        TextView help = text("New playlists are created as private. You can change their visibility on YouTube.",
                15, MUTED, false);
        help.setLineSpacing(dp(2), 1f);
        body.addView(help, margins(-1, -2, 0, 10, 0, 14));
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTag("playlist-create-title");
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
        body.addView(input, new LinearLayout.LayoutParams(-1, dp(56)));

        if (!playlistMutationError.isEmpty()) {
            body.addView(text(playlistMutationError, 14, GOLD, false),
                    margins(-1, -2, 0, 12, 0, 8));
        }
        body.addView(button(playlistMutationLoading ? "Creating…" : "Create playlist", RED, () -> {
            pendingPlaylistTitle = input.getText().toString().trim();
            input.setText(pendingPlaylistTitle);
            createAccountPlaylist();
        }), margins(dp(220), dp(50), 0, 14, 0, 8));
        setContentView(root);
        setMenuContentTarget(root, "playlist-create-title", "playlist-create-back");
        if (!playlistMutationLoading) input.requestFocus();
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

    private void requestYouTubeWriteAccess(Runnable afterAuthorization) {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before subscribing or managing playlists.");
            return;
        }
        if (AppPreferences.apiKey(this).isEmpty() || AppPreferences.clientId(this).isEmpty()) {
            renderSettings("Import the combined credentials JSON before subscribing or managing playlists.");
            return;
        }
        if (AppPreferences.writeScopeGranted(this)) {
            if (afterAuthorization != null) afterAuthorization.run();
        } else {
            startGoogleSignIn(true, afterAuthorization);
        }
    }

    private void enablePlaylistManagement() {
        requestYouTubeWriteAccess(() -> {
            accountPlaylistsLoaded = false;
            accountPlaylistsError = "";
            screen = Screen.PLAYLISTS;
            fetchAccountPlaylists(false);
        });
    }

    private void addVideoToPlaylist(YouTubeApi.Video video, YouTubeApi.Playlist playlist) {
        if (video == null || playlist == null) return;
        requestYouTubeWriteAccess(() -> submitAddVideoToPlaylist(video, playlist));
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
        if (!AppPreferences.writeScopeGranted(this)) {
            requestYouTubeWriteAccess(this::createAccountPlaylist);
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
        if (video == null || video.playlistItemId.isEmpty() || selectedPlaylist == null
                || !selectedPlaylistIsAccountOwned) return;
        requestYouTubeWriteAccess(() -> submitRemoveVideoFromPlaylist(video));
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

    private String formatDuration(String isoDuration) {
        if (isoDuration == null || isoDuration.isEmpty()) return "";
        try {
            long seconds = Math.max(0L, Duration.parse(isoDuration).getSeconds());
            long hours = seconds / 3600L;
            long minutes = (seconds % 3600L) / 60L;
            long remaining = seconds % 60L;
            return hours > 0L
                    ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remaining)
                    : String.format(Locale.US, "%d:%02d", minutes, remaining);
        } catch (Exception ignored) {
            return "";
        }
    }

    private String formatCount(long count) {
        if (count >= 1_000_000_000L) return compactCount(count / 1_000_000_000.0) + "B";
        if (count >= 1_000_000L) return compactCount(count / 1_000_000.0) + "M";
        if (count >= 1_000L) return compactCount(count / 1_000.0) + "K";
        return String.valueOf(Math.max(0L, count));
    }

    private String compactCount(double value) {
        String formatted = String.format(Locale.US, "%.1f", value);
        return formatted.endsWith(".0") ? formatted.substring(0, formatted.length() - 2) : formatted;
    }

    private long parseCount(String value) {
        try {
            return Long.parseLong(value == null ? "0" : value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private void renderSettings() {
        renderSettings("");
    }

    private void renderSettings(String message) {
        String previousFocusTag = currentFocusTag();
        screen = Screen.SETTINGS;
        BrowsePage page = browsePage();
        LinearLayout root = page.root;
        LinearLayout body = page.body;
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(taggedButton("← Home", SURFACE_ALT, "settings-back", this::renderHome),
                new LinearLayout.LayoutParams(dp(112), dp(44)));
        TextView title = text("Settings", 26, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        titleParams.setMargins(dp(18), 0, 0, 0);
        header.addView(title, titleParams);
        body.addView(header, margins(-1, dp(52), 0, 0, 0, 12));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = vertical();
        content.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView intro = text("Connect your own Google Cloud project", 20, TEXT, true);
        content.addView(intro, margins(-1, -2, 0, 4, 0, 8));
        TextView help = text("Youtv has no bundled Google credentials. Import one combined JSON file containing the YouTube Data API v3 key and an OAuth client for TVs / limited-input devices. For a personal account, set the OAuth audience to External (testing) and add that account as a test user. Follow the project's Personal OAuth setup guide.",
                15, MUTED, false);
        help.setLineSpacing(dp(3), 1f);
        content.addView(help, margins(-1, -2, 0, 0, 0, 18));

        content.addView(text("Combined API and OAuth credentials", 15, TEXT, true),
                margins(-1, -2, 0, 0, 0, 7));
        content.addView(taggedButton("Import credentials JSON", SURFACE, "settings-import",
                        this::chooseCredentialsJson),
                margins(dp(250), dp(48), 0, 0, 0, 8));
        TextView importHelp = text("The file needs client_id, client_secret, and youtube_api_key. The OAuth ID and secret must come from the same TV / limited-input client.",
                14, MUTED, false);
        importHelp.setLineSpacing(dp(2), 1f);
        content.addView(importHelp, margins(-1, -2, 0, 0, 0, 16));

        TextView security = text("The API key and OAuth client credentials stay in app-private storage. OAuth tokens are encrypted with Android Keystore. Keep the combined JSON file private and never commit it.",
                14, MUTED, false);
        content.addView(security, margins(-1, -2, 0, 0, 0, 16));

        content.addView(taggedButton("Sign in with Google", SURFACE, "settings-sign-in",
                        this::startGoogleSignIn),
                margins(dp(220), dp(50), 0, 0, 0, 10));
        TextView playlistHelp = text("Browsing subscriptions and playlists uses read-only YouTube access. Following or unfollowing channels, creating playlists, adding videos, or removing playlist items asks for a separate Google permission before the first write. Youtv does not access watch history.",
                14, MUTED, false);
        playlistHelp.setLineSpacing(dp(2), 1f);
        content.addView(playlistHelp, margins(-1, -2, 0, 0, 0, 12));

        if (TokenStore.hasToken(this)) {
            TextView account = text("Google account is connected. You can load subscriptions and YouTube playlists from the home screen.",
                    15, MUTED, false);
            content.addView(account, margins(-1, -2, 0, 0, 0, 10));
            if (AppPreferences.writeScopeGranted(this)) {
                content.addView(text("Channel and playlist actions are enabled for this account.",
                        14, MUTED, false), margins(-1, -2, 0, 0, 0, 8));
            } else {
                content.addView(taggedButton("Enable channel & playlist actions", SURFACE,
                        "settings-enable-writing", () -> startGoogleSignIn(true, null)),
                        margins(dp(270), dp(48), 0, 0, 0, 10));
            }
            content.addView(taggedButton("Sign out on this device", SURFACE, "settings-sign-out",
                            this::signOut),
                    margins(dp(230), dp(48), 0, 0, 0, 12));
        }

        settingsMessage = text(message, 15, GOLD, false);
        settingsMessage.setLineSpacing(dp(2), 1f);
        content.addView(settingsMessage, margins(-1, -2, 0, 8, 0, 12));
        setContentView(root);
        setMenuContentTarget(root, "settings-import", "settings-sign-in",
                "settings-enable-writing", "settings-sign-out", "settings-back");
        focusBrowseItem(root, previousFocusTag);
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
        subscriptionMutationRequestId++;
        subscriptionMutationLoading = false;
        TokenStore.clear(this);
        AppPreferences.setWriteScopeGranted(this, false);
        clearSubscriptionListState();
        clearSubscriptionFeedCache();
        clearAccountPlaylistState();
        videos.clear();
        notice = "";
        authCancelled.set(true);
        playlistAuthorizationAction = null;
        authorizationUsesWriteScope = false;
        renderSettings("Google account disconnected on this device.");
    }

    private void startGoogleSignIn() {
        startGoogleSignIn(false, null);
    }

    private void startGoogleSignIn(boolean writeAccess, Runnable afterAuthorization) {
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
        authorizationUsesWriteScope = writeAccess;
        playlistAuthorizationAction = afterAuthorization;
        authCancelled.set(false);
        if (settingsMessage != null) {
            settingsMessage.setText(writeAccess
                    ? "Requesting Google permission to follow channels and manage playlists…"
                    : "Requesting a Google device sign-in code…");
        }
        ioExecutor.execute(() -> {
            try {
                GoogleOAuth.DeviceCode code = GoogleOAuth.requestDeviceCode(clientId, writeAccess);
                mainHandler.post(() -> {
                    if (!authCancelled.get()) renderAuthorization(code);
                });
                GoogleOAuth.Token token = GoogleOAuth.waitForToken(
                        clientId, clientSecret, code, authCancelled);
                TokenStore.save(this, token);
                mainHandler.post(() -> {
                    if (authCancelled.get()) return;
                    clearSubscriptionFeedCache();
                    if (writeAccess) {
                        AppPreferences.setWriteScopeGranted(this, true);
                        screen = screenBeforeAuthorization;
                        Runnable action = playlistAuthorizationAction;
                        playlistAuthorizationAction = null;
                        if (action != null) {
                            action.run();
                        } else if (screen == Screen.PLAYLISTS) {
                            accountPlaylistsLoaded = false;
                            fetchAccountPlaylists(false);
                        } else {
                            renderSettings("Channel and playlist actions are enabled for this account.");
                        }
                    } else {
                        AppPreferences.setWriteScopeGranted(this, false);
                        clearSubscriptionListState();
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
        root.addView(text(authorizationUsesWriteScope
                        ? "Enable channel and playlist actions" : "Connect Google account",
                26, TEXT, true), margins(-1, -2, 0, 2, 0, 10));
        String prompt = authorizationUsesWriteScope
                ? "Youtv will request permission to subscribe to or unsubscribe from channels, create playlists, add videos, and remove playlist items. It does not request watch history. Review Google's consent screen, then enter this code:"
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
            authorizationUsesWriteScope = false;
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
        if (screen == Screen.HOME) captureHomeViewState();
        channels.clear();
        subscriptionListNextPageToken = "";
        showingSubscriptions = true;
        browsingSearch = false;
        lastQuery = "";
        videos.clear();
        searchChannels.clear();
        searchPlaylists.clear();
        fetchSubscriptionListPage("", false);
    }

    private void loadMoreSubscriptions() {
        if (subscriptionListNextPageToken.isEmpty() || subscriptionListLoadingMore) return;
        fetchSubscriptionListPage(subscriptionListNextPageToken, true);
    }

    private void fetchSubscriptionListPage(String pageToken, boolean append) {
        if (!TokenStore.hasToken(this)) {
            renderSettings("Connect a Google account before loading subscriptions.");
            return;
        }
        String clientId = AppPreferences.clientId(this);
        if (clientId.isEmpty()) {
            renderSettings("Import the combined credentials JSON in Settings first.");
            return;
        }
        loading = !append;
        subscriptionListLoadingMore = append;
        showingSubscriptions = true;
        long requestId = ++dataRequestId;
        notice = "";
        renderHome();
        ioExecutor.execute(() -> {
            YouTubeApi.SubscriptionPage result = null;
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                result = YouTubeApi.subscriptionPage(accessToken, pageToken);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            YouTubeApi.SubscriptionPage loadedPage = result;
            String loadError = error;
            mainHandler.post(() -> {
                if (requestId != dataRequestId) return;
                loading = false;
                subscriptionListLoadingMore = false;
                if (loadError != null) {
                    notice = loadError;
                } else if (loadedPage != null) {
                    if (!append) channels.clear();
                    channels.addAll(loadedPage.channels);
                    subscriptionListNextPageToken = loadedPage.nextPageToken;
                    notice = "";
                }
                if (screen == Screen.HOME) renderHome();
            });
        });
    }

    private TextView searchModeChip(String label, SearchMode mode, String tag) {
        int fill = searchMode == mode ? RED : SURFACE_ALT;
        TextView chip = taggedButton(label, fill, tag, () -> selectSearchMode(mode));
        chip.setTextSize(13);
        return chip;
    }

    private void selectSearchMode(SearchMode mode) {
        if (mode == null || searchMode == mode) return;
        String pendingQuery = searchField == null ? lastQuery : searchField.getText().toString();
        if (screen == Screen.HOME) captureHomeViewState();
        searchMode = mode;
        if (!lastQuery.isEmpty()) {
            performSearch(lastQuery);
        } else {
            pendingHomeSearchText = pendingQuery;
            renderHome();
        }
    }

    private void performSearch(String query) {
        performSearch(query, "");
    }

    private void performSearch(String query, String channelId) {
        long requestId = ++dataRequestId;
        loading = false;
        String cleaned = query == null ? "" : query.trim();
        if (cleaned.isEmpty()) {
            restoreHomeViewStateOnNextRender = false;
            pendingHomeFocusTag = null;
            pendingHomeSearchText = null;
            lastQuery = "";
            browsingSearch = true;
            showingSubscriptions = false;
            videos.clear();
            searchChannels.clear();
            searchPlaylists.clear();
            notice = "";
            renderHome();
            if (searchField != null) searchField.requestFocus();
            return;
        }
        if (channelId != null && !channelId.isEmpty()) searchMode = SearchMode.VIDEOS;
        String apiKey = AppPreferences.apiKey(this);
        if (apiKey.isEmpty()) {
            notice = "Import the combined credentials JSON in Settings to search.";
            renderSettings(notice);
            return;
        }
        SearchMode requestedMode = searchMode;
        lastQuery = cleaned;
        browsingSearch = true;
        showingSubscriptions = false;
        videos.clear();
        channels.clear();
        searchChannels.clear();
        searchPlaylists.clear();
        loading = true;
        notice = "";
        renderHome();
        ioExecutor.execute(() -> {
            List<YouTubeApi.Video> foundVideos = null;
            List<YouTubeApi.Channel> foundChannels = null;
            List<YouTubeApi.Playlist> foundPlaylists = null;
            String error = null;
            try {
                if (requestedMode == SearchMode.VIDEOS) {
                    foundVideos = YouTubeApi.searchVideos(apiKey, cleaned, channelId);
                } else if (requestedMode == SearchMode.CHANNELS) {
                    foundChannels = YouTubeApi.searchChannels(apiKey, cleaned);
                } else {
                    foundPlaylists = YouTubeApi.searchPlaylists(apiKey, cleaned);
                }
            } catch (Exception exception) {
                error = friendlyError(exception);
            }

            List<YouTubeApi.Video> videoResult = foundVideos;
            List<YouTubeApi.Channel> channelResult = foundChannels;
            List<YouTubeApi.Playlist> playlistResult = foundPlaylists;
            String searchError = error;
            mainHandler.post(() -> {
                if (requestId != dataRequestId) return;
                videos = videoResult == null ? new ArrayList<>() : videoResult;
                searchChannels = channelResult == null ? new ArrayList<>() : channelResult;
                searchPlaylists = playlistResult == null ? new ArrayList<>() : playlistResult;
                loading = false;
                notice = searchError == null ? "" : searchError;
                if (screen == Screen.HOME) renderHome();
            });
        });
    }

    private void addVideoCard(LinearLayout content, YouTubeApi.Video video) {
        LinearLayout card = horizontal();
        card.setTag("video-card:" + video.id);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(rounded(SURFACE, 18, dp(1), OUTLINE));
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((view, hasFocus) -> {
            view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 18,
                    hasFocus ? dp(2) : dp(1), hasFocus ? RED : OUTLINE));
            view.animate().scaleX(hasFocus ? 1.008f : 1f).scaleY(hasFocus ? 1.008f : 1f)
                    .setDuration(110).start();
        });

        FrameLayout thumbnailFrame = new FrameLayout(this);
        thumbnailFrame.setBackground(rounded(SURFACE_ALT, 13, 0, Color.TRANSPARENT));
        thumbnailFrame.setClipToOutline(true);
        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setContentDescription("Thumbnail for " + video.title);
        thumbnailFrame.addView(thumbnail, new FrameLayout.LayoutParams(-1, -1));
        loadThumbnail(video.thumbnailUrl, thumbnail);
        String duration = formatDuration(video.duration);
        if (!duration.isEmpty()) {
            TextView durationTag = text(duration, 11, TEXT, true);
            durationTag.setPadding(dp(6), dp(3), dp(6), dp(3));
            durationTag.setBackground(rounded(Color.rgb(7, 9, 12), 6, 0, Color.TRANSPARENT));
            FrameLayout.LayoutParams durationParams = new FrameLayout.LayoutParams(-2, -2,
                    Gravity.BOTTOM | Gravity.END);
            durationParams.setMargins(0, 0, dp(7), dp(7));
            thumbnailFrame.addView(durationTag, durationParams);
        }
        card.addView(thumbnailFrame, new LinearLayout.LayoutParams(dp(178), dp(100)));

        LinearLayout details = vertical();
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(video.title, 17, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView channel = text(video.channel, 13, MUTED, true);
        channel.setMaxLines(1);
        StringBuilder metadata = new StringBuilder();
        if (video.viewCount > 0L) metadata.append(formatCount(video.viewCount)).append(" views");
        if (video.publishedAtMs > 0L) {
            if (metadata.length() > 0) metadata.append("  ·  ");
            metadata.append(relativeTime(video.publishedAtMs));
        }
        if (metadata.length() == 0) metadata.append("YouTube video");
        TextView stats = text(metadata.toString(), 12, MUTED, false);
        stats.setMaxLines(1);
        details.addView(title, margins(-1, -2, 0, 0, 0, 6));
        details.addView(channel, margins(-1, -2, 0, 0, 0, 3));
        details.addView(stats, margins(-1, -2, 0, 0, 0, 3));
        if (!video.description.isEmpty()) {
            TextView description = text(video.description, 12, MUTED, false);
            description.setMaxLines(2);
            description.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details.addView(description, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(0, -2, 1f);
        detailParams.setMargins(dp(16), 0, dp(14), 0);
        card.addView(details, detailParams);

        LinearLayout actions = vertical();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.addView(button("Details", SURFACE_ALT, () -> showVideoDetails(video)),
                new LinearLayout.LayoutParams(dp(112), dp(36)));
        boolean alreadySaved = watchLaterVideoIds.contains(video.id);
        TextView saveButton = button(alreadySaved ? "Saved ✓" : "Save", SURFACE_ALT, () -> { });
        saveButton.setTag("watch-later-toggle:" + video.id);
        saveButton.setContentDescription(alreadySaved
                ? "Remove " + video.title + " from Watch Later"
                : "Save " + video.title + " to Watch Later");
        saveButton.setOnClickListener(view -> {
            boolean saved = toggleWatchLater(video);
            ((TextView) view).setText(saved ? "Saved ✓" : "Save");
            view.setContentDescription(saved
                    ? "Remove " + video.title + " from Watch Later"
                    : "Save " + video.title + " to Watch Later");
            if (!saved && screen == Screen.WATCH_LATER) {
                if (card.getParent() instanceof ViewGroup) {
                    ViewGroup list = (ViewGroup) card.getParent();
                    int removedIndex = list.indexOfChild(card);
                    list.removeView(card);
                    if (list.getChildCount() == 0 && list instanceof LinearLayout) {
                        ((LinearLayout) list).addView(emptyState("Nothing saved yet",
                                "Save a video from Home or Search and it will be kept on this device."),
                                margins(-1, -2, 0, 4, 0, 12));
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
        actions.addView(saveButton, margins(dp(112), dp(36), 0, 5, 0, 0));
        boolean inAccountPlaylist = screen == Screen.PLAYLIST_ITEMS && selectedPlaylistIsAccountOwned;
        TextView playlistButton = button(inAccountPlaylist ? "Remove from list" : "Add to playlist",
                SURFACE_ALT, () -> { });
        playlistButton.setTag((inAccountPlaylist ? "playlist-remove:" : "playlist-add:") + video.id);
        playlistButton.setContentDescription(inAccountPlaylist
                ? "Remove " + video.title + " from "
                        + (selectedPlaylist == null ? "this playlist" : selectedPlaylist.title)
                : "Add " + video.title + " to a YouTube playlist");
        playlistButton.setOnClickListener(view -> {
            if (inAccountPlaylist) removeVideoFromPlaylist(video);
            else openPlaylistPicker(video);
        });
        actions.addView(playlistButton, margins(dp(112), dp(36), 0, 5, 0, 0));
        card.addView(actions);
        card.setOnClickListener(view -> playVideo(video));
        content.addView(card, margins(-1, -2, 0, 0, 0, 10));
    }

    private void showVideoDetails(YouTubeApi.Video video) {
        if (video == null) return;
        String apiKey = AppPreferences.apiKey(this);
        if (video.metadataLoaded || apiKey.isEmpty()) {
            showVideoDetailsDialog(video);
            return;
        }
        AlertDialog loadingDialog = new AlertDialog.Builder(this)
                .setTitle("Video details")
                .setMessage("Loading metadata from YouTube…")
                .setNegativeButton("Close", null)
                .create();
        loadingDialog.show();
        ioExecutor.execute(() -> {
            YouTubeApi.Video details = null;
            String error = null;
            try {
                details = YouTubeApi.videoDetails(apiKey, video.id);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            YouTubeApi.Video loadedDetails = details;
            String loadError = error;
            mainHandler.post(() -> {
                if (isFinishing()) return;
                if (loadingDialog.isShowing()) loadingDialog.dismiss();
                if (loadError != null) {
                    Toast.makeText(this, loadError, Toast.LENGTH_LONG).show();
                } else {
                    showVideoDetailsDialog(loadedDetails == null ? video : loadedDetails);
                }
            });
        });
    }

    private void showVideoDetailsDialog(YouTubeApi.Video video) {
        StringBuilder message = new StringBuilder();
        message.append(video.channel);
        if (video.publishedAtMs > 0L) {
            message.append("\nUploaded ").append(relativeTime(video.publishedAtMs));
        }
        if (video.duration != null && !video.duration.isEmpty()) {
            message.append("\nDuration: ").append(formatDuration(video.duration));
        }
        if (video.viewCount > 0L) message.append("\nViews: ").append(formatCount(video.viewCount));
        if (video.likeCount > 0L) message.append("\nLikes: ").append(formatCount(video.likeCount));
        if (video.commentCount > 0L) message.append("\nComments: ").append(formatCount(video.commentCount));
        if (video.categoryId != null && !video.categoryId.isEmpty()) {
            message.append("\nCategory ID: ").append(video.categoryId);
        }
        if (video.description != null && !video.description.isEmpty()) {
            message.append("\n\n").append(video.description.trim());
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(video.title)
                .setMessage(message.toString())
                .setPositiveButton("Play video", (window, which) -> playVideo(video))
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(RED);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(MUTED);
        });
        dialog.show();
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
        card.setTag("channel-card:" + channel.id);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(12), dp(12), dp(12));
        card.setBackground(rounded(SURFACE, 18, dp(1), OUTLINE));
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((view, hasFocus) -> {
            view.setBackground(rounded(hasFocus ? SURFACE_FOCUS : SURFACE, 18,
                    hasFocus ? dp(2) : dp(1), hasFocus ? RED : OUTLINE));
            view.animate().scaleX(hasFocus ? 1.008f : 1f).scaleY(hasFocus ? 1.008f : 1f)
                    .setDuration(110).start();
        });

        FrameLayout avatarFrame = new FrameLayout(this);
        TextView initial = text(channel.title.isEmpty() ? "Y"
                : channel.title.substring(0, 1).toUpperCase(Locale.ROOT), 20, TEXT, true);
        initial.setGravity(Gravity.CENTER);
        GradientDrawable avatarBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{RED, Color.rgb(129, 44, 63)});
        avatarBg.setShape(GradientDrawable.OVAL);
        initial.setBackground(avatarBg);
        avatarFrame.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        if (!channel.thumbnailUrl.isEmpty()) {
            ImageView avatar = new ImageView(this);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setBackground(rounded(SURFACE_ALT, 40, 0, Color.TRANSPARENT));
            avatar.setClipToOutline(true);
            avatarFrame.addView(avatar, new FrameLayout.LayoutParams(-1, -1));
            loadThumbnail(channel.thumbnailUrl, avatar);
        }
        card.addView(avatarFrame, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout details = vertical();
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(channel.title, 17, TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        StringBuilder stats = new StringBuilder();
        if (!channel.customUrl.isEmpty()) stats.append(channel.customUrl.startsWith("@")
                ? channel.customUrl : "@" + channel.customUrl);
        if (!channel.subscriberCount.isEmpty()) {
            if (stats.length() > 0) stats.append("  ·  ");
            stats.append(formatCount(parseCount(channel.subscriberCount))).append(" subscribers");
        } else if (channel.metadataLoaded) {
            if (stats.length() > 0) stats.append("  ·  ");
            stats.append("Subscribers hidden");
        }
        if (!channel.videoCount.isEmpty()) {
            if (stats.length() > 0) stats.append("  ·  ");
            stats.append(formatCount(parseCount(channel.videoCount))).append(" videos");
        }
        if (stats.length() == 0) stats.append("YouTube channel");
        TextView metadata = text(stats.toString(), 12, RED, true);
        metadata.setMaxLines(1);
        TextView description = text(channel.description.isEmpty()
                        ? "Open channel details and recent uploads." : channel.description,
                12, MUTED, false);
        description.setMaxLines(2);
        description.setEllipsize(android.text.TextUtils.TruncateAt.END);
        details.addView(title, margins(-1, -2, 0, 0, 0, 3));
        details.addView(metadata, margins(-1, -2, 0, 0, 0, 3));
        details.addView(description, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        detailsParams.setMargins(dp(14), 0, dp(14), 0);
        card.addView(details, detailsParams);

        LinearLayout actions = vertical();
        actions.addView(taggedButton("Details", SURFACE_ALT, "channel-details:" + channel.id,
                        () -> showChannelDetails(channel)),
                new LinearLayout.LayoutParams(dp(108), dp(34)));
        actions.addView(taggedButton("Videos", SURFACE_ALT, "channel-videos:" + channel.id,
                        () -> performSearch(channel.title, channel.id)),
                margins(dp(108), dp(34), 0, 4, 0, 0));
        String subscriptionLabel = !TokenStore.hasToken(this) ? "Connect"
                : !channel.subscriptionStatusKnown ? "Check"
                : channel.subscriptionId.isEmpty() ? "Subscribe" : "Unsubscribe";
        int subscriptionColor = channel.subscriptionStatusKnown && channel.subscriptionId.isEmpty()
                ? RED : SURFACE_ALT;
        TextView subscriptionButton = taggedButton(subscriptionLabel, subscriptionColor,
                "channel-subscription:" + channel.id, () -> handleChannelSubscription(channel));
        subscriptionButton.setContentDescription(subscriptionLabel + " " + channel.title);
        actions.addView(subscriptionButton, margins(dp(108), dp(34), 0, 4, 0, 0));
        card.addView(actions);
        card.setOnClickListener(view -> showChannelDetails(channel));
        content.addView(card, margins(-1, -2, 0, 0, 0, 10));
    }

    private void handleChannelSubscription(YouTubeApi.Channel channel) {
        if (channel == null) return;
        if (subscriptionMutationLoading) {
            Toast.makeText(this, "A YouTube account action is already in progress.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!TokenStore.hasToken(this)) {
            if (AppPreferences.apiKey(this).isEmpty() || AppPreferences.clientId(this).isEmpty()
                    || AppPreferences.clientSecret(this).isEmpty()) {
                renderSettings("Import the combined credentials JSON before connecting to subscribe.");
            } else {
                startGoogleSignIn();
            }
            return;
        }
        if (!channel.subscriptionStatusKnown) {
            refreshChannelSubscriptionStatus(channel);
            return;
        }
        requestYouTubeWriteAccess(() -> {
            if (channel.subscriptionId.isEmpty()) {
                performSubscriptionMutation(channel, true);
            } else {
                new AlertDialog.Builder(this)
                        .setTitle("Unsubscribe from this channel?")
                        .setMessage("You can follow the channel again at any time.")
                        .setNegativeButton("Keep following", null)
                        .setPositiveButton("Unsubscribe",
                                (dialog, which) -> performSubscriptionMutation(channel, false))
                        .show();
            }
        });
    }

    private void refreshChannelSubscriptionStatus(YouTubeApi.Channel channel) {
        String clientId = AppPreferences.clientId(this);
        if (clientId.isEmpty()) {
            renderSettings("Import your combined OAuth credentials in Settings first.");
            return;
        }
        if (subscriptionMutationLoading) return;
        subscriptionMutationLoading = true;
        long requestId = ++subscriptionMutationRequestId;
        notice = "Checking your subscription status…";
        if (screen == Screen.HOME) {
            captureHomeViewState();
            renderHome();
        }
        ioExecutor.execute(() -> {
            String subscriptionId = "";
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                subscriptionId = YouTubeApi.subscriptionIdForChannel(accessToken, channel.id);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            String resultId = subscriptionId;
            String resultError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != subscriptionMutationRequestId) return;
                subscriptionMutationLoading = false;
                if (resultError != null) {
                    notice = resultError;
                    Toast.makeText(this, resultError, Toast.LENGTH_LONG).show();
                } else {
                    updateChannelSubscriptionState(channel.id, resultId);
                    notice = "";
                }
                if (screen == Screen.HOME) {
                    captureHomeViewState();
                    renderHome();
                }
            });
        });
    }

    private void performSubscriptionMutation(YouTubeApi.Channel channel, boolean subscribe) {
        if (subscriptionMutationLoading || channel == null) return;
        String apiKey = AppPreferences.apiKey(this);
        String clientId = AppPreferences.clientId(this);
        if (apiKey.isEmpty() || clientId.isEmpty()) {
            renderSettings("Import the combined API key and OAuth client credentials first.");
            return;
        }
        subscriptionMutationLoading = true;
        notice = subscribe ? "Subscribing to " + channel.title + "…"
                : "Unsubscribing from " + channel.title + "…";
        if (screen == Screen.HOME) {
            captureHomeViewState();
            renderHome();
        }
        long requestId = ++subscriptionMutationRequestId;
        String subscriptionId = channel.subscriptionId;
        ioExecutor.execute(() -> {
            String createdSubscriptionId = "";
            String error = null;
            try {
                String accessToken = GoogleOAuth.freshAccessToken(this, clientId);
                if (subscribe) {
                    createdSubscriptionId = YouTubeApi.subscribeToChannel(apiKey, accessToken, channel.id);
                } else {
                    YouTubeApi.unsubscribeFromChannel(apiKey, accessToken, subscriptionId);
                }
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            String resultSubscriptionId = createdSubscriptionId;
            String mutationError = error;
            mainHandler.post(() -> {
                if (isFinishing() || requestId != subscriptionMutationRequestId) return;
                subscriptionMutationLoading = false;
                if (mutationError != null) {
                    notice = mutationError;
                    Toast.makeText(this, mutationError, Toast.LENGTH_LONG).show();
                } else {
                    updateChannelSubscriptionState(channel.id, subscribe ? resultSubscriptionId : "");
                    if (!subscribe && showingSubscriptions) {
                        for (int index = channels.size() - 1; index >= 0; index--) {
                            if (channel.id.equals(channels.get(index).id)) channels.remove(index);
                        }
                    }
                    clearSubscriptionFeedCache();
                    notice = "";
                    Toast.makeText(this, subscribe ? "Subscribed to " + channel.title
                            : "Unsubscribed from " + channel.title, Toast.LENGTH_SHORT).show();
                }
                if (screen == Screen.HOME) {
                    captureHomeViewState();
                    renderHome();
                }
            });
        });
    }

    private void updateChannelSubscriptionState(String channelId, String subscriptionId) {
        for (YouTubeApi.Channel channel : channels) {
            if (channelId.equals(channel.id)) {
                channel.subscriptionId = subscriptionId;
                channel.subscriptionStatusKnown = true;
            }
        }
        for (YouTubeApi.Channel channel : searchChannels) {
            if (channelId.equals(channel.id)) {
                channel.subscriptionId = subscriptionId;
                channel.subscriptionStatusKnown = true;
            }
        }
    }

    private void showChannelDetails(YouTubeApi.Channel channel) {
        if (channel == null) return;
        if (channel.metadataLoaded || AppPreferences.apiKey(this).isEmpty()) {
            showChannelDetailsDialog(channel);
            return;
        }
        AlertDialog loadingDialog = new AlertDialog.Builder(this)
                .setTitle("Channel details")
                .setMessage("Loading channel metadata…")
                .setNegativeButton("Close", null)
                .create();
        loadingDialog.show();
        String apiKey = AppPreferences.apiKey(this);
        ioExecutor.execute(() -> {
            YouTubeApi.Channel details = null;
            String error = null;
            try {
                details = YouTubeApi.channelDetails(apiKey, channel.id);
            } catch (Exception exception) {
                error = friendlyError(exception);
            }
            YouTubeApi.Channel loadedDetails = details;
            String loadError = error;
            mainHandler.post(() -> {
                if (isFinishing()) return;
                if (loadingDialog.isShowing()) loadingDialog.dismiss();
                if (loadError != null) {
                    Toast.makeText(this, loadError, Toast.LENGTH_LONG).show();
                    return;
                }
                YouTubeApi.Channel detail = loadedDetails == null ? channel : loadedDetails;
                detail.subscriptionId = channel.subscriptionId;
                detail.subscriptionStatusKnown = channel.subscriptionStatusKnown;
                replaceChannelDetails(detail);
                showChannelDetailsDialog(detail);
            });
        });
    }

    private void replaceChannelDetails(YouTubeApi.Channel updated) {
        for (int index = 0; index < channels.size(); index++) {
            if (updated.id.equals(channels.get(index).id)) channels.set(index, updated);
        }
        for (int index = 0; index < searchChannels.size(); index++) {
            if (updated.id.equals(searchChannels.get(index).id)) searchChannels.set(index, updated);
        }
    }

    private void showChannelDetailsDialog(YouTubeApi.Channel channel) {
        StringBuilder message = new StringBuilder();
        if (!channel.customUrl.isEmpty()) message.append(channel.customUrl);
        if (!channel.subscriberCount.isEmpty()) {
            appendDetail(message, formatCount(parseCount(channel.subscriberCount)) + " subscribers");
        } else if (channel.metadataLoaded) {
            appendDetail(message, "Subscriber count hidden");
        }
        if (!channel.videoCount.isEmpty()) {
            appendDetail(message, formatCount(parseCount(channel.videoCount)) + " videos");
        }
        if (!channel.viewCount.isEmpty()) {
            appendDetail(message, formatCount(parseCount(channel.viewCount)) + " total views");
        }
        if (channel.publishedAtMs > 0L) {
            appendDetail(message, "Joined " + relativeTime(channel.publishedAtMs));
        }
        if (!channel.description.isEmpty()) appendDetail(message, "\n" + channel.description.trim());
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(channel.title)
                .setMessage(message.length() == 0 ? "Channel metadata is not available." : message.toString())
                .setNeutralButton("View videos", (window, which) -> performSearch(channel.title, channel.id))
                .setPositiveButton("Done", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(RED);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(MUTED);
        });
        dialog.show();
    }

    private void appendDetail(StringBuilder builder, String value) {
        if (builder.length() > 0) builder.append('\n');
        builder.append(value);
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
        if (activePlayer != null || activePlayerView != null) destroyPlayer();
        screenBeforePlayer = screen;
        screen = Screen.PLAYER;
        playerMaxVideoHeight = 0;
        final long resolutionRequestId = ++playerResolutionRequestId;
        final String videoId = video.id;
        final String apiKey = AppPreferences.apiKey(this);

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
        playerBar.setVisibility(View.GONE);

        videoSlot = new FrameLayout(this);
        videoSlot.setBackgroundColor(Color.BLACK);
        playerRoot.addView(videoSlot, new LinearLayout.LayoutParams(-1, 0, 1f));

        activePlayerView = new PlayerView(this);
        activePlayerView.setBackgroundColor(Color.BLACK);
        activePlayerView.setUseController(true);
        activePlayerView.setControllerShowTimeoutMs(5000);
        activePlayerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        activePlayerView.setKeepContentOnPlayerReset(true);
        activePlayerView.setFocusable(true);
        activePlayerView.setFocusableInTouchMode(true);
        videoSlot.addView(activePlayerView, new FrameLayout.LayoutParams(-1, -1));

        activePlayer = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(10_000L)
                .setSeekForwardIncrementMs(10_000L)
                .setHandleAudioBecomingNoisy(true)
                .build();
        activePlayerView.setPlayer(activePlayer);
        activePlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (resolutionRequestId != playerResolutionRequestId || screen != Screen.PLAYER) return;
                if (playbackState == Player.STATE_READY) {
                    hidePlayerStatus();
                } else if (playbackState == Player.STATE_BUFFERING
                        && activePlayer != null && activePlayer.getCurrentPosition() == 0L) {
                    setPlayerStatus("Buffering native stream…");
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (resolutionRequestId != playerResolutionRequestId || screen != Screen.PLAYER) return;
                String detail = error.getMessage();
                if (detail == null || detail.trim().isEmpty()) detail = error.getErrorCodeName();
                setPlayerStatus("Native playback failed\n" + detail);
            }
        });

        playerStatusView = text("Resolving a native YouTube stream…", 16, TEXT, true);
        playerStatusView.setGravity(Gravity.CENTER);
        playerStatusView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        playerStatusView.setPadding(dp(28), dp(18), dp(28), dp(18));
        playerStatusView.setFocusable(false);
        playerStatusView.setClickable(false);
        videoSlot.addView(playerStatusView, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        playerSettingsButton = button("⚙", SURFACE_ALT, this::showVideoSettings);
        playerSettingsButton.setTextSize(22);
        playerSettingsButton.setContentDescription("Video settings");
        playerSettingsButton.setTag("player-settings");
        addPlayerSettingsButton();
        setContentView(playerRoot);
        activePlayerView.requestFocus(View.FOCUS_DOWN);
        enterPlaybackFullscreen();

        ioExecutor.execute(() -> {
            YouTubeStreamResolver.ResolvedStream resolved = null;
            Exception resolutionError = null;
            try {
                resolved = YouTubeStreamResolver.resolve(videoId, apiKey);
            } catch (Exception exception) {
                resolutionError = exception;
            }
            YouTubeStreamResolver.ResolvedStream result = resolved;
            Exception error = resolutionError;
            mainHandler.post(() -> {
                if (isFinishing() || screen != Screen.PLAYER
                        || playerResolutionRequestId != resolutionRequestId || activePlayer == null) return;
                if (error != null) {
                    setPlayerStatus("Could not resolve a native stream.\n" + friendlyError(error));
                    return;
                }
                resolvedStream = result;
                if (result != null && !result.title.isEmpty()) title.setText(result.title);
                setPlayerStatus("Starting " + (result == null ? "native playback" : result.sourceSummary()) + "…");
                prepareResolvedStream(0L, true);
            });
        });
    }

    private void addPlayerSettingsButton() {
        if (videoSlot == null || playerSettingsButton == null
                || playerSettingsButton.getParent() != null) return;
        FrameLayout.LayoutParams settingsParams = new FrameLayout.LayoutParams(dp(54), dp(54),
                Gravity.TOP | Gravity.END);
        settingsParams.setMargins(0, dp(18), dp(18), 0);
        videoSlot.addView(playerSettingsButton, settingsParams);
    }

    private void enterPlaybackFullscreen() {
        if (playerBar != null) playerBar.setVisibility(View.GONE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void exitPlaybackFullscreen() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(0);
    }

    private void prepareResolvedStream(long startPositionMs, boolean playWhenReady) {
        if (activePlayer == null || resolvedStream == null) return;
        try {
            MediaSource mediaSource = YouTubeMediaSourceFactory.create(
                    resolvedStream, playerMaxVideoHeight);
            if (resolvedStream.isAdaptiveManifest()) applyTrackSelectionLimit(playerMaxVideoHeight);
            activePlayer.setMediaSource(mediaSource, Math.max(0L, startPositionMs));
            activePlayer.prepare();
            activePlayer.setPlayWhenReady(playWhenReady);
        } catch (Exception exception) {
            setPlayerStatus("Could not prepare native playback.\n" + friendlyError(exception));
        }
    }

    private void applyTrackSelectionLimit(int maxHeight) {
        if (activePlayer == null) return;
        TrackSelectionParameters.Builder parameters = activePlayer.getTrackSelectionParameters().buildUpon();
        if (maxHeight <= 0) parameters.clearVideoSizeConstraints();
        else parameters.setMaxVideoSize(Integer.MAX_VALUE, maxHeight);
        activePlayer.setTrackSelectionParameters(parameters.build());
    }

    private void setPlaybackQuality(int maxHeight) {
        playerMaxVideoHeight = Math.max(0, maxHeight);
        if (activePlayer == null || resolvedStream == null) return;
        if (resolvedStream.isAdaptiveManifest()) {
            applyTrackSelectionLimit(playerMaxVideoHeight);
            return;
        }
        long positionMs = Math.max(0L, activePlayer.getCurrentPosition());
        boolean wasPlaying = activePlayer.getPlayWhenReady();
        setPlayerStatus("Switching playback quality…");
        prepareResolvedStream(positionMs, wasPlaying);
    }

    private void seekPlayback(int seconds) {
        if (activePlayer == null) return;
        long position = Math.max(0L, activePlayer.getCurrentPosition() + seconds * 1000L);
        long duration = activePlayer.getDuration();
        if (duration >= 0L) position = Math.min(position, duration);
        activePlayer.seekTo(position);
        if (activePlayerView != null) activePlayerView.showController();
    }

    private void togglePlayback() {
        if (activePlayer == null) return;
        if (activePlayer.getPlayWhenReady()) activePlayer.pause();
        else activePlayer.play();
        if (activePlayerView != null) activePlayerView.showController();
    }

    private void setPlaybackPaused(boolean paused) {
        if (activePlayer == null) return;
        if (paused) activePlayer.pause();
        else activePlayer.play();
        if (activePlayerView != null) activePlayerView.showController();
    }

    private void setPlayerStatus(String message) {
        if (playerStatusView == null) return;
        playerStatusView.setText(message == null ? "" : message);
        playerStatusView.setVisibility(View.VISIBLE);
    }

    private void hidePlayerStatus() {
        if (playerStatusView != null) playerStatusView.setVisibility(View.GONE);
    }

    private void showVideoSettings() {
        if (screen != Screen.PLAYER) return;
        String[] settings = {"Playback quality", "Playback speed"};
        new AlertDialog.Builder(this)
                .setTitle("Video settings")
                .setItems(settings, (dialog, index) -> {
                    if (index == 0) showPlaybackQualityOptions();
                    else showPlaybackSpeedOptions();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showPlaybackQualityOptions() {
        String[] labels = {"Auto", "144p", "240p", "360p", "480p", "720p HD",
                "1080p HD", "1440p", "2160p"};
        int[] heights = {0, 144, 240, 360, 480, 720, 1080, 1440, 2160};
        new AlertDialog.Builder(this)
                .setTitle("Playback quality")
                .setItems(labels, (dialog, index) -> setPlaybackQuality(heights[index]))
                .setNegativeButton("Back", (dialog, which) -> showVideoSettings())
                .show();
    }

    private void showPlaybackSpeedOptions() {
        String[] labels = {"0.25×", "0.5×", "0.75×", "Normal (1×)",
                "1.25×", "1.5×", "1.75×", "2×"};
        float[] values = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
        new AlertDialog.Builder(this)
                .setTitle("Playback speed")
                .setItems(labels, (dialog, index) -> {
                    if (activePlayer != null) activePlayer.setPlaybackSpeed(values[index]);
                })
                .setNegativeButton("Back", (dialog, which) -> showVideoSettings())
                .show();
    }

    private void returnToHome(String message) {
        exitPlaybackFullscreen();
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
        playerResolutionRequestId++;
        if (activePlayerView != null) {
            activePlayerView.setPlayer(null);
            if (videoSlot != null) videoSlot.removeView(activePlayerView);
            activePlayerView = null;
        }
        if (activePlayer != null) {
            activePlayer.release();
            activePlayer = null;
        }
        resolvedStream = null;
        playerStatusView = null;
        playerRoot = null;
        playerBar = null;
        videoSlot = null;
        playerSettingsButton = null;
        playerMaxVideoHeight = 0;
        resumePlaybackOnResume = false;
    }

    private String friendlyError(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.trim().isEmpty()) return "Request failed. Check the network and project setup.";
        return message;
    }

    private LinearLayout pageRoot() {
        LinearLayout root = vertical();
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BG_TOP, BG, BG});
        root.setBackground(background);
        root.setPadding(dp(34), dp(22), dp(34), dp(22));
        return root;
    }

    private LinearLayout emptyState(String title, String message) {
        LinearLayout panel = vertical();
        panel.setPadding(dp(20), dp(18), dp(20), dp(18));
        panel.setBackground(rounded(SURFACE, 18, dp(1), OUTLINE));
        panel.addView(text(title, 17, TEXT, true), margins(-1, -2, 0, 0, 0, 5));
        TextView description = text(message, 13, MUTED, false);
        description.setLineSpacing(dp(2), 1f);
        panel.addView(description, new LinearLayout.LayoutParams(-1, -2));
        return panel;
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
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        view.setIncludeFontPadding(true);
        return view;
    }

    private TextView taggedButton(String label, int color, String tag, Runnable action) {
        TextView view = button(label, color, action);
        view.setTag(tag);
        return view;
    }

    private TextView button(String label, int color, Runnable action) {
        TextView view = text(label, 14, TEXT, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(13), dp(8), dp(13), dp(8));
        view.setBackground(rounded(color, 14, dp(1), color == RED ? RED : OUTLINE));
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setClickable(true);
        view.setStateListAnimator(null);
        view.setOnFocusChangeListener((target, hasFocus) -> {
            int base = color == RED ? RED : (hasFocus ? SURFACE_FOCUS : color);
            int border = hasFocus ? Color.WHITE : (color == RED ? RED : OUTLINE);
            target.setBackground(rounded(base, 14, hasFocus ? dp(2) : dp(1), border));
            target.animate().scaleX(hasFocus ? 1.035f : 1f).scaleY(hasFocus ? 1.035f : 1f)
                    .setDuration(115).start();
            target.setElevation(hasFocus ? dp(4) : 0);
        });
        view.setOnClickListener(target -> {
            if (action != null) action.run();
        });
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
