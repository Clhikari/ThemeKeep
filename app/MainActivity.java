package dev.themekeep.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import dev.themekeep.shared.ThemeSystemIdentity;

/** Universal management UI for initializing root storage, toggling protection, and viewing live state. */
public final class MainActivity extends Activity {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_COMPONENTS = 1;
    private static final int TAB_LOGS = 2;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean busy;
    private LinearLayout componentsList;
    private LinearLayout diagLogsList;
    private LinearLayout bridgeLogsList;
    private FrameLayout contentFrame;
    private LinearLayout infoRowsContainer;
    private GuardStoreManager.Status lastStatus = new GuardStoreManager.Status();
    private TextView heroTitle;
    private TextView heroSubtitle;
    private LinearLayout heroCard;
    private StatusIconView heroIcon;
    private TextView countValue;
    private TextView countLabel;
    private TextView cycleValue;
    private TextView cycleLabel;
    private Switch enableSwitch;
    private TextView initButton;
    private TextView openThemeButton;
    private TextView refreshButton;
    private TextView componentsHeader;
    private TextView actionHint;
    private ScrollView[] pages;
    private TextView[] tabViews;
    private Palette palette;
    private int currentTab = TAB_OVERVIEW;
    private boolean suppressSwitchEvent;

    private static final class Palette {
        final boolean dark;
        final int bg;
        final int surface;
        final int surfaceAlt;
        final int border;
        final int textPrimary;
        final int textMuted;
        final int okBg;
        final int okAccent;
        final int warnBg;
        final int warnAccent;
        final int errBg;
        final int errAccent;
        final int buttonPrimaryBg;
        final int buttonPrimaryText;
        final int buttonSecondaryBg;
        final int divider;

        Palette(boolean dark) {
            this.dark = dark;
            if (dark) {
                this.bg = 0xFF0E1014;
                this.surface = 0xFF181B22;
                this.surfaceAlt = 0xFF212631;
                this.border = 0xFF272C38;
                this.textPrimary = 0xFFF3F5F8;
                this.textMuted = 0xFF9AA3B5;
                this.okBg = 0xFF183022;
                this.okAccent = 0xFF7BE49D;
                this.warnBg = 0xFF2E2412;
                this.warnAccent = 0xFFFCD34D;
                this.errBg = 0xFF2F181B;
                this.errAccent = 0xFFFCA5A5;
                this.buttonPrimaryBg = 0xFF3B82F6;
                this.buttonPrimaryText = 0xFFFFFFFF;
                this.buttonSecondaryBg = 0xFF252A36;
                this.divider = 0xFF252A35;
            } else {
                this.bg = 0xFFF4F6F9;
                this.surface = 0xFFFFFFFF;
                this.surfaceAlt = 0xFFEDF1F7;
                this.border = 0xFFE3E7EF;
                this.textPrimary = 0xFF111418;
                this.textMuted = 0xFF647084;
                this.okBg = 0xFFE2F6E8;
                this.okAccent = 0xFF15803D;
                this.warnBg = 0xFFFEF3C7;
                this.warnAccent = 0xFFB45309;
                this.errBg = 0xFFFEE2E2;
                this.errAccent = 0xFFB91C1C;
                this.buttonPrimaryBg = 0xFF1E63F5;
                this.buttonPrimaryText = 0xFFFFFFFF;
                this.buttonSecondaryBg = 0xFFE9EEF7;
                this.divider = 0xFFE9EDF4;
            }
        }
    }

    /** Custom drawn circle status badge inspired by HyperOS/HyperIsland status tiles. */
    private static final class StatusIconView extends View {
        private int accentColor = 0xFF15803D;
        private int state = 0; // 0 = ok, 1 = warn, 2 = error
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint markPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path checkPath = new Path();

        StatusIconView(Context context) {
            super(context);
            this.ringPaint.setStyle(Paint.Style.STROKE);
            this.markPaint.setStyle(Paint.Style.STROKE);
            this.markPaint.setStrokeCap(Paint.Cap.ROUND);
            this.markPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setState(int state, int color) {
            this.state = state;
            this.accentColor = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.42f;
            float stroke = Math.max(4f, r * 0.14f);

            this.ringPaint.setColor(this.accentColor);
            this.ringPaint.setStrokeWidth(stroke);
            this.markPaint.setColor(this.accentColor);
            this.markPaint.setStrokeWidth(stroke);

            canvas.drawCircle(cx, cy, r, this.ringPaint);
            if (this.state == 0) {
                this.checkPath.reset();
                this.checkPath.moveTo(cx - r * 0.42f, cy + r * 0.02f);
                this.checkPath.lineTo(cx - r * 0.10f, cy + r * 0.34f);
                this.checkPath.lineTo(cx + r * 0.44f, cy - r * 0.28f);
                canvas.drawPath(this.checkPath, this.markPaint);
            } else if (this.state == 1) {
                canvas.drawLine(cx, cy - r * 0.36f, cx, cy + r * 0.12f, this.markPaint);
                canvas.drawPoint(cx, cy + r * 0.34f, this.markPaint);
            } else {
                float d = r * 0.32f;
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, this.markPaint);
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, this.markPaint);
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        this.palette = new Palette(dark);

        Window window = getWindow();
        if (Build.VERSION.SDK_INT < 35) {
            applyLegacySystemBarColors(window);
        }

        buildLayout();
        WindowInsetsController controller = window.getInsetsController();
        if (controller != null) {
            int lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(dark ? 0 : lightFlags, lightFlags);
        }
        refreshAsync();
    }

    @SuppressWarnings("deprecation")
    private void applyLegacySystemBarColors(Window window) {
        window.setStatusBarColor(this.palette.bg);
        window.setNavigationBarColor(this.palette.surface);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!this.busy) {
            refreshAsync();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        this.executor.shutdownNow();
    }

    private void buildLayout() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(this.palette.bg);

        final LinearLayout topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.HORIZONTAL);
        topHeader.setGravity(Gravity.CENTER_VERTICAL);
        topHeader.setPadding(dp(20), dp(14), dp(20), dp(12));

        TextView titleView = new TextView(this);
        titleView.setText("ThemeKeep");
        titleView.setTextColor(this.palette.textPrimary);
        titleView.setTextSize(26f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topHeader.addView(titleView, titleLp);

        this.refreshButton = new TextView(this);
        this.refreshButton.setText("刷新");
        this.refreshButton.setTextColor(this.palette.textPrimary);
        this.refreshButton.setTextSize(13f);
        this.refreshButton.setTypeface(Typeface.DEFAULT_BOLD);
        this.refreshButton.setPadding(dp(14), dp(8), dp(14), dp(8));
        this.refreshButton.setBackground(roundedBg(this.palette.surface, this.palette.border, 1, 18));
        this.refreshButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshAsync();
            }
        });
        topHeader.addView(this.refreshButton);
        root.addView(topHeader);

        this.contentFrame = new FrameLayout(this);
        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(this.contentFrame, frameLp);

        ScrollView overviewPage = buildOverviewPage();
        ScrollView componentsPage = buildComponentsPage();
        ScrollView logsPage = buildLogsPage();
        this.pages = new ScrollView[]{overviewPage, componentsPage, logsPage};
        for (ScrollView page : this.pages) {
            this.contentFrame.addView(page, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        final LinearLayout bottomNav = buildBottomBar();
        root.addView(bottomNav, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = insets.getInsets(WindowInsets.Type.statusBars()).top;
                int bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                topHeader.setPadding(dp(20), top + dp(12), dp(20), dp(10));
                bottomNav.setPadding(dp(12), dp(8), dp(12), bottom + dp(8));
                return insets;
            }
        });

        setContentView(root);
        selectTab(TAB_OVERVIEW);
    }

    private ScrollView buildOverviewPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(6), dp(18), dp(20));

        // 1. Bento Status Row (inspired by HyperIsland screenshot)
        LinearLayout bentoRow = new LinearLayout(this);
        bentoRow.setOrientation(LinearLayout.HORIZONTAL);
        bentoRow.setBaselineAligned(false);

        this.heroCard = new LinearLayout(this);
        this.heroCard.setOrientation(LinearLayout.VERTICAL);
        this.heroCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        this.heroCard.setMinimumHeight(dp(156));
        this.heroCard.setBackground(roundedBg(this.palette.warnBg, 0, 0, 22));

        this.heroTitle = new TextView(this);
        this.heroTitle.setText("正在检查状态");
        this.heroTitle.setTextColor(this.palette.warnAccent);
        this.heroTitle.setTextSize(22f);
        this.heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        this.heroCard.addView(this.heroTitle);

        this.heroSubtitle = new TextView(this);
        this.heroSubtitle.setText("读取状态中…");
        this.heroSubtitle.setTextColor(this.palette.textPrimary);
        this.heroSubtitle.setTextSize(12.5f);
        this.heroSubtitle.setLineSpacing(dpFloat(2f), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(6);
        subLp.bottomMargin = dp(10);
        this.heroCard.addView(this.heroSubtitle, subLp);

        View spacer = new View(this);
        this.heroCard.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout iconHolder = new LinearLayout(this);
        iconHolder.setGravity(Gravity.END | Gravity.BOTTOM);
        this.heroIcon = new StatusIconView(this);
        iconHolder.addView(this.heroIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        this.heroCard.addView(iconHolder);

        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f);
        heroLp.rightMargin = dp(10);
        bentoRow.addView(this.heroCard, heroLp);

        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topSmall = makeCard(20, 14);
        topSmall.setMinimumHeight(dp(84));
        this.countLabel = new TextView(this);
        this.countLabel.setText("已保留组件");
        this.countLabel.setTextColor(this.palette.textMuted);
        this.countLabel.setTextSize(12.5f);
        topSmall.addView(this.countLabel);

        this.countValue = new TextView(this);
        this.countValue.setText("-");
        this.countValue.setTextColor(this.palette.textPrimary);
        this.countValue.setTextSize(26f);
        this.countValue.setTypeface(Typeface.DEFAULT_BOLD);
        this.countValue.setPadding(0, dp(2), 0, 0);
        topSmall.addView(this.countValue);

        LinearLayout.LayoutParams smallTopLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        smallTopLp.bottomMargin = dp(10);
        rightCol.addView(topSmall, smallTopLp);

        LinearLayout bottomSmall = makeCard(20, 14);
        bottomSmall.setMinimumHeight(dp(84));
        this.cycleLabel = new TextView(this);
        this.cycleLabel.setText("最近拦截周期");
        this.cycleLabel.setTextColor(this.palette.textMuted);
        this.cycleLabel.setTextSize(12.5f);
        bottomSmall.addView(this.cycleLabel);

        this.cycleValue = new TextView(this);
        this.cycleValue.setText("-");
        this.cycleValue.setTextColor(this.palette.textPrimary);
        this.cycleValue.setTextSize(16f);
        this.cycleValue.setTypeface(Typeface.DEFAULT_BOLD);
        this.cycleValue.setPadding(0, dp(4), 0, 0);
        bottomSmall.addView(this.cycleValue);

        rightCol.addView(bottomSmall, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        bentoRow.addView(rightCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.85f));
        container.addView(bentoRow);

        // 2. Root Initialization & Switch Card
        LinearLayout controlCard = makeCard(22, 18);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = dp(14);
        container.addView(controlCard, ctrlLp);

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout switchTexts = new LinearLayout(this);
        switchTexts.setOrientation(LinearLayout.VERTICAL);
        TextView switchTitle = new TextView(this);
        switchTitle.setText("启用主题保留总开关");
        switchTitle.setTextColor(this.palette.textPrimary);
        switchTitle.setTextSize(15.5f);
        switchTitle.setTypeface(Typeface.DEFAULT_BOLD);
        switchTexts.addView(switchTitle);

        this.actionHint = new TextView(this);
        this.actionHint.setText("通过 KernelSU / Root 管理 " + ThemeSystemIdentity.CONFIG_DIR);
        this.actionHint.setTextColor(this.palette.textMuted);
        this.actionHint.setTextSize(12f);
        this.actionHint.setPadding(0, dp(2), 0, 0);
        switchTexts.addView(this.actionHint);
        switchRow.addView(switchTexts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        this.enableSwitch = new Switch(this);
        this.enableSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (!MainActivity.this.suppressSwitchEvent) {
                    runRootInitializeAsync(isChecked);
                }
            }
        });
        switchRow.addView(this.enableSwitch);
        controlCard.addView(switchRow);

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowLp.topMargin = dp(14);
        controlCard.addView(buttonRow, btnRowLp);

        this.initButton = makeButton("授权 Root 并初始化", true);
        this.initButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean targetEnable = !MainActivity.this.lastStatus.allowlistValid || MainActivity.this.lastStatus.allowlistEnabled;
                runRootInitializeAsync(targetEnable);
            }
        });
        LinearLayout.LayoutParams initLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f);
        initLp.rightMargin = dp(10);
        buttonRow.addView(this.initButton, initLp);

        this.openThemeButton = makeButton("打开主题商店", false);
        this.openThemeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchThemeManager();
            }
        });
        buttonRow.addView(this.openThemeButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f));

        // 3. System & Environment Info Card
        LinearLayout infoCard = makeCard(22, 18);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(14);
        container.addView(infoCard, infoLp);

        this.infoRowsContainer = new LinearLayout(this);
        this.infoRowsContainer.setOrientation(LinearLayout.VERTICAL);
        infoCard.addView(this.infoRowsContainer);

        scroll.addView(container);
        return scroll;
    }

    private ScrollView buildComponentsPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(6), dp(18), dp(20));

        LinearLayout headCard = makeCard(20, 16);
        this.componentsHeader = new TextView(this);
        this.componentsHeader.setText("已登记保护组件");
        this.componentsHeader.setTextColor(this.palette.textPrimary);
        this.componentsHeader.setTextSize(15f);
        this.componentsHeader.setTypeface(Typeface.DEFAULT_BOLD);
        headCard.addView(this.componentsHeader);
        container.addView(headCard);

        this.componentsList = new LinearLayout(this);
        this.componentsList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(12);
        container.addView(this.componentsList, listLp);

        scroll.addView(container);
        return scroll;
    }

    private ScrollView buildLogsPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(6), dp(18), dp(20));

        LinearLayout bridgeHeaderRow = makeLogHeaderCard("主题商店桥接日志 (Vector)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyLogsToClipboard();
            }
        });
        container.addView(bridgeHeaderRow);

        this.bridgeLogsList = new LinearLayout(this);
        this.bridgeLogsList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);
        container.addView(this.bridgeLogsList, bLp);

        LinearLayout diagCard = makeCard(20, 16);
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dcLp.topMargin = dp(16);
        TextView diagTitle = new TextView(this);
        diagTitle.setText("系统守护诊断事件 (events.jsonl)");
        diagTitle.setTextColor(this.palette.textPrimary);
        diagTitle.setTextSize(15f);
        diagTitle.setTypeface(Typeface.DEFAULT_BOLD);
        diagCard.addView(diagTitle);
        container.addView(diagCard, dcLp);

        this.diagLogsList = new LinearLayout(this);
        this.diagLogsList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(10);
        container.addView(this.diagLogsList, dLp);

        scroll.addView(container);
        return scroll;
    }

    private LinearLayout makeLogHeaderCard(String title, View.OnClickListener copyClick) {
        LinearLayout card = makeCard(20, 16);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(this.palette.textPrimary);
        tv.setTextSize(15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView copyBtn = new TextView(this);
        copyBtn.setText("复制");
        copyBtn.setTextColor(this.palette.buttonPrimaryBg);
        copyBtn.setTextSize(13f);
        copyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        copyBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        copyBtn.setOnClickListener(copyClick);
        card.addView(copyBtn);
        return card;
    }

    private LinearLayout buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(this.palette.surface);
        bar.setElevation(dp(4));

        String[] labels = {"概览", "组件", "日志"};
        this.tabViews = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int tabIdx = i;
            TextView tab = new TextView(this);
            tab.setText(labels[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(14f);
            tab.setTypeface(Typeface.DEFAULT_BOLD);
            tab.setPadding(0, dp(10), 0, dp(10));
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(tabIdx);
                }
            });
            this.tabViews[i] = tab;
            bar.addView(tab, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return bar;
    }

    private void selectTab(int index) {
        this.currentTab = index;
        for (int i = 0; i < this.pages.length; i++) {
            this.pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
            boolean selected = (i == index);
            this.tabViews[i].setTextColor(selected ? this.palette.buttonPrimaryBg : this.palette.textMuted);
            this.tabViews[i].setBackground(selected
                    ? roundedBg(this.palette.surfaceAlt, 0, 0, 14)
                    : null);
        }
    }

    private void refreshAsync() {
        if (this.busy) {
            return;
        }
        setBusy(true, "正在读取状态…");
        final Context appCtx = getApplicationContext();
        this.executor.execute(new Runnable() {
            @Override
            public void run() {
                final GuardStoreManager.Status status = GuardStoreManager.loadStatus(appCtx);
                MainActivity.this.mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, null);
                        applyStatus(status);
                    }
                });
            }
        });
    }

    private void runRootInitializeAsync(final boolean enabled) {
        if (this.busy) {
            return;
        }
        setBusy(true, "正在执行 Root 初始化…");
        final Context appCtx = getApplicationContext();
        this.executor.execute(new Runnable() {
            @Override
            public void run() {
                String message = null;
                String error = null;
                try {
                    message = GuardStoreManager.initializeOrSetEnabled(appCtx, enabled);
                } catch (Throwable th) {
                    error = th.getMessage() != null ? th.getMessage() : th.getClass().getSimpleName();
                }
                final GuardStoreManager.Status updated = GuardStoreManager.loadStatus(appCtx);
                final String okMsg = message;
                final String errMsg = error;
                MainActivity.this.mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, null);
                        applyStatus(updated);
                        if (errMsg != null) {
                            Toast.makeText(MainActivity.this, errMsg, Toast.LENGTH_LONG).show();
                        } else if (okMsg != null) {
                            Toast.makeText(MainActivity.this, okMsg, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private void setBusy(boolean busyState, String hintText) {
        this.busy = busyState;
        this.initButton.setEnabled(!busyState);
        this.enableSwitch.setEnabled(!busyState);
        this.refreshButton.setEnabled(!busyState);
        if (hintText != null) {
            this.actionHint.setText(hintText);
        }
    }

    private void applyStatus(GuardStoreManager.Status status) {
        this.lastStatus = status;

        String appVersionText = getSelfVersionText();
        int heroState;
        int heroBg;
        int heroAccent;
        String heroHeading;
        String heroSub;

        if (!status.rootGranted) {
            heroState = 1;
            heroBg = this.palette.warnBg;
            heroAccent = this.palette.warnAccent;
            heroHeading = status.statusReadFailed ? "状态读取失败" : "待授权 Root";
            heroSub = status.statusReadFailed ? status.rootError : "版本：" + appVersionText + "\n请在 KernelSU 授权 Root";
        } else if (!status.storeError.isEmpty()) {
            heroState = 1;
            heroBg = this.palette.warnBg;
            heroAccent = this.palette.warnAccent;
            heroHeading = "存储状态读取失败";
            heroSub = status.storeError;
        } else if (!status.dirsValid || !status.allowlistExists || !status.allowlistValid) {
            heroState = 1;
            heroBg = this.palette.warnBg;
            heroAccent = this.palette.warnAccent;
            heroHeading = "待初始化";
            heroSub = "版本：" + appVersionText + "\n点击下方一键修复目录";
        } else if (!status.allowlistEnabled) {
            heroState = 2;
            heroBg = this.palette.errBg;
            heroAccent = this.palette.errAccent;
            heroHeading = "已停用";
            heroSub = "版本：" + appVersionText + "\n保留总开关已关闭";
        } else if (status.systemHookReady && status.bridgeHookReady) {
            heroState = 0;
            heroBg = this.palette.okBg;
            heroAccent = this.palette.okAccent;
            heroHeading = "已激活";
            heroSub = "版本：" + appVersionText + "\n双端均已就绪";
        } else if (status.systemHookReady) {
            heroState = 0;
            heroBg = this.palette.okBg;
            heroAccent = this.palette.okAccent;
            heroHeading = "守护已激活";
            heroSub = "版本：" + appVersionText + "\n打开主题商店后加载桥接";
        } else {
            heroState = 2;
            heroBg = this.palette.errBg;
            heroAccent = this.palette.errAccent;
            heroHeading = "未激活";
            heroSub = "版本：" + appVersionText + "\n请在 Vector 勾选并重启";
        }

        this.heroCard.setBackground(roundedBg(heroBg, 0, 0, 22));
        this.heroTitle.setTextColor(heroAccent);
        this.heroTitle.setText(heroHeading);
        this.heroSubtitle.setText(heroSub);
        this.heroIcon.setState(heroState, heroAccent);

        int totalShown = status.dynamicCount + status.staticCount;
        boolean hasComponents = status.rootGranted && status.storeError.isEmpty();
        this.countValue.setText(hasComponents ? String.valueOf(totalShown) : "-");
        this.countLabel.setText(hasComponents
                ? ("动态 " + status.dynamicCount + " · 静态 " + status.staticCount)
                : "已保留组件");

        if (!status.rootGranted) {
            this.cycleValue.setText("未读取");
        } else if (status.lastErrors == 0) {
            this.cycleValue.setText("正常 (错误 0)");
        } else if (status.lastErrors > 0) {
            this.cycleValue.setText("异常 (" + status.lastErrors + ")");
        } else {
            this.cycleValue.setText(status.systemHookReady ? "待首次触发" : "未就绪");
        }

        this.suppressSwitchEvent = true;
        this.enableSwitch.setChecked(status.allowlistValid && status.allowlistEnabled);
        this.suppressSwitchEvent = false;
        boolean canTurnOff = status.rootGranted && status.allowlistValid && status.allowlistEnabled;
        this.enableSwitch.setEnabled(!this.busy && !status.statusReadFailed && (status.storeError.isEmpty() || canTurnOff)
                && (status.themeManagerTrusted || !status.rootGranted));
        this.initButton.setText(status.dirsValid && status.allowlistValid ? "检查 / 修复目录权限" : "授权 Root 并初始化");
        if (!status.storeError.isEmpty()) {
            this.actionHint.setText(status.storeError);
        } else if (!status.rootGranted) {
            this.actionHint.setText(status.rootError.isEmpty() ? "请先授予 KernelSU / Magisk Root 权限" : status.rootError);
        } else if (status.migratedFromLegacy) {
            this.actionHint.setText("已从旧目录自动迁移配置至 " + ThemeSystemIdentity.CONFIG_DIR);
        } else {
            this.actionHint.setText(status.storePermissionStatus);
        }

        populateInfoRows(status, appVersionText);
        populateComponentsList(status);
        populateLogsList(status);
    }

    private void populateInfoRows(GuardStoreManager.Status status, String appVersionText) {
        this.infoRowsContainer.removeAllViews();
        String uidDisplay = status.themeManagerUid > 0
                ? ("uid=" + status.themeManagerUid + (status.themeManagerTrusted ? " (已校验系统应用)" : " (非预期包属性)"))
                : "未找到 " + ThemeSystemIdentity.THEME_MANAGER_PACKAGE;
        String dirDisplay = !status.rootGranted
                ? "待 Root 读取"
                : (status.dirsValid ? "就绪 (" + ThemeSystemIdentity.CONFIG_DIR + ")" : status.storePermissionStatus);

        String[][] rows = {
            {"系统版本", Build.VERSION.INCREMENTAL + " (API " + Build.VERSION.SDK_INT + ")"},
            {"设备型号", Build.MODEL + " (" + Build.DEVICE + ")"},
            {"应用版本", appVersionText},
            {"Xposed 框架", status.frameworkVersion.isEmpty() ? "未读取（需 Root）" : status.frameworkVersion},
            {"主题商店 UID", uidDisplay},
            {"共享存储目录", dirDisplay},
            {"最近保护周期", status.rootGranted ? status.lastCycleSummary : "待 Root 读取"}
        };
        for (int i = 0; i < rows.length; i++) {
            addInfoRow(this.infoRowsContainer, rows[i][0], rows[i][1], i == rows.length - 1);
        }
    }

    private void addInfoRow(LinearLayout parent, String label, String value, boolean isLast) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(8), 0, isLast ? dp(2) : dp(10));

        TextView labelTv = new TextView(this);
        labelTv.setText(label);
        labelTv.setTextColor(this.palette.textPrimary);
        labelTv.setTextSize(14f);
        labelTv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(labelTv);

        TextView valTv = new TextView(this);
        valTv.setText(value);
        valTv.setTextColor(this.palette.textMuted);
        valTv.setTextSize(13f);
        valTv.setPadding(0, dp(2), 0, 0);
        row.addView(valTv);

        parent.addView(row);
        if (!isLast) {
            View divider = new View(this);
            divider.setBackgroundColor(this.palette.divider);
            parent.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        }
    }

    private void populateComponentsList(GuardStoreManager.Status status) {
        this.componentsList.removeAllViews();
        if (!status.rootGranted || !status.storeError.isEmpty()) {
            this.componentsHeader.setText("组件清单未读取");
            String reason = status.rootGranted ? status.storeError : status.rootError;
            this.componentsList.addView(makeEmptyCard(reason.isEmpty() ? "请在概览页刷新状态。" : reason));
            return;
        }
        this.componentsHeader.setText(
                "动态登记 " + status.dynamicCount + " 项 · 静态白名单 " + status.staticCount + " 项");
        if (status.components.isEmpty()) {
            this.componentsList.addView(makeEmptyCard("暂无已登记组件。请在主题商店中导入或应用任意本地主题/混搭组件后再点刷新。"));
            return;
        }
        for (GuardStoreManager.ComponentItem item : status.components) {
            LinearLayout card = makeCard(16, 14);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView pathTv = new TextView(this);
            pathTv.setText(item.path);
            pathTv.setTextColor(this.palette.textPrimary);
            pathTv.setTextSize(13.5f);
            pathTv.setTypeface(Typeface.DEFAULT_BOLD);
            pathTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            pathTv.setSingleLine(true);
            top.addView(pathTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tagTv = new TextView(this);
            tagTv.setText(item.source);
            boolean isDynamic = "动态登记".equals(item.source);
            tagTv.setTextColor(isDynamic ? this.palette.okAccent : this.palette.textMuted);
            tagTv.setTextSize(11f);
            tagTv.setPadding(dp(8), dp(2), dp(8), dp(2));
            tagTv.setBackground(roundedBg(isDynamic ? this.palette.okBg : this.palette.surfaceAlt, 0, 0, 10));
            top.addView(tagTv);
            card.addView(top);

            String shortHash = item.sha256 != null && item.sha256.length() > 16
                    ? item.sha256.substring(0, 16) + "…"
                    : item.sha256;
            TextView metaTv = new TextView(this);
            metaTv.setText(formatSize(item.size) + " · sha256=" + shortHash);
            metaTv.setTextColor(this.palette.textMuted);
            metaTv.setTextSize(11.5f);
            metaTv.setTypeface(Typeface.MONOSPACE);
            metaTv.setPadding(0, dp(4), 0, 0);
            card.addView(metaTv);

            this.componentsList.addView(card, lp);
        }
    }

    private void populateLogsList(GuardStoreManager.Status status) {
        this.bridgeLogsList.removeAllViews();
        this.diagLogsList.removeAllViews();
        if (!status.rootGranted) {
            this.bridgeLogsList.addView(makeEmptyCard(status.statusReadFailed ? status.rootError
                    : "需 Root 权限后才能读取 /data/adb/lspd/log/ 与诊断文件。"));
            return;
        }
        if (status.bridgeLogs.isEmpty()) {
            this.bridgeLogsList.addView(makeEmptyCard("本次开机日志中暂无两模块记录。"));
        } else {
            for (String line : status.bridgeLogs) {
                this.bridgeLogsList.addView(makeLogLineCard(line));
            }
        }
        if (status.diagnosticLogs.isEmpty()) {
            this.diagLogsList.addView(makeEmptyCard("暂无 events.jsonl 事件记录。"));
        } else {
            for (String line : status.diagnosticLogs) {
                this.diagLogsList.addView(makeLogLineCard(line));
            }
        }
    }

    private LinearLayout makeEmptyCard(String text) {
        LinearLayout card = makeCard(16, 16);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(this.palette.textMuted);
        tv.setTextSize(13f);
        card.addView(tv);
        return card;
    }

    private LinearLayout makeLogLineCard(String text) {
        LinearLayout card = makeCard(14, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(this.palette.textPrimary);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        card.addView(tv);
        return card;
    }

    private void launchThemeManager() {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(ThemeSystemIdentity.THEME_MANAGER_PACKAGE);
            if (intent == null) {
                Toast.makeText(this, "未找到可打开的主题商店界面", Toast.LENGTH_SHORT).show();
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable th) {
            Toast.makeText(this, "打开主题商店失败: " + th.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyLogsToClipboard() {
        StringBuilder sb = new StringBuilder();
        for (String line : this.lastStatus.bridgeLogs) {
            sb.append(line).append('\n');
        }
        for (String line : this.lastStatus.diagnosticLogs) {
            sb.append(line).append('\n');
        }
        if (sb.length() == 0) {
            Toast.makeText(this, "当前没有可复制的日志", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ThemeKeep Logs", sb.toString()));
            Toast.makeText(this, "已复制日志到剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private String getSelfVersionText() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Throwable ignored) {
            return "1.0.0";
        }
    }

    private LinearLayout makeCard(int radiusDp, int paddingDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp));
        card.setBackground(roundedBg(this.palette.surface, this.palette.border, 1, radiusDp));
        return card;
    }

    private TextView makeButton(String label, boolean primary) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(13.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(primary ? this.palette.buttonPrimaryText : this.palette.textPrimary);
        btn.setPadding(dp(12), dp(12), dp(12), dp(12));
        btn.setBackground(roundedBg(
                primary ? this.palette.buttonPrimaryBg : this.palette.buttonSecondaryBg,
                primary ? 0 : this.palette.border,
                primary ? 0 : 1,
                16));
        return btn;
    }

    private GradientDrawable roundedBg(int fillColor, int strokeColor, int strokeDp, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(dpFloat(radiusDp));
        if (strokeDp > 0) {
            drawable.setStroke(dp(strokeDp), strokeColor);
        }
        return drawable;
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float dpFloat(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
