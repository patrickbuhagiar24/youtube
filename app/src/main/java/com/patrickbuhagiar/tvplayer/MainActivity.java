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

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** A video-first Android TV browser powered by the Gecko browser engine. */
public class MainActivity extends Activity {
    private static final String PREF_ADBLOCK = "ad_block_enabled";

    private final AtomicInteger blockedCount = new AtomicInteger(0);
    private EditText addressBar;
    private TextView blockStatus;
    private TextView pageStatus;
    private ProgressBar progressBar;
    private LinearLayout browserRoot;
    private LinearLayout headerBar;
    private LinearLayout controlsBar;
    private GeckoView geckoView;
    private GeckoRuntime geckoRuntime;
    private GeckoSession geckoSession;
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
        headerBar.setPadding(dp(22), dp(12), dp(22), dp(8));
        browserRoot.addView(headerBar, new LinearLayout.LayoutParams(-1, dp(76)));

        TextView brandMark = new TextView(this);
        brandMark.setText("▶");
        brandMark.setTextColor(Color.WHITE);
        brandMark.setTextSize(21);
        brandMark.setGravity(Gravity.CENTER);
        brandMark.setBackground(roundRect(0xFF7567F8, dp(16)));
        headerBar.addView(brandMark, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView brand = new TextView(this);
        brand.setText("YOUTV");
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(17);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(dp(93), -2);
        brandParams.leftMargin = dp(12);
        headerBar.addView(brand, brandParams);

        addressBar = new EditText(this);
        addressBar.setSingleLine(true);
        addressBar.setTextSize(15);
        addressBar.setHintTextColor(0xFF8D96AB);
        addressBar.setTextColor(Color.WHITE);
        addressBar.setHint("Cari video di YouTube atau masukkan situs video");
        addressBar.setPadding(dp(18), 0, dp(14), 0);
        addressBar.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        addressBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        addressBar.setSelectAllOnFocus(true);
        addressBar.setBackground(roundRect(0xFF182238, dp(14)));
        addressBar.setFocusable(true);
        addressBar.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams addressParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        addressParams.leftMargin = dp(14);
        headerBar.addView(addressBar, addressParams);
        addressBar.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH ||
                    (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                navigate(addressBar.getText().toString());
                return true;
            }
            return false;
        });

        TextView goButton = makeButton("GO", true);
        LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(dp(62), dp(48));
        goParams.leftMargin = dp(9);
        headerBar.addView(goButton, goParams);
        goButton.setOnClickListener(v -> navigate(addressBar.getText().toString()));

        TextView blockButton = makeButton("", false);
        LinearLayout.LayoutParams adParams = new LinearLayout.LayoutParams(dp(138), dp(48));
        adParams.leftMargin = dp(10);
        headerBar.addView(blockButton, adParams);
        blockButton.setOnClickListener(v -> toggleAdBlock());
        updateBlockButton(blockButton);

        controlsBar = new LinearLayout(this);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setGravity(Gravity.CENTER_VERTICAL);
        controlsBar.setPadding(dp(22), 0, dp(22), dp(10));
        browserRoot.addView(controlsBar, new LinearLayout.LayoutParams(-1, dp(54)));

        TextView backButton = makeButton("‹", false);
        TextView forwardButton = makeButton("›", false);
        TextView refreshButton = makeButton("↻", false);
        TextView homeButton = makeButton("⌂  Beranda", false);
        addControl(controlsBar, backButton, dp(52), 0);
        addControl(controlsBar, forwardButton, dp(52), 8);
        addControl(controlsBar, refreshButton, dp(52), 8);
        addControl(controlsBar, homeButton, dp(120), 8);
        backButton.setOnClickListener(v -> { if (canGoBack) geckoSession.goBack(); else showHome(); });
        forwardButton.setOnClickListener(v -> { if (canGoForward) geckoSession.goForward(); });
        refreshButton.setOnClickListener(v -> { if (showingHome) showHome(); else geckoSession.reload(); });
        homeButton.setOnClickListener(v -> showHome());

        pageStatus = new TextView(this);
        pageStatus.setText("Beranda · Situs video");
        pageStatus.setTextColor(0xFF909AB1);
        pageStatus.setTextSize(12);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -2, 1f);
        statusParams.leftMargin = dp(16);
        controlsBar.addView(pageStatus, statusParams);

        blockStatus = new TextView(this);
        blockStatus.setTextColor(0xFF4DE2C5);
        blockStatus.setTextSize(12);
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
        browserRoot.addView(geckoView, new LinearLayout.LayoutParams(-1, 0, 1f));
        geckoView.setSession(geckoSession);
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
    }

    private void addControl(LinearLayout row, TextView control, int width, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, dp(40));
        params.rightMargin = dp(margin);
        row.addView(control, params);
    }

    private TextView makeButton(String text, boolean primary) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(14);
        button.setTextColor(Color.WHITE);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), 0, dp(8), 0);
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
        if (geckoRuntime != null && geckoSession != null) {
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
            if (!showingHome) geckoSession.reload();
        }
        View button = headerBar.getChildAt(headerBar.getChildCount() - 1);
        updateBlockButton(button);
        updateBlockStatus();
    }

    private void updateBlockButton(View button) {
        if (button instanceof TextView) {
            ((TextView) button).setText(adBlockEnabled ? "✦  ADS  ON" : "✦  ADS  OFF");
            ((TextView) button).setTextColor(adBlockEnabled ? 0xFF4DE2C5 : 0xFFB8C0D0);
        }
    }

    private void updateBlockStatus() {
        if (blockStatus != null) {
            blockStatus.setText(adBlockEnabled
                    ? "●  Perlindungan aktif · " + blockedCount.get() + " diblokir"
                    : "○  Perlindungan nonaktif");
            blockStatus.setTextColor(adBlockEnabled ? 0xFF4DE2C5 : 0xFF909AB1);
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
                "<div class='hint'>Pilih kartu dengan remote, atau fokuskan kolom alamat untuk mencari video di YouTube.</div></main></body></html>";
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
