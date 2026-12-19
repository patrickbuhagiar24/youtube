package com.patrickbuhagiar.tvplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebExtensionController;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** A video-first Android TV browser powered by the Gecko browser engine. */
public class MainActivity extends Activity {
    private static final String PREF_ADBLOCK = "ad_block_enabled";
    private static final String PREF_ADBLOCK_EXTENSION = "adblock_extension_installed";
    private static final String ADBLOCK_EXTENSION_URI = "resource://android/assets/youtv-adblock/";
    private static final String ADBLOCK_EXTENSION_ID = "youtv-video-adblock@youtv.local";

    private final AtomicInteger blockedCount = new AtomicInteger(0);
    private EditText addressBar;
    private TextView blockStatus;
    private TextView pageStatus;
    private TextView goButton;
    private TextView blockButton;
    private TextView backButton;
    private TextView forwardButton;
    private TextView refreshButton;
    private TextView homeButton;
    private ProgressBar progressBar;
    private LinearLayout browserRoot;
    private LinearLayout headerBar;
    private LinearLayout controlsBar;
    private GeckoView geckoView;
    private GeckoRuntime geckoRuntime;
    private GeckoSession geckoSession;
    private WebExtensionController extensionController;
    private WebExtension adBlockExtension;
    private boolean extensionBusy;
    private boolean filterInstallFailed;
    private String homeDataUri;
    private boolean adBlockEnabled;
    private boolean showingHome = true;
    private boolean canGoBack;
    private boolean canGoForward;
    private boolean videoFullscreen;
    private int previousSystemUiVisibility;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(11, 16, 32));
        getWindow().setNavigationBarColor(Color.rgb(11, 16, 32));
        adBlockEnabled = getPreferences(MODE_PRIVATE).getBoolean(PREF_ADBLOCK, true);
        buildBrowser();
        showHome();
    }

    private void buildBrowser() {
        browserRoot = new LinearLayout(this);
        browserRoot.setOrientation(LinearLayout.VERTICAL);
        browserRoot.setBackgroundColor(Color.rgb(11, 16, 32));
        browserRoot.setFocusableInTouchMode(true);
        setContentView(browserRoot);

        headerBar = new LinearLayout(this);
        headerBar.setOrientation(LinearLayout.HORIZONTAL);
        headerBar.setGravity(Gravity.CENTER_VERTICAL);
        headerBar.setPadding(dp(16), dp(5), dp(16), dp(3));
        headerBar.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        browserRoot.addView(headerBar, new LinearLayout.LayoutParams(-1, dp(56)));

        TextView brandMark = new TextView(this);
        brandMark.setText("▶");
        brandMark.setTextColor(Color.WHITE);
        brandMark.setTextSize(18);
        brandMark.setGravity(Gravity.CENTER);
        brandMark.setBackground(roundRect(0xFF7567F8, dp(11)));
        headerBar.addView(brandMark, new LinearLayout.LayoutParams(dp(34), dp(34)));

        TextView brand = new TextView(this);
        brand.setText("YOUTV");
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(13);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(dp(62), -2);
        brandParams.leftMargin = dp(8);
        headerBar.addView(brand, brandParams);

        addressBar = new EditText(this);
        addressBar.setSingleLine(true);
        addressBar.setTextSize(15);
        addressBar.setHintTextColor(0xFF8D96AB);
        addressBar.setTextColor(Color.WHITE);
        addressBar.setHint("Cari video / masukkan alamat situs");
        addressBar.setPadding(dp(14), 0, dp(10), 0);
        addressBar.setContentDescription("Alamat situs atau pencarian video");
        addressBar.setId(View.generateViewId());
        addressBar.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        addressBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        addressBar.setSelectAllOnFocus(true);
        addressBar.setBackground(roundRect(0xFF182238, dp(14)));
        addressBar.setFocusable(true);
        addressBar.setFocusableInTouchMode(true);
        addressBar.setOnFocusChangeListener((v, focused) -> {
            GradientDrawable background = roundRect(0xFF182238, dp(14));
            if (focused) background.setStroke(dp(2), 0xFF7567F8);
            v.setBackground(background);
        });
        LinearLayout.LayoutParams addressParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        addressParams.leftMargin = dp(10);
        headerBar.addView(addressBar, addressParams);
        addressBar.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH ||
                    (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                navigate(addressBar.getText().toString());
                return true;
            }
            return false;
        });

        goButton = makeButton("↵", true);
        goButton.setContentDescription("Buka alamat atau cari");
        goButton.setId(View.generateViewId());
        LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(dp(42), dp(40));
        goParams.leftMargin = dp(6);
        headerBar.addView(goButton, goParams);
        goButton.setOnClickListener(v -> navigate(addressBar.getText().toString()));

        blockButton = makeButton("", false);
        blockButton.setContentDescription("Aktifkan atau nonaktifkan adblock");
        blockButton.setId(View.generateViewId());
        LinearLayout.LayoutParams adParams = new LinearLayout.LayoutParams(dp(92), dp(40));
        adParams.leftMargin = dp(6);
        headerBar.addView(blockButton, adParams);
        blockButton.setOnClickListener(v -> toggleAdBlock());
        updateBlockButton(blockButton);

        controlsBar = new LinearLayout(this);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setGravity(Gravity.CENTER_VERTICAL);
        controlsBar.setPadding(dp(16), 0, dp(16), dp(3));
        controlsBar.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        browserRoot.addView(controlsBar, new LinearLayout.LayoutParams(-1, dp(38)));

        backButton = makeButton("‹", false);
        forwardButton = makeButton("›", false);
        refreshButton = makeButton("↻", false);
        homeButton = makeButton("⌂", false);
        backButton.setContentDescription("Kembali");
        forwardButton.setContentDescription("Maju");
        refreshButton.setContentDescription("Muat ulang");
        homeButton.setContentDescription("Beranda video");
        backButton.setId(View.generateViewId());
        forwardButton.setId(View.generateViewId());
        refreshButton.setId(View.generateViewId());
        homeButton.setId(View.generateViewId());
        addControl(controlsBar, backButton, dp(36), 2);
        addControl(controlsBar, forwardButton, dp(36), 2);
        addControl(controlsBar, refreshButton, dp(36), 2);
        addControl(controlsBar, homeButton, dp(38), 6);
        backButton.setOnClickListener(v -> { if (canGoBack) geckoSession.goBack(); else showHome(); });
        forwardButton.setOnClickListener(v -> { if (canGoForward) geckoSession.goForward(); });
        refreshButton.setOnClickListener(v -> { if (showingHome) showHome(); else geckoSession.reload(); });
        homeButton.setOnClickListener(v -> showHome());

        pageStatus = new TextView(this);
        pageStatus.setText("Beranda · Situs video");
        pageStatus.setTextColor(0xFF909AB1);
        pageStatus.setTextSize(11);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -2, 1f);
        statusParams.leftMargin = dp(16);
        controlsBar.addView(pageStatus, statusParams);

        blockStatus = new TextView(this);
        blockStatus.setTextColor(0xFF4DE2C5);
        blockStatus.setTextSize(11);
        controlsBar.addView(blockStatus, new LinearLayout.LayoutParams(-2, -2));
        updateBlockStatus();

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF7567F8));
        progressBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFF7567F8));
        browserRoot.addView(progressBar, new LinearLayout.LayoutParams(-1, dp(2)));

        createGeckoEngine();
        geckoView = new GeckoView(this);
        geckoView.setFocusable(true);
        geckoView.setFocusableInTouchMode(true);
        geckoView.setId(View.generateViewId());
        browserRoot.addView(geckoView, new LinearLayout.LayoutParams(-1, 0, 1f));
        geckoView.setSession(geckoSession);
        geckoView.setNextFocusUpId(addressBar.getId());
        addressBar.setNextFocusRightId(goButton.getId());
        addressBar.setNextFocusDownId(geckoView.getId());
        goButton.setNextFocusLeftId(addressBar.getId());
        goButton.setNextFocusRightId(blockButton.getId());
        goButton.setNextFocusDownId(geckoView.getId());
        blockButton.setNextFocusLeftId(goButton.getId());
        blockButton.setNextFocusDownId(geckoView.getId());
        backButton.setNextFocusRightId(forwardButton.getId());
        forwardButton.setNextFocusLeftId(backButton.getId());
        forwardButton.setNextFocusRightId(refreshButton.getId());
        refreshButton.setNextFocusLeftId(forwardButton.getId());
        refreshButton.setNextFocusRightId(homeButton.getId());
        homeButton.setNextFocusLeftId(refreshButton.getId());
        homeButton.setNextFocusRightId(addressBar.getId());
        addressBar.setNextFocusLeftId(homeButton.getId());
        blockButton.setNextFocusRightId(backButton.getId());
        backButton.setNextFocusLeftId(blockButton.getId());
        backButton.setNextFocusDownId(geckoView.getId());
        forwardButton.setNextFocusDownId(geckoView.getId());
        refreshButton.setNextFocusDownId(geckoView.getId());
        homeButton.setNextFocusDownId(geckoView.getId());
    }

    private void createGeckoEngine() {
        ContentBlocking.Settings contentBlockingSettings = new ContentBlocking.Settings.Builder()
                .cookieBehavior(adBlockEnabled
                        ? ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS
                        : ContentBlocking.CookieBehavior.ACCEPT_ALL)
                .antiTracking(adBlockEnabled
                        ? ContentBlocking.AntiTracking.DEFAULT
                        : ContentBlocking.AntiTracking.NONE)
                .enhancedTrackingProtectionLevel(adBlockEnabled
                        ? ContentBlocking.EtpLevel.DEFAULT
                        : ContentBlocking.EtpLevel.NONE)
                .build();

        GeckoRuntimeSettings runtimeSettings = new GeckoRuntimeSettings.Builder()
                .contentBlocking(contentBlockingSettings)
                .build();
        geckoRuntime = GeckoRuntime.create(getApplicationContext(), runtimeSettings);
        extensionController = geckoRuntime.getWebExtensionController();
        geckoSession = new GeckoSession();
        geckoSession.open(geckoRuntime);
        geckoSession.getSettings().setUseTrackingProtection(adBlockEnabled);

        geckoSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onLocationChange(GeckoSession session, String url,
                    java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                showingHome = url != null && url.equals(homeDataUri);
                addressBar.setText(showingHome || url == null ? "" : url);
                if (showingHome) pageStatus.setText("Beranda · Situs video");
            }

            @Override public void onCanGoBack(GeckoSession session, boolean value) { canGoBack = value; }
            @Override public void onCanGoForward(GeckoSession session, boolean value) { canGoForward = value; }
        });

        geckoSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onTitleChange(GeckoSession session, String title) {
                if (!showingHome && title != null && !title.isEmpty()) pageStatus.setText(title);
            }

            @Override
            public void onFullScreen(GeckoSession session, boolean fullScreen) {
                setVideoFullscreen(fullScreen);
            }
        });

        geckoSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession session, String url) {
                progressBar.setProgress(0);
                progressBar.setVisibility(View.VISIBLE);
                pageStatus.setText("Memuat halaman…");
            }

            @Override
            public void onProgressChange(GeckoSession session, int progress) {
                progressBar.setProgress(progress);
            }

            @Override
            public void onPageStop(GeckoSession session, boolean success) {
                progressBar.setVisibility(View.INVISIBLE);
                if (!success) pageStatus.setText("Halaman tidak dapat dimuat");
                else if (showingHome) geckoView.requestFocus();
            }
        });

        geckoSession.setContentBlockingDelegate(new ContentBlocking.Delegate() {
            @Override
            public void onContentBlocked(GeckoSession session, ContentBlocking.BlockEvent event) {
                blockedCount.incrementAndGet();
                updateBlockStatus();
            }
        });
        syncAdBlockExtension();
    }

    private void addControl(LinearLayout row, TextView control, int width, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, dp(32));
        params.rightMargin = dp(margin);
        row.addView(control, params);
    }

    private TextView makeButton(String text, boolean primary) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(Color.WHITE);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setBackground(roundRect(primary ? 0xFF7567F8 : 0xFF182238, dp(12)));
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setClickable(true);
        button.setOnFocusChangeListener((v, focused) -> {
            v.setScaleX(focused ? 1.04f : 1f);
            v.setScaleY(focused ? 1.04f : 1f);
            v.setBackground(roundRect(focused ? 0xFF7567F8 : (primary ? 0xFF7567F8 : 0xFF182238), dp(12)));
        });
        return button;
    }

    private void toggleAdBlock() {
        adBlockEnabled = !adBlockEnabled;
        getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_ADBLOCK, adBlockEnabled).apply();
        applyTrackingProtection();
        syncAdBlockExtension();
        updateBlockButton(blockButton);
        updateBlockStatus();
        if (!showingHome && geckoSession != null) geckoSession.reload();
    }

    private void applyTrackingProtection() {
        if (geckoRuntime == null || geckoSession == null) return;
        ContentBlocking.Settings settings = geckoRuntime.getSettings().getContentBlocking();
        settings.setCookieBehavior(adBlockEnabled
                ? ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS
                : ContentBlocking.CookieBehavior.ACCEPT_ALL);
        settings.setAntiTracking(adBlockEnabled
                ? ContentBlocking.AntiTracking.DEFAULT
                : ContentBlocking.AntiTracking.NONE);
        settings.setEnhancedTrackingProtectionLevel(adBlockEnabled
                ? ContentBlocking.EtpLevel.DEFAULT
                : ContentBlocking.EtpLevel.NONE);
        geckoSession.getSettings().setUseTrackingProtection(adBlockEnabled);
    }

    private void syncAdBlockExtension() {
        if (extensionController == null || extensionBusy) return;
        if (adBlockEnabled) {
            if (adBlockExtension != null) return;
            extensionBusy = true;
            filterInstallFailed = false;
            updateBlockStatus();
            extensionController.ensureBuiltIn(ADBLOCK_EXTENSION_URI, ADBLOCK_EXTENSION_ID).accept(extension -> {
                adBlockExtension = extension;
                getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_ADBLOCK_EXTENSION, true).apply();
                extensionBusy = false;
                if (!adBlockEnabled) removeAdBlockExtension(extension);
                else {
                    if (!showingHome) geckoSession.reload();
                    updateBlockStatus();
                }
            }, error -> {
                extensionBusy = false;
                filterInstallFailed = true;
                updateBlockStatus();
            });
        } else if (adBlockExtension != null) {
            removeAdBlockExtension(adBlockExtension);
        } else if (getPreferences(MODE_PRIVATE).getBoolean(PREF_ADBLOCK_EXTENSION, false)) {
            extensionBusy = true;
            extensionController.ensureBuiltIn(ADBLOCK_EXTENSION_URI, ADBLOCK_EXTENSION_ID).accept(extension -> {
                adBlockExtension = extension;
                extensionBusy = false;
                removeAdBlockExtension(extension);
            }, error -> {
                extensionBusy = false;
                filterInstallFailed = true;
                updateBlockStatus();
            });
        }
    }

    private void removeAdBlockExtension(WebExtension extension) {
        extensionBusy = true;
        extensionController.uninstall(extension).accept(unused -> {
            adBlockExtension = null;
            getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_ADBLOCK_EXTENSION, false).apply();
            extensionBusy = false;
            if (adBlockEnabled) syncAdBlockExtension();
            else if (!showingHome) geckoSession.reload();
            updateBlockStatus();
        }, error -> {
            extensionBusy = false;
            filterInstallFailed = true;
            updateBlockStatus();
        });
    }

    private void updateBlockButton(View button) {
        if (button instanceof TextView) {
            ((TextView) button).setText(adBlockEnabled ? "AD ✓" : "AD OFF");
            ((TextView) button).setTextColor(adBlockEnabled ? 0xFF4DE2C5 : 0xFFB8C0D0);
        }
    }

    private void updateBlockStatus() {
        if (blockStatus == null) return;
        if (!adBlockEnabled) {
            blockStatus.setText("Adblock nonaktif");
            blockStatus.setTextColor(0xFF909AB1);
        } else if (filterInstallFailed) {
            blockStatus.setText("ETP aktif · filter video gagal dimuat");
            blockStatus.setTextColor(0xFFFFC46B);
        } else if (extensionBusy || adBlockExtension == null) {
            blockStatus.setText("Memuat filter video…");
            blockStatus.setTextColor(0xFF4DE2C5);
        } else {
            blockStatus.setText("Filter video + ETP · " + blockedCount.get() + " tracker");
            blockStatus.setTextColor(0xFF4DE2C5);
        }
    }

    private void navigate(String input) {
        String value = input == null ? "" : input.trim();
        if (value.isEmpty()) return;
        hideKeyboard();
        addressBar.clearFocus();
        String destination;
        if (value.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) {
            destination = value;
        } else if (value.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}(:\\d+)?(/.*)?$")) {
            destination = "https://" + value;
        } else {
            destination = "https://www.youtube.com/results?search_query=" + Uri.encode(value);
        }
        showingHome = false;
        pageStatus.setText("Memuat halaman…");
        geckoSession.loadUri(destination);
    }

    private void showHome() {
        showingHome = true;
        addressBar.setText("");
        pageStatus.setText("Beranda · Situs video");
        String encoded = Base64.encodeToString(homeHtml().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        homeDataUri = "data:text/html;base64," + encoded;
        geckoSession.loadUri(homeDataUri);
    }

    private String homeHtml() {
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
                "<style>*{box-sizing:border-box}body{margin:0;background:#0b1020;color:#f4f6ff;font-family:Arial,sans-serif}" +
                ".wrap{max-width:1180px;margin:0 auto;padding:38px 46px 30px}.eyebrow{color:#a59cff;font-size:13px;font-weight:700;letter-spacing:3px}" +
                "h1{font-size:46px;line-height:1.1;margin:12px 0 10px;letter-spacing:-1.5px}.sub{color:#9ca8bf;font-size:18px;margin:0 0 26px}" +
                ".grid{display:flex;gap:18px;flex-wrap:wrap}.card{width:calc(33.333% - 12px);min-width:180px;min-height:128px;padding:20px;border:1px solid #25314a;" +
                "border-radius:18px;background:linear-gradient(145deg,#17233a,#111a2d);color:white;text-decoration:none;display:flex;flex-direction:column;justify-content:space-between;transition:.15s}" +
                ".card:focus,.card:hover{outline:3px solid #7567f8;background:#202c4b;transform:scale(1.03)}.icon{font-size:25px}.name{font-size:18px;font-weight:700}.desc{font-size:13px;color:#9ca8bf;margin-top:6px}" +
                ".hint{margin-top:26px;color:#7f8ba4;font-size:13px}.pill{display:inline-block;color:#4de2c5;background:#142e32;border-radius:20px;padding:7px 12px;margin-top:20px;font-size:12px}" +
                "@media(max-width:800px){.wrap{padding:26px}.card{width:calc(50% - 10px)}h1{font-size:36px}}</style></head><body onload='document.querySelector(\".card\").focus()'><main class='wrap'>" +
                "<div class='eyebrow'>YOUTV · VIDEO DI LAYAR BESAR</div><h1>Semua tontonan, satu tempat.</h1>" +
                "<p class='sub'>Pilih layanan video favorit atau cari judul langsung di YouTube.</p><div class='grid'>" +
                card("▶", "YouTube", "Video, musik & live", "https://www.youtube.com") +
                card("◉", "Twitch", "Live streaming", "https://www.twitch.tv") +
                card("◈", "Vimeo", "Film & video kreator", "https://vimeo.com") +
                card("▷", "Dailymotion", "Kanal video", "https://www.dailymotion.com") +
                card("✦", "Vidio", "Film, serial & olahraga", "https://www.vidio.com") +
                card("▣", "Netflix", "Perlu dukungan DRM perangkat", "https://www.netflix.com") +
                "</div><div class='pill'>✦  Pemblokiran pelacak " + (adBlockEnabled ? "aktif" : "nonaktif") + "</div>" +
                "<div class='hint'>Remote: arah untuk berpindah, OK untuk memilih · MENU atau tahan ↑ untuk kolom alamat.</div></main></body></html>";
    }

    private String card(String icon, String title, String description, String url) {
        return "<a class='card' href='" + url + "'><span class='icon'>" + icon + "</span><span><span class='name'>" +
                title + "</span><span class='desc' style='display:block'>" + description + "</span></span></a>";
    }

    private void setVideoFullscreen(boolean fullscreen) {
        if (videoFullscreen == fullscreen) return;
        videoFullscreen = fullscreen;
        View decor = getWindow().getDecorView();
        if (fullscreen) {
            previousSystemUiVisibility = decor.getSystemUiVisibility();
            headerBar.setVisibility(View.GONE);
            controlsBar.setVisibility(View.GONE);
            progressBar.setVisibility(View.GONE);
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        } else {
            headerBar.setVisibility(View.VISIBLE);
            controlsBar.setVisibility(View.VISIBLE);
            progressBar.setVisibility(View.INVISIBLE);
            decor.setSystemUiVisibility(previousSystemUiVisibility);
            geckoView.requestFocus();
        }
    }

    private void hideKeyboard() {
        InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) manager.hideSoftInputFromWindow(addressBar.getWindowToken(), 0);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            addressBar.requestFocus();
            return true;
        }
        if (geckoView != null && event.getAction() == KeyEvent.ACTION_DOWN &&
                event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && event.getRepeatCount() >= 2 &&
                geckoView.hasFocus() && !videoFullscreen) {
            addressBar.requestFocus();
            return true;
        }
        if (geckoView != null && isMediaKey(event.getKeyCode())) {
            geckoView.dispatchKeyEvent(event);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isMediaKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
                keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE ||
                keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                keyCode == KeyEvent.KEYCODE_MEDIA_STOP ||
                keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
                keyCode == KeyEvent.KEYCODE_MEDIA_REWIND ||
                keyCode == KeyEvent.KEYCODE_MEDIA_NEXT ||
                keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (videoFullscreen) {
                geckoSession.exitFullScreen();
                setVideoFullscreen(false);
                return true;
            }
            if (canGoBack) geckoSession.goBack();
            else if (!showingHome) showHome();
            else super.onBackPressed();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            addressBar.requestFocus();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (geckoSession != null) geckoSession.setActive(true);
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

    private GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
