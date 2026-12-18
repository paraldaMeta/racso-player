package com.racso.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Racso Player for Android — lightweight immersive touch WebView HTML player.
 * Programmatic UI (zero XML resources), Java 8, minSdk 26, targetSdk 35.
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN_HTML_FILE = 1001;
    private static final int REQ_OPEN_FOLDER_TREE = 1002;
    private static final int REQ_CHECK_THREERT_FOLDER = 1003;

    private static final long HUD_AUTO_HIDE_MS = 3200L;
    private static final long TOAST_DURATION_MS = 2200L;

    private static final int ORIENTATION_AUTO = 0;
    private static final int ORIENTATION_LANDSCAPE = 1;
    private static final int ORIENTATION_PORTRAIT = 2;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private VirtualHostBridge virtualHost;
    private LayoutEditor editor;
    private RecentsStore recentsStore;
    private StudioController studio;
    private AiControlSession aiSession;
    private AiControlDrawer aiDrawer;

    // Root containers
    private FrameLayout rootLayout;
    private FrameLayout playerStage;
    private FrameLayout customFullscreenContainer;
    private ScrollView welcomeScreen;
    private LinearLayout recentsListContainer;
    private EditText welcomeUrlInput;

    // Playback views
    private WebView webView;
    private LinearLayout hudOverlay;
    private LinearLayout hudUrlRow;
    private EditText hudUrlInput;
    private TextView hudTitleView;
    private ProgressBar hudProgress;
    private TextView hudFullscreenChip;
    private TextView hudOrientationChip;
    private TextView hudStudioChip;
    private TextView hudAiChip;
    private View hudGrabHandle;
    private TextView fpsBadgeView;
    private TextView toastBanner;

    // State
    private boolean playing = false;
    private volatile boolean isLocalMode = false;
    private boolean immersiveFullscreen = true;
    private boolean hudVisible = false;
    private boolean hudUrlBarOpen = false;
    private boolean inPipMode = false;
    private int orientationMode = ORIENTATION_AUTO;
    private String currentTitle = "Racso Player";
    private String currentUrl = "";
    private volatile int loadToken = 0;

    private View htmlCustomView;
    private WebChromeClient.CustomViewCallback htmlCustomViewCallback;

    // Touch gesture tracking for HUD summon
    private float edgeDownY = -1f;
    private boolean edgeSwipeTracking = false;
    private boolean threeFingerTriggered = false;

    private Object api33BackCallback;

    private final Runnable autoHideHudRunnable = () -> {
        if (playing && hudVisible && !hudUrlBarOpen && (aiDrawer == null || !aiDrawer.isVisible())) {
            setHudVisible(false);
        }
    };

    private final Runnable hideToastRunnable = () -> {
        if (toastBanner != null) {
            toastBanner.setVisibility(View.GONE);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        configureWindow();

        virtualHost = new VirtualHostBridge(this);
        editor=new LayoutEditor(this,virtualHost);
        recentsStore = new RecentsStore(this);
        orientationMode = recentsStore.getOrientationMode();
        applyOrientationMode();

        studio = new StudioController(this, virtualHost, new StudioController.HostCallback() {
            @Override
            public void showToast(String message) {
                showBannerToast(message);
            }

            @Override
            public void onLiveReloadTriggered() {
                if (playing && webView != null) {
                    reloadCurrentPage(true);
                    showBannerToast("检测到本地文件变更，已自动刷新");
                }
            }

            @Override
            public void onStudioStateChanged() {
                updateHudBadges();
            }
        });

        aiSession = new AiControlSession(this, new AiControlSession.Listener() {
            @Override
            public void onAiStateChanged(final boolean enabled, final String boundTitle) {
                runOnUiThread(() -> {
                    updateHudBadges();
                    if (aiDrawer != null) {
                        aiDrawer.refreshState();
                    }
                });
            }

            @Override
            public void showToast(final String message) {
                runOnUiThread(() -> showBannerToast(message));
            }
        });

        buildUi();
        setContentView(rootLayout);
        registerBackHandlerIfNeeded();
        refreshRecentsUi();

        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if(editor.visible()){showBannerToast("请先退出编辑");return;}
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
        studio.onResume();
        applySystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Mandatory security invariant: revoke opt-in AI control immediately on background
        aiSession.onBackgrounded();
        studio.onPause();
        if (webView != null && !inPipMode) {
            webView.onPause();
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        unregisterBackHandlerIfNeeded();
        aiSession.unbind();
        studio.shutdown();
        destroyWebView();
        virtualHost.unmount();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applySystemBars();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applySystemBars();
        if (studio != null) {
            studio.refreshCssViewportSize();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPipMode = isInPictureInPictureMode;
        if (isInPictureInPictureMode) {
            aiSession.onBackgrounded();
            setHudVisible(false);
            if (aiDrawer != null) {
                aiDrawer.hide();
            }
            hudGrabHandle.setVisibility(View.GONE);
            studio.setFpsOverlaySuppressed(true);
            if (webView != null) {
                webView.onResume();
            }
        } else {
            if (playing) {
                hudGrabHandle.setVisibility(View.VISIBLE);
            }
            studio.setFpsOverlaySuppressed(false);
            applySystemBars();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!handleBackAction()) {
            super.onBackPressed();
        }
    }

    private boolean handleBackAction() {
        if(editor.visible()){showBannerToast("请先另存，或点排版工具条上的退出");return true;}
        if (htmlCustomView != null) {
            exitHtmlCustomView();
            return true;
        }
        if (aiDrawer != null && aiDrawer.isVisible()) {
            aiDrawer.hide();
            return true;
        }
        if (hudUrlBarOpen) {
            setHudUrlBarOpen(false);
            return true;
        }
        if (playing && webView != null && webView.canGoBack()) {
            aiSession.revoke(true, "返回上一页，AI 操控已自动撤销");
            webView.goBack();
            return true;
        }
        if (playing) {
            returnToWelcome(null);
            return true;
        }
        return false;
    }

    private void registerBackHandlerIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            api33BackCallback = BackCompatApi33.register(this, () -> {
                if (!handleBackAction()) {
                    finish();
                }
            });
        }
    }

    private void unregisterBackHandlerIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && api33BackCallback != null) {
            BackCompatApi33.unregister(this, api33BackCallback);
            api33BackCallback = null;
        }
    }

    // -----------------------------------------------------------------------
    // Window & Immersive System Bars
    // -----------------------------------------------------------------------

    private void configureWindow() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(Color.TRANSPARENT);
            win.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                win.setAttributes(lp);
            }
        }
    }

    private void applySystemBars() {
        Window win = getWindow();
        if (win == null) {
            return;
        }
        boolean hideBars = playing && (immersiveFullscreen || htmlCustomView != null);
        if (Build.VERSION.SDK_INT >= 30) {
            InsetsCompatApi30.apply(win, hideBars);
        } else {
            applyLegacySystemBars(win, hideBars);
        }
    }

    @SuppressWarnings("deprecation")
    private void applyLegacySystemBars(Window win, boolean hideBars) {
        View decor = win.getDecorView();
        if (hideBars) {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
            );
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    private void toggleFullscreenMode() {
        immersiveFullscreen = !immersiveFullscreen;
        applySystemBars();
        updateHudBadges();
        showBannerToast(immersiveFullscreen ? "已进入沉浸全屏" : "已显示系统栏");
    }

    private void cycleOrientationMode() {
        orientationMode = (orientationMode + 1) % 3;
        recentsStore.setOrientationMode(orientationMode);
        applyOrientationMode();
        updateHudBadges();
        showBannerToast("屏幕方向：" + getOrientationLabel());
    }

    private void applyOrientationMode() {
        if (orientationMode == ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else if (orientationMode == ORIENTATION_PORTRAIT) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    private String getOrientationLabel() {
        if (orientationMode == ORIENTATION_LANDSCAPE) {
            return "横屏";
        }
        if (orientationMode == ORIENTATION_PORTRAIT) {
            return "竖屏";
        }
        return "自动";
    }

    private void enterPipIfSupported() {
        if (!playing) {
            showBannerToast("请先打开内容再使用画中画");
            return;
        }
        PackageManager pm = getPackageManager();
        if (pm == null || !pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            showBannerToast("当前设备不支持画中画 (PiP)");
            return;
        }
        int w = (webView != null && webView.getWidth() > 0) ? webView.getWidth() : 16;
        int h = (webView != null && webView.getHeight() > 0) ? webView.getHeight() : 9;
        // Clamp ratio to Android PiP allowed bounds [0.42, 2.39]
        float ratio = w / (float) Math.max(1, h);
        Rational aspect;
        if (ratio > 2.35f) {
            aspect = new Rational(235, 100);
        } else if (ratio < 0.43f) {
            aspect = new Rational(43, 100);
        } else {
            aspect = new Rational(w, h);
        }
        try {
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(aspect)
                    .build();
            enterPictureInPictureMode(params);
        } catch (Exception e) {
            showBannerToast("无法进入画中画：" + e.getMessage());
        }
    }

    // -----------------------------------------------------------------------
    // Programmatic UI Construction
    // -----------------------------------------------------------------------

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(UiStyle.BG_CANVAS);

        // 1. Player stage (WebView host)
        playerStage = new FrameLayout(this);
        playerStage.setBackgroundColor(UiStyle.BG_CANVAS);
        playerStage.setVisibility(View.GONE);
        rootLayout.addView(playerStage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. HTML5 custom fullscreen container (for <video> fullscreen)
        customFullscreenContainer = new FrameLayout(this);
        customFullscreenContainer.setBackgroundColor(Color.BLACK);
        customFullscreenContainer.setVisibility(View.GONE);
        rootLayout.addView(customFullscreenContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Welcome screen
        welcomeScreen = buildWelcomeScreen();
        rootLayout.addView(welcomeScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. Subtle top grab handle to summon HUD with one tap or pull-down
        hudGrabHandle = new View(this);
        hudGrabHandle.setBackground(UiStyle.roundedRect(this, 0x66FFFFFF, Color.TRANSPARENT, 4));
        hudGrabHandle.setVisibility(View.GONE);
        hudGrabHandle.setContentDescription("显示播放工具栏");
        hudGrabHandle.setOnClickListener((v) -> setHudVisible(true));
        FrameLayout.LayoutParams handleLp = new FrameLayout.LayoutParams(
                UiStyle.dp(this, 44), UiStyle.dp(this, 5), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        handleLp.topMargin = UiStyle.dp(this, 8);
        rootLayout.addView(hudGrabHandle, handleLp);

        // 5. Auto-hiding HUD bar
        hudOverlay = buildHudOverlay();
        hudOverlay.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        rootLayout.addView(hudOverlay, hudLp);

        // 6. FPS & viewport size overlay badge
        fpsBadgeView = new TextView(this);
        fpsBadgeView.setTextColor(0xFFB3FFE2);
        fpsBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        fpsBadgeView.setTypeface(Typeface.MONOSPACE);
        fpsBadgeView.setBackground(UiStyle.roundedRect(this, 0xEA09151B, 0x33B3FFE2, 8));
        int fpH = UiStyle.dp(this, 10);
        int fpV = UiStyle.dp(this, 6);
        fpsBadgeView.setPadding(fpH, fpV, fpH, fpV);
        fpsBadgeView.setVisibility(View.GONE);
        FrameLayout.LayoutParams fpsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        fpsLp.topMargin = UiStyle.dp(this, 60);
        fpsLp.setMarginEnd(UiStyle.dp(this, 14));
        rootLayout.addView(fpsBadgeView, fpsLp);

        // 7. Opt-in AI control drawer
        aiDrawer = new AiControlDrawer(this, aiSession, new AiControlDrawer.Host() {
            @Override
            public void onDrawerVisibilityChanged(boolean visible) {
                if (visible) {
                    cancelHudAutoHide();
                } else {
                    scheduleHudAutoHide();
                }
            }

            @Override
            public void showToast(String msg) {
                showBannerToast(msg);
            }
        });
        rootLayout.addView(aiDrawer.getView(), aiDrawer.createLayoutParams());

        // 8. Floating status toast banner
        toastBanner = new TextView(this);
        toastBanner.setTextColor(UiStyle.TEXT_PRIMARY);
        toastBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        toastBanner.setBackground(UiStyle.roundedRect(this, 0xEA10141C, 0x4793C5FD, 20));
        int tH = UiStyle.dp(this, 16);
        int tV = UiStyle.dp(this, 9);
        toastBanner.setPadding(tH, tV, tH, tV);
        toastBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        toastLp.bottomMargin = UiStyle.dp(this, 36);
        rootLayout.addView(toastBanner, toastLp);

        // Apply safe insets for edge-to-edge API 35 without breaking immersive fullscreen
        rootLayout.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                int left = insets.getSystemWindowInsetLeft();
                int right = insets.getSystemWindowInsetRight();
                welcomeScreen.setPadding(left, top, right, bottom);
                int hudPadH = UiStyle.dp(MainActivity.this, 10);
                int hudPadTop = (immersiveFullscreen ? UiStyle.dp(MainActivity.this, 8) : top + UiStyle.dp(MainActivity.this, 6));
                hudOverlay.setPadding(left + hudPadH, hudPadTop, right + hudPadH, UiStyle.dp(MainActivity.this, 8));
                return insets;
            }
        });
    }

    private ScrollView buildWelcomeScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(UiStyle.BG_CANVAS);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = UiStyle.dp(this, 22);
        outer.setPadding(p, UiStyle.dp(this, 34), p, UiStyle.dp(this, 28));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.addView(column, colLp);

        // Brand title
        TextView title = new TextView(this);
        title.setText("Racso Player");
        title.setTextColor(UiStyle.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        column.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("打开、编辑和全屏放映 HTML");
        subtitle.setTextColor(UiStyle.TEXT_SECONDARY);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiStyle.dp(this, 6);
        column.addView(subtitle, subLp);

        // Primary action card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiStyle.roundedRect(this, UiStyle.BG_SURFACE, UiStyle.BORDER_SUBTLE, 18));
        int cp = UiStyle.dp(this, 16);
        card.setPadding(cp, cp, cp, cp);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = UiStyle.dp(this, 22);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView openFileBtn = UiStyle.makePillButton(this, "打开 HTML 文件", true);
        openFileBtn.setOnClickListener((v) -> launchSafFilePicker());
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1Lp.setMarginEnd(UiStyle.dp(this, 8));
        pickRow.addView(openFileBtn, b1Lp);

        TextView openFolderBtn = UiStyle.makePillButton(this, "打开项目文件夹", false);
        openFolderBtn.setOnClickListener((v) -> launchSafFolderPicker(REQ_OPEN_FOLDER_TREE));
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pickRow.addView(openFolderBtn, b2Lp);
        card.addView(pickRow);

        TextView folderHint = new TextView(this);
        folderHint.setText("作品带有图片、音视频或脚本时，请打开整个项目文件夹。");
        folderHint.setTextColor(UiStyle.TEXT_MUTED);
        folderHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fhLp.topMargin = UiStyle.dp(this, 10);
        card.addView(folderHint, fhLp);
        // URL input row
        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams urLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urLp.topMargin = UiStyle.dp(this, 14);

        welcomeUrlInput = UiStyle.makeInput(this, "输入 https:// 或 http:// 网址…");
        welcomeUrlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        welcomeUrlInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    openWebUrl(welcomeUrlInput.getText().toString());
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams uiLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uiLp.setMarginEnd(UiStyle.dp(this, 8));
        urlRow.addView(welcomeUrlInput, uiLp);

        TextView goBtn = UiStyle.makePillButton(this, "放映", false);
        goBtn.setOnClickListener((v) -> openWebUrl(welcomeUrlInput.getText().toString()));
        urlRow.addView(goBtn);
        card.addView(urlRow, urLp);

        column.addView(card, cardLp);

        // Recents header
        LinearLayout recHeader = new LinearLayout(this);
        recHeader.setOrientation(LinearLayout.HORIZONTAL);
        recHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rhLp.topMargin = UiStyle.dp(this, 24);

        TextView recTitle = new TextView(this);
        recTitle.setText("最近打开");
        recTitle.setTextColor(UiStyle.TEXT_PRIMARY);
        recTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        recTitle.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        recHeader.addView(recTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearBtn = new TextView(this);
        clearBtn.setText("清空");
        clearBtn.setTextColor(UiStyle.TEXT_SECONDARY);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearBtn.setPadding(UiStyle.dp(this, 8), UiStyle.dp(this, 4), UiStyle.dp(this, 8), UiStyle.dp(this, 4));
        clearBtn.setOnClickListener((v) -> {
            recentsStore.clearRecents();
            refreshRecentsUi();
            showBannerToast("已清空最近记录");
        });
        recHeader.addView(clearBtn);
        column.addView(recHeader, rhLp);

        recentsListContainer = new LinearLayout(this);
        recentsListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlLp.topMargin = UiStyle.dp(this, 10);
        column.addView(recentsListContainer, rlLp);

        // Footer hints + honest ThreeRT desktop handoff
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = UiStyle.dp(this, 24);

        TextView gestureHint = new TextView(this);
        gestureHint.setText("放映手势：从屏幕顶部下拉、轻点顶部细条或三指轻触屏幕即可唤出自动隐藏工具栏。");
        gestureHint.setTextColor(UiStyle.TEXT_MUTED);
        gestureHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.addView(gestureHint);

        TextView rtBtn = new TextView(this);
        rtBtn.setText("ThreeRT · 在 Mac 上渲染 →");
        rtBtn.setTextColor(UiStyle.ACCENT);
        rtBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        rtBtn.setPadding(0, UiStyle.dp(this, 12), 0, UiStyle.dp(this, 6));
        rtBtn.setOnClickListener((v) -> showThreeRtDialog());
        footer.addView(rtBtn);

        column.addView(footer, fLp);
        scroll.addView(outer);
        return scroll;
    }

    private LinearLayout buildHudOverlay() {
        LinearLayout hud = new LinearLayout(this);
        hud.setOrientation(LinearLayout.VERTICAL);
        hud.setBackgroundColor(UiStyle.BG_HUD);
        hud.setClickable(true);

        // Top row: Back + Title + Refresh + Hide
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView homeChip = UiStyle.makeHudChip(this, "主页");
        homeChip.setOnClickListener((v) -> {
            returnToWelcome(null);
        });
        topRow.addView(homeChip);

        hudTitleView = new TextView(this);
        hudTitleView.setTextColor(UiStyle.TEXT_PRIMARY);
        hudTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hudTitleView.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        hudTitleView.setSingleLine(true);
        hudTitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(UiStyle.dp(this, 4));
        tLp.setMarginEnd(UiStyle.dp(this, 6));
        topRow.addView(hudTitleView, tLp);

        hudProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        hudProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(UiStyle.dp(this, 18), UiStyle.dp(this, 18));
        pLp.setMarginEnd(UiStyle.dp(this, 8));
        topRow.addView(hudProgress, pLp);

        TextView reloadChip = UiStyle.makeHudChip(this, "刷新");
        reloadChip.setOnClickListener((v) -> {
            reloadCurrentPage(true);
            scheduleHudAutoHide();
        });
        topRow.addView(reloadChip);

        TextView hideChip = UiStyle.makeHudChip(this, "隐藏");
        hideChip.setOnClickListener((v) -> setHudVisible(false));
        topRow.addView(hideChip);

        hud.addView(topRow);

        // Action chips scroll row
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = UiStyle.dp(this, 8);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView openFileChip = UiStyle.makeHudChip(this, "文件");
        openFileChip.setOnClickListener((v) -> launchSafFilePicker());
        chipRow.addView(openFileChip);
        TextView edit=UiStyle.makeHudChip(this,"编辑");
        edit.setOnClickListener(v->{
            if(!isLocalMode){showBannerToast("请先打开本地 HTML");return;}
            aiSession.revoke(false,null);
            setHudVisible(false);
            editor.open(webView);
        });
        chipRow.addView(edit);

        TextView openDirChip = UiStyle.makeHudChip(this, "文件夹");
        openDirChip.setOnClickListener((v) -> launchSafFolderPicker(REQ_OPEN_FOLDER_TREE));
        chipRow.addView(openDirChip);

        TextView urlChip = UiStyle.makeHudChip(this, "网址");
        urlChip.setOnClickListener((v) -> setHudUrlBarOpen(!hudUrlBarOpen));
        chipRow.addView(urlChip);

        hudFullscreenChip = UiStyle.makeHudChip(this, "全屏");
        hudFullscreenChip.setOnClickListener((v) -> {
            toggleFullscreenMode();
            scheduleHudAutoHide();
        });
        chipRow.addView(hudFullscreenChip);

        hudOrientationChip = UiStyle.makeHudChip(this, "方向:" + getOrientationLabel());
        hudOrientationChip.setOnClickListener((v) -> {
            cycleOrientationMode();
            scheduleHudAutoHide();
        });
        chipRow.addView(hudOrientationChip);

        TextView pipChip = UiStyle.makeHudChip(this, "画中画");
        pipChip.setOnClickListener((v) -> enterPipIfSupported());
        chipRow.addView(pipChip);

        hudStudioChip = UiStyle.makeHudChip(this, "工作室");
        hudStudioChip.setOnClickListener((v) -> showStudioMenuDialog());
        chipRow.addView(hudStudioChip,2);

        hudAiChip = UiStyle.makeHudChip(this, "AI 操控");
        hudAiChip.setOnClickListener((v) -> aiDrawer.toggle());
        chipRow.addView(hudAiChip,2);

        TextView rtChip = UiStyle.makeHudChip(this, "光追");
        rtChip.setOnClickListener((v) -> showThreeRtDialog());
        chipRow.addView(rtChip);

        chipScroll.addView(chipRow);
        hud.addView(chipScroll, csLp);

        // Collapsible URL input row inside HUD
        hudUrlRow = new LinearLayout(this);
        hudUrlRow.setOrientation(LinearLayout.HORIZONTAL);
        hudUrlRow.setGravity(Gravity.CENTER_VERTICAL);
        hudUrlRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams huLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        huLp.topMargin = UiStyle.dp(this, 8);

        hudUrlInput = UiStyle.makeInput(this, "输入 https:// 或 http:// 网址…");
        hudUrlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        hudUrlInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    submitHudUrl();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams huiLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        huiLp.setMarginEnd(UiStyle.dp(this, 8));
        hudUrlRow.addView(hudUrlInput, huiLp);

        TextView hudGoBtn = UiStyle.makePillButton(this, "前往", true);
        hudGoBtn.setOnClickListener((v) -> submitHudUrl());
        hudUrlRow.addView(hudGoBtn);

        hud.addView(hudUrlRow, huLp);
        return hud;
    }

    private void refreshRecentsUi() {
        recentsListContainer.removeAllViews();
        List<RecentsStore.RecentEntry> items = recentsStore.loadRecents();
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无最近记录。点击上方打开本地 HTML、文件夹或输入网址。");
            empty.setTextColor(UiStyle.TEXT_MUTED);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setPadding(UiStyle.dp(this, 4), UiStyle.dp(this, 6), UiStyle.dp(this, 4), UiStyle.dp(this, 6));
            recentsListContainer.addView(empty);
            return;
        }

        for (int i = 0; i < items.size(); i++) {
            final RecentsStore.RecentEntry item = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(UiStyle.rippleRounded(this, UiStyle.BG_SURFACE, UiStyle.BORDER_SUBTLE, 12));
            int pad = UiStyle.dp(this, 12);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = UiStyle.dp(this, 8);

            TextView badge = new TextView(this);
            String badgeLabel = RecentsStore.TYPE_FOLDER.equals(item.type) ? "目录"
                    : (RecentsStore.TYPE_FILE.equals(item.type) ? "HTML" : "网址");
            badge.setText(badgeLabel);
            badge.setTextColor(RecentsStore.TYPE_URL.equals(item.type) ? 0xFF93C5FD : 0xFF6EE7B7);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            badge.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            badge.setBackground(UiStyle.roundedRect(this, UiStyle.BG_SURFACE_ALT, UiStyle.BORDER_SUBTLE, 8));
            badge.setPadding(UiStyle.dp(this, 8), UiStyle.dp(this, 4), UiStyle.dp(this, 8), UiStyle.dp(this, 4));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.setMarginEnd(UiStyle.dp(this, 10));
            row.addView(badge, bLp);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView t1 = new TextView(this);
            t1.setText(item.title);
            t1.setTextColor(UiStyle.TEXT_PRIMARY);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText(item.subtitle);
            t2.setTextColor(UiStyle.TEXT_MUTED);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t2.setSingleLine(true);
            t2.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            texts.addView(t2);

            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener((v) -> openRecentEntry(item));
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("移除记录")
                            .setMessage("从最近列表中移除「" + item.title + "」？")
                            .setPositiveButton("移除", (dialog, which) -> {
                                recentsStore.remove(item);
                                refreshRecentsUi();
                            })
                            .setNegativeButton("取消", null)
                            .show();
                    return true;
                }
            });

            recentsListContainer.addView(row, rLp);
        }
    }

    // -----------------------------------------------------------------------
    // Touch HUD Auto-Hide & Gesture Handling
    // -----------------------------------------------------------------------

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (playing && !inPipMode && htmlCustomView == null) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_POINTER_DOWN && ev.getPointerCount() == 3) {
                threeFingerTriggered = true;
                setHudVisible(!hudVisible);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                threeFingerTriggered = false;
                edgeSwipeTracking = false;
            } else if (!hudVisible && !threeFingerTriggered) {
                int triggerPx = UiStyle.dp(this, 28);
                if (action == MotionEvent.ACTION_DOWN && ev.getY() <= triggerPx) {
                    edgeDownY = ev.getY();
                    edgeSwipeTracking = true;
                } else if (action == MotionEvent.ACTION_MOVE && edgeSwipeTracking) {
                    if (ev.getY() - edgeDownY >= UiStyle.dp(this, 22)) {
                        edgeSwipeTracking = false;
                        setHudVisible(true);
                    }
                }
            } else if (hudVisible && action == MotionEvent.ACTION_DOWN) {
                // Keep HUD alive while interacting with HUD bar
                if (ev.getY() <= hudOverlay.getBottom()) {
                    scheduleHudAutoHide();
                } else if (!hudUrlBarOpen && (aiDrawer == null || !aiDrawer.isVisible())) {
                    scheduleHudAutoHide();
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void setHudVisible(boolean visible) {
        if (!playing) {
            hudVisible = false;
            hudOverlay.setVisibility(View.GONE);
            hudGrabHandle.setVisibility(View.GONE);
            cancelHudAutoHide();
            return;
        }
        hudVisible = visible;
        if (visible) {
            updateHudBadges();
            hudOverlay.setVisibility(View.VISIBLE);
            hudGrabHandle.setVisibility(View.GONE);
            scheduleHudAutoHide();
        } else {
            setHudUrlBarOpen(false);
            hudOverlay.setVisibility(View.GONE);
            hudGrabHandle.setVisibility(inPipMode ? View.GONE : View.VISIBLE);
            cancelHudAutoHide();
        }
    }

    private void scheduleHudAutoHide() {
        cancelHudAutoHide();
        if (playing && hudVisible && !hudUrlBarOpen && (aiDrawer == null || !aiDrawer.isVisible())) {
            mainHandler.postDelayed(autoHideHudRunnable, HUD_AUTO_HIDE_MS);
        }
    }

    private void cancelHudAutoHide() {
        mainHandler.removeCallbacks(autoHideHudRunnable);
    }

    private void setHudUrlBarOpen(boolean open) {
        hudUrlBarOpen = open;
        hudUrlRow.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) {
            cancelHudAutoHide();
            if (!isLocalMode && currentUrl != null && !currentUrl.isEmpty()) {
                hudUrlInput.setText(currentUrl);
                hudUrlInput.setSelection(hudUrlInput.getText().length());
            } else {
                hudUrlInput.setText("");
            }
            hudUrlInput.requestFocus();
            showKeyboard(hudUrlInput);
        } else {
            hideKeyboard(hudUrlInput);
            scheduleHudAutoHide();
        }
    }

    private void submitHudUrl() {
        String raw = hudUrlInput.getText().toString();
        hideKeyboard(hudUrlInput);
        openWebUrl(raw);
    }

    private void updateHudBadges() {
        hudTitleView.setText(currentTitle);
        hudOrientationChip.setText("方向:" + getOrientationLabel());
        UiStyle.styleHudChipState(this, hudFullscreenChip, immersiveFullscreen, false);
        boolean studioActive = studio.isFpsEnabled() || studio.isLiveReloadEnabled() || studio.getFilterIndex() != 0;
        UiStyle.styleHudChipState(this, hudStudioChip, studioActive, false);
        boolean aiActive = aiSession.isEnabled();
        hudAiChip.setText(aiActive ? "AI 运行中" : "AI 操控");
        UiStyle.styleHudChipState(this, hudAiChip, false, aiActive);
    }

    // -----------------------------------------------------------------------
    // Studio Menu & ThreeRT Dialog
    // -----------------------------------------------------------------------

    private void showStudioMenuDialog() {
        cancelHudAutoHide();
        String liveReloadLabel = (studio.isLiveReloadEnabled() ? "✓ " : "")
                + "自动刷新 Live Reload" + (isLocalMode ? "" : "（仅本地文件）");
        String fpsLabel = (studio.isFpsEnabled() ? "✓ " : "") + "帧率与尺寸显示 (FPS / Size)";
        String filterLabel = "色彩滤镜（当前：" + studio.getFilterName() + "）…";

        final String[] items = new String[]{
                "截图并复制到剪贴板 / 相册",
                "截图并分享",
                "复制页面可见文字与控件坐标",
                "复制并分享画面与 AI 摘要",
                liveReloadLabel,
                fpsLabel,
                filterLabel
        };

        new AlertDialog.Builder(this)
                .setTitle("工作室")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            setHudVisible(false);
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    studio.captureScreenshot(false);
                                }
                            }, 80L);
                        } else if (which == 1) {
                            setHudVisible(false);
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    studio.captureScreenshot(true);
                                }
                            }, 80L);
                        } else if (which == 2) {
                            studio.copyTextAndUiSummary(false);
                        } else if (which == 3) {
                            setHudVisible(false);
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    studio.copyTextAndUiSummary(true);
                                }
                            }, 80L);
                        } else if (which == 4) {
                            studio.toggleLiveReload();
                        } else if (which == 5) {
                            studio.toggleFpsOverlay();
                        } else if (which == 6) {
                            showFilterChooserDialog();
                        }
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        scheduleHudAutoHide();
                    }
                })
                .show();
    }

    private void showFilterChooserDialog() {
        new AlertDialog.Builder(this)
                .setTitle("色彩滤镜")
                .setSingleChoiceItems(StudioController.FILTER_NAMES, studio.getFilterIndex(), (dialog, which) -> {
                    studio.setFilter(which);
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showThreeRtDialog() {
        ThreeRtHandoff.showDialog(this, virtualHost, new ThreeRtHandoff.ActionHost() {
            @Override
            public void pickFolderForThreeRtCheck() {
                launchSafFolderPicker(REQ_CHECK_THREERT_FOLDER);
            }

            @Override
            public void showToast(String msg) {
                showBannerToast(msg);
            }
        });
    }

    // -----------------------------------------------------------------------
    // Intents, SAF Pickers & Opening Targets
    // -----------------------------------------------------------------------

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_VIEW.equals(action)) {
            return;
        }
        Uri data = intent.getData();
        if (data == null) {
            return;
        }
        String scheme = data.getScheme();
        if ("content".equalsIgnoreCase(scheme)) {
            if(getPackageName().concat(".files").equals(data.getAuthority()))return;
            tryPersistReadGrant(data, intent.getFlags());
            openSingleContentUri(data, null);
        } else if ("file".equalsIgnoreCase(scheme)) {
            String path = data.getPath();
            if (path == null || path.isEmpty()) {
                showBannerToast("无法读取该本地文件路径");
                return;
            }
            try {
                File f=new File(path).getCanonicalFile();
                if(!f.getPath().startsWith(android.os.Environment.getExternalStorageDirectory().getCanonicalPath()+File.separator))throw new IOException();
                openSingleFile(f);
            } catch(IOException e){showBannerToast("请通过系统文件选择器打开 HTML");}
        } else {
            showBannerToast("仅支持通过系统打开本地 HTML 文件");
        }
    }

    private void launchSafFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/html",
                "application/xhtml+xml",
                "text/plain",
                "application/octet-stream"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OPEN_HTML_FILE);
        } catch (Exception e) {
            showBannerToast("无法打开系统文件选择器：" + e.getMessage());
        }
    }

    private void launchSafFolderPicker(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, requestCode);
        } catch (Exception e) {
            showBannerToast("无法打开系统目录选择器：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if(requestCode==LayoutEditor.SAVE){editor.save(resultCode==RESULT_OK&&data!=null?data.getData():null);return;}
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_OPEN_HTML_FILE) {
            tryPersistReadGrant(uri, data.getFlags());
            openSingleContentUri(uri, null);
        } else if (requestCode == REQ_OPEN_FOLDER_TREE) {
            tryPersistReadGrant(uri, data.getFlags());
            openSafFolderInteractive(uri, null);
        } else if (requestCode == REQ_CHECK_THREERT_FOLDER) {
            tryPersistReadGrant(uri, data.getFlags());
            ThreeRtHandoff.handlePickedFolder(this, virtualHost, uri, new ThreeRtHandoff.ActionHost() {
                @Override
                public void pickFolderForThreeRtCheck() {
                    launchSafFolderPicker(REQ_CHECK_THREERT_FOLDER);
                }

                @Override
                public void showToast(String msg) {
                    showBannerToast(msg);
                }
            });
        }
    }

    private void tryPersistReadGrant(Uri uri, int intentFlags) {
        try {
            int takeFlags = intentFlags & Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if (takeFlags == 0) {
                takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
            }
            getContentResolver().takePersistableUriPermission(uri, takeFlags);
        } catch (Exception ignored) {
            // Transient grants (e.g. from some third-party VIEW intents) still work for current session
        }
    }

    private void openRecentEntry(RecentsStore.RecentEntry entry) {
        if (RecentsStore.TYPE_URL.equals(entry.type)) {
            openWebUrl(entry.target);
        } else if (RecentsStore.TYPE_FILE.equals(entry.type)) {
            Uri uri = Uri.parse(entry.target);
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                openSingleFile(new File(uri.getPath()));
            } else {
                openSingleContentUri(uri, entry.title);
            }
        } else if (RecentsStore.TYPE_FOLDER.equals(entry.type)) {
            openSafFolderInteractive(Uri.parse(entry.target), entry.entryPath);
        }
    }

    private void openSingleContentUri(Uri uri, String fallbackName) {
        try {
            VirtualHostBridge.MountInfo info = virtualHost.mountSingleContent(uri, fallbackName);
            recentsStore.record(new RecentsStore.RecentEntry(
                    RecentsStore.TYPE_FILE,
                    uri.toString(),
                    null,
                    info.title,
                    info.subtitle,
                    System.currentTimeMillis()
            ));
            startPlayback(info.entryUrl, info.title, true);
        } catch (IOException | RuntimeException e) {
            showBannerToast("无法打开，请重新选择文件或文件夹");
        }
    }

    private void openSingleFile(File file) {
        try {
            VirtualHostBridge.MountInfo info = virtualHost.mountSingleFile(file);
            recentsStore.record(new RecentsStore.RecentEntry(
                    RecentsStore.TYPE_FILE,
                    Uri.fromFile(file).toString(),
                    null,
                    info.title,
                    info.subtitle,
                    System.currentTimeMillis()
            ));
            startPlayback(info.entryUrl, info.title, true);
        } catch (IOException | RuntimeException e) {
            showBannerToast("无法打开，请重新选择文件或文件夹");
        }
    }

    private void openSafFolderInteractive(final Uri treeUri, String preferredEntry) {
        if (preferredEntry != null && !preferredEntry.trim().isEmpty()) {
            mountAndPlayFolder(treeUri, preferredEntry);
            return;
        }
        try {
            final List<String> htmls = virtualHost.listRootHtmlCandidates(treeUri);
            if (htmls.isEmpty()) {
                if (virtualHost.folderContainsFile(treeUri, "game.ts")) {
                    ThreeRtHandoff.handlePickedFolder(this, virtualHost, treeUri, new ThreeRtHandoff.ActionHost() {
                        @Override
                        public void pickFolderForThreeRtCheck() {
                            launchSafFolderPicker(REQ_CHECK_THREERT_FOLDER);
                        }

                        @Override
                        public void showToast(String msg) {
                            showBannerToast(msg);
                        }
                    });
                } else {
                    showBannerToast("所选文件夹根目录未找到 .html 或 .htm 文件");
                }
                return;
            }
            if (htmls.contains("index.html")) {
                mountAndPlayFolder(treeUri, "index.html");
                return;
            }
            if (htmls.contains("index.htm")) {
                mountAndPlayFolder(treeUri, "index.htm");
                return;
            }
            if (htmls.size() == 1) {
                mountAndPlayFolder(treeUri, htmls.get(0));
                return;
            }
            final String[] choices = htmls.toArray(new String[htmls.size()]);
            new AlertDialog.Builder(this)
                    .setTitle("选择入口 HTML 文件")
                    .setItems(choices, (dialog, which) -> mountAndPlayFolder(treeUri, choices[which]))
                    .setNegativeButton("取消", null)
                    .show();
        } catch (IOException | RuntimeException e) {
            showBannerToast("无法打开，请重新选择文件或文件夹");
        }
    }

    private void mountAndPlayFolder(Uri treeUri, String entryRelPath) {
        try {
            VirtualHostBridge.MountInfo info = virtualHost.mountSafTree(treeUri, entryRelPath);
            recentsStore.record(new RecentsStore.RecentEntry(
                    RecentsStore.TYPE_FOLDER,
                    treeUri.toString(),
                    info.entryRelativePath,
                    info.title,
                    info.subtitle,
                    System.currentTimeMillis()
            ));
            startPlayback(info.entryUrl, info.title, true);
        } catch (IOException | RuntimeException e) {
            showBannerToast("无法打开，请重新选择文件或文件夹");
        }
    }

    private void openWebUrl(String rawInput) {
        TargetValidator.UrlResult checked = TargetValidator.validateWebUrl(rawInput);
        if (!checked.ok) {
            showBannerToast(checked.error);
            return;
        }
        hideKeyboard(welcomeUrlInput);
        virtualHost.unmount();
        recentsStore.record(new RecentsStore.RecentEntry(
                RecentsStore.TYPE_URL,
                checked.url,
                null,
                checked.title,
                checked.subtitle,
                System.currentTimeMillis()
        ));
        startPlayback(checked.url, checked.title, false);
    }

    // -----------------------------------------------------------------------
    // WebView Lifecycle & Playback
    // -----------------------------------------------------------------------

    private void startPlayback(String url, String title, boolean local) {
        loadToken++;
        final int activeToken = loadToken;

        exitHtmlCustomView();
        aiDrawer.hide();
        aiSession.unbind();
        destroyWebView();

        playing = true;
        isLocalMode = local;
        currentTitle = (title == null || title.trim().isEmpty()) ? "Racso Player" : title.trim();
        currentUrl = url;

        welcomeScreen.setVisibility(View.GONE);
        playerStage.setVisibility(View.VISIBLE);
        setHudVisible(false);
        applySystemBars();

        webView = createHardenedWebView(activeToken);
        playerStage.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        studio.attachViews(webView, fpsBadgeView);
        studio.resetForNewTarget(local);
        aiSession.bindPage(webView, url, currentTitle, local);

        hudProgress.setVisibility(View.VISIBLE);
        updateHudBadges();
        webView.loadUrl(url);
    }

    private void reloadCurrentPage(boolean bypassCache) {
        if (!playing || webView == null) {
            return;
        }
        aiSession.revoke(aiSession.isEnabled(), "页面重新载入，AI 操控授权已自动撤销");
        if (bypassCache) {
            webView.clearCache(true);
            virtualHost.invalidateCache();
        }
        webView.reload();
    }

    private void returnToWelcome(String errorMessage) {
        loadToken++;
        exitHtmlCustomView();
        aiDrawer.hide();
        aiSession.unbind();
        studio.resetForNewTarget(false);
        studio.attachViews(null, fpsBadgeView);
        destroyWebView();
        virtualHost.unmount();

        playing = false;
        isLocalMode = false;
        currentTitle = "Racso Player";
        currentUrl = "";

        setHudVisible(false);
        hudGrabHandle.setVisibility(View.GONE);
        playerStage.setVisibility(View.GONE);
        welcomeScreen.setVisibility(View.VISIBLE);
        refreshRecentsUi();
        applySystemBars();

        if (errorMessage != null && !errorMessage.isEmpty()) {
            showBannerToast(errorMessage);
        }
    }

    private WebView createHardenedWebView(final int expectedToken) {
        WebView wv = new WebView(this);
        wv.setBackgroundColor(0xffffffff);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);

        // Strict local file/content isolation: all local assets flow solely through VirtualHostBridge
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setSafeBrowsingEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (expectedToken != loadToken) {
                    return null;
                }
                return TargetValidator.mayServe(isLocalMode,expectedToken,loadToken) ? virtualHost.intercept(request) : null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (expectedToken != loadToken || request == null || request.getUrl() == null) {
                    return true;
                }
                Uri target = request.getUrl();
                if (!TargetValidator.isAllowedTopLevelNavigation(target, isLocalMode)) {
                    showBannerToast("出于安全限制，已阻止跳转至不安全协议：" + target.getScheme());
                    return true;
                }
                if (request.isForMainFrame()) {
                    aiSession.onNavigationOrReload(target.toString());
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (expectedToken != loadToken) {
                    return;
                }
                editor.close();
                hudProgress.setVisibility(View.VISIBLE);
                if (url != null) {
                    String prevClean = TargetValidator.stripQueryAndFragment(currentUrl);
                    String nextClean = TargetValidator.stripQueryAndFragment(url);
                    currentUrl = url;
                    if (!prevClean.equals(nextClean) || aiSession.isEnabled()) {
                        aiSession.onNavigationOrReload(url);
                    }
                    boolean nowVirtual = TargetValidator.isVirtualHostUri(Uri.parse(url));
                    if (!nowVirtual && isLocalMode) {
                        // Left local virtual origin for external web page
                        isLocalMode = false;
                        studio.resetForNewTarget(false);
                    } else if (nowVirtual && !isLocalMode && virtualHost.isLocalMounted()) {
                        // Returned to mounted local HTML (e.g. via back navigation); AI remains OFF
                        isLocalMode = true;
                        aiSession.bindPage(view, url, virtualHost.getActiveTitle(), true);
                    }
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (expectedToken != loadToken || view != webView) {
                    return;
                }
                hudProgress.setVisibility(View.GONE);
                String pageTitle = view.getTitle();
                if (pageTitle != null && !pageTitle.trim().isEmpty()
                        && !pageTitle.startsWith(TargetValidator.VIRTUAL_ORIGIN)) {
                    currentTitle = pageTitle.trim();
                }
                studio.onPageFinished(view);
                updateHudBadges();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (expectedToken != loadToken || view != webView || request == null || !request.isForMainFrame()) {
                    return;
                }
                hudProgress.setVisibility(View.GONE);
                CharSequence desc = error != null ? error.getDescription() : null;
                view.post(()->{
                    if(view==webView && expectedToken==loadToken)
                        returnToWelcome("加载失败，请重新打开文件或检查网络");
                });
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (expectedToken != loadToken) {
                    return true;
                }
                returnToWelcome("页面渲染进程异常终止，已安全返回欢迎页。");
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (expectedToken != loadToken || view != webView) {
                    return;
                }
                if (title != null && !title.trim().isEmpty()
                        && !title.startsWith(TargetValidator.VIRTUAL_ORIGIN)) {
                    currentTitle = title.trim();
                    updateHudBadges();
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                if (request != null) {
                    request.deny();
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (htmlCustomView != null) {
                    if (callback != null) {
                        callback.onCustomViewHidden();
                    }
                    return;
                }
                htmlCustomView = view;
                htmlCustomViewCallback = callback;
                customFullscreenContainer.removeAllViews();
                customFullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                customFullscreenContainer.setVisibility(View.VISIBLE);
                setHudVisible(false);
                hudGrabHandle.setVisibility(View.GONE);
                applySystemBars();
            }

            @Override
            public void onHideCustomView() {
                exitHtmlCustomView();
            }
        });

        return wv;
    }

    private void exitHtmlCustomView() {
        if (htmlCustomView == null) {
            return;
        }
        customFullscreenContainer.removeAllViews();
        customFullscreenContainer.setVisibility(View.GONE);
        htmlCustomView = null;
        if (htmlCustomViewCallback != null) {
            try {
                htmlCustomViewCallback.onCustomViewHidden();
            } catch (Exception ignored) {
            }
            htmlCustomViewCallback = null;
        }
        if (playing && !inPipMode) {
            hudGrabHandle.setVisibility(View.VISIBLE);
        }
        applySystemBars();
    }

    private void destroyWebView() {
        editor.close();
        WebView wv = this.webView;
        this.webView = null;
        if (wv == null) {
            return;
        }
        try {
            wv.stopLoading();
            wv.setWebChromeClient(null);
            wv.setWebViewClient(new WebViewClient());
            playerStage.removeView(wv);
            wv.removeAllViews();
            wv.destroy();
        } catch (Exception ignored) {
        }
    }

    // -----------------------------------------------------------------------
    // UI Helpers
    // -----------------------------------------------------------------------

    private int captures;
    void captureClean(WebView target, StudioController.BitmapCallback callback){
        View[] overlays={hudOverlay,hudGrabHandle,fpsBadgeView,toastBanner,aiDrawer.getView()};
        if(captures++==0)for(View v:overlays)v.setAlpha(0f);
        StudioController.BitmapCallback done=(bmp,error)->{
            if(--captures==0)for(View v:overlays)v.setAlpha(1f);
            callback.onResult(bmp,error);
        };
        mainHandler.postDelayed(()->{
            if(target!=webView || !target.isAttachedToWindow())done.onResult(null,"页面已切换");
            else StudioController.captureFrame(this,target,done);
        },80);
    }

    private void showBannerToast(String message) {
        if (message == null || message.trim().isEmpty() || toastBanner == null) {
            return;
        }
        mainHandler.removeCallbacks(hideToastRunnable);
        toastBanner.setText(message.trim());
        toastBanner.setVisibility(View.VISIBLE);
        mainHandler.postDelayed(hideToastRunnable, TOAST_DURATION_MS);
    }

    private void showKeyboard(View view) {
        if (view == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard(View view) {
        if (view == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    /**
     * Separate class for API 30+ WindowInsetsController so Android 8–10 never warns on class verification.
     */
    private static final class InsetsCompatApi30 {
        static void apply(Window win, boolean hideBars) {
            win.setDecorFitsSystemWindows(!hideBars);
            WindowInsetsController controller = win.getInsetsController();
            if (controller != null) {
                if (hideBars) {
                    controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
        }
    }

    /**
     * Separate class for API 33+ predictive back callback so Android 8–12 never fails class verification.
     */
    private static final class BackCompatApi33 {
        static Object register(Activity activity, final Runnable onBack) {
            OnBackInvokedCallback cb = new OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() {
                    onBack.run();
                }
            };
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            return cb;
        }

        static void unregister(Activity activity, Object token) {
            if (token instanceof OnBackInvokedCallback) {
                activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (OnBackInvokedCallback) token);
            }
        }
    }
}
