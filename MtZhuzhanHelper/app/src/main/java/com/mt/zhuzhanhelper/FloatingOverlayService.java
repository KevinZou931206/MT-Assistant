package com.mt.zhuzhanhelper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public class FloatingOverlayService extends Service implements ZhuzhanRunner.Listener {
    private static final int LEATHER = 0xFF3A211A;
    private static final int GOLD = 0xFFF9CC72;
    private static final int BRONZE = 0xFFC69C62;
    private static final int IVORY = 0xFFFFF9EC;
    private static final int PARCHMENT = 0xFFFFF8E6;
    private static final int VERMILION = 0xFFC94827;
    private static final int BRICK = 0xFF9C2919;
    private static final int TURQUOISE = 0xFF68EBD1;
    private static final int MUTED = 0xFF775335;
    private static final int LOG_LIMIT = 40;
    private static final String[] MODE_NAMES = {"场外助战", "每日日常", "工会能量", "秘境宠物"};
    private static final String[] SHORT_NAMES = {"助战", "日常", "工会", "宠物"};
    private static final String CHANNEL_ID = "mt_zhuzhan_overlay";
    public static final String ACTION_INIT_PROJECTION = "com.mt.zhuzhanhelper.ACTION_INIT_PROJECTION";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";

    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private View rootView;
    private LinearLayout topBar;
    private ScrollView expandedBox;
    private TextView brand;
    private TextView tvMiniStatus;
    private Button btnToggleRun;
    private Button btnExpand;
    private Button btnCheck;
    private final Button[] modeButtons = new Button[MODE_NAMES.length];
    private LinearLayout slotGridContainer;
    private TextView slotCount;
    private TextView tvLog;
    private TextView logCount;
    private ScrollView logScroll;
    private final CheckBox[] slotCbs = new CheckBox[6];

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Deque<String> logLines = new ArrayDeque<>();
    private ZhuzhanRunner runner;
    private DailyRunner dailyRunner;
    private PetRunner petRunner;
    private int currentMode = DailyConfig.MODE_ZHUZHAN;
    private boolean expanded = false;
    private boolean displayingStop;
    private String lastStatus;
    private boolean receivedStartCommand;
    private int pendingCaptureAction;
    private boolean refreshing;
    private boolean destroyed;
    // 仅在主线程访问。保存表单时同步已存在的悬浮窗，不额外拉起服务。
    private static WeakReference<FloatingOverlayService> active = new WeakReference<>(null);

    static void refreshIfIdle() {
        FloatingOverlayService service = active.get();
        if (service == null || service.isAnyRunnerActive()) return;
        service.pendingCaptureAction = 0;
        service.currentMode = DailyConfig.loadActiveMode(service);
        service.refreshSlotCheckboxes();
        service.refreshModeUi();
    }

    private void unavailable(String reason) {
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
        stopSelf();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            startForegroundSafe(false);
        } catch (RuntimeException denied) {
            unavailable("系统未允许启动前台服务，请重新打开助手");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            unavailable("悬浮窗权限已关闭，请重新授权");
            return;
        }
        runner = new ZhuzhanRunner(this, this);
        dailyRunner = new DailyRunner(this, this);
        petRunner = new PetRunner(this, this);
        currentMode = DailyConfig.loadActiveMode(this);
        try {
            createOverlay();
            active = new WeakReference<>(this);
        } catch (RuntimeException denied) {
            unavailable("无法显示悬浮窗，请检查系统权限");
        }
    }

    private boolean isAnyRunnerActive() {
        return (runner != null && runner.isRunning())
                || (dailyRunner != null && dailyRunner.isRunning())
                || (petRunner != null && petRunner.isRunning());
    }

    private void stopAnyRunner() {
        pendingCaptureAction = 0;
        if (runner != null) runner.stop();
        if (dailyRunner != null) dailyRunner.stop();
        if (petRunner != null) petRunner.stop();
    }

    private void startCurrentMode() {
        if (currentMode != DailyConfig.loadActiveMode(this)) {
            refreshIfIdle();
            onLog("运行模式已变更，请核对后再点开始");
            return;
        }
        if (currentMode == DailyConfig.MODE_DAILY) {
            dailyRunner.startDaily();
        } else if (currentMode == DailyConfig.MODE_GUILD_ENERGY) {
            dailyRunner.startGuildEnergy();
        } else if (currentMode == DailyConfig.MODE_PET_SECRET) {
            petRunner.start();
        } else {
            runner.startFarming();
        }
    }

    private String getModeReadyText() {
        if (currentMode == DailyConfig.MODE_DAILY) return "日常就绪";
        if (currentMode == DailyConfig.MODE_GUILD_ENERGY) return "工会能量就绪";
        if (currentMode == DailyConfig.MODE_PET_SECRET) return "秘境宠物就绪";
        return "助战就绪";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (active.get() != this || isAnyRunnerActive()) return START_NOT_STICKY;
        boolean projection = intent != null && ACTION_INIT_PROJECTION.equals(intent.getAction());
        int autoStart = projection ? intent.getIntExtra(ScreenCaptureRequestActivity.EXTRA_AUTO_START_MODE, 0) : 0;
        // 主界面主动授权为 0。带启动动作的回调必须来自本次小窗中仍有效的请求。
        // 关闭后迟到的回调可能重新创建服务，此时既不录屏，也不恢复任务。
        if (autoStart != 0 && pendingCaptureAction != autoStart) {
            if (!receivedStartCommand) stopSelf(startId);
            return START_NOT_STICKY;
        }
        receivedStartCommand = true;
        refreshIfIdle();
        if (projection) {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            if (intent.getIntExtra("expected_mode", -1) != currentMode) autoStart = 0;
            if (data != null) {
                try {
                    startForegroundSafe(true);
                } catch (RuntimeException denied) {
                    onLog("系统拒绝录屏服务，请重新授权");
                    onStatus("录屏授权失败");
                    return START_NOT_STICKY;
                }
                boolean ok = ScreenCaptureManager.getInstance().start(this, resultCode, data);
                if (ok) {
                    onLog("录屏取帧已就绪 (" + ScreenCaptureManager.getInstance().getScreenWidth()
                            + "x" + ScreenCaptureManager.getInstance().getScreenHeight() + ")");
                    onStatus(getModeReadyText());
                    if (autoStart == 1 && !isAnyRunnerActive()) {
                        setExpanded(false);
                        snapToSafeTopBar();
                        startCurrentMode();
                    } else if (autoStart == 2 && !isAnyRunnerActive()) {
                        setExpanded(false);
                        snapToSafeTopBar();
                        runner.startCheckOnly();
                    }
                } else {
                    onLog("初始化录屏失败，请重试授权。");
                    onStatus("录屏初始化失败");
                }
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        if (active.get() == this) active.clear();
        mainHandler.removeCallbacksAndMessages(null);
        stopAnyRunner();
        ScreenCaptureManager.getInstance().stop();
        if (wm != null && rootView != null) {
            try { wm.removeView(rootView); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundSafe(boolean withMediaProjection) {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "MT助手悬浮窗", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        Notification n = builder.setContentTitle("MT助手·开源版")
                .setContentText(withMediaProjection ? "屏幕识别已开启，可在悬浮窗停止任务" : "悬浮窗已开启，可在游戏中选择任务")
                .setSmallIcon(R.drawable.ic_stat_mt)
                .setColor(VERMILION)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (withMediaProjection) {
                startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else if (Build.VERSION.SDK_INT >= 34) {
                startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(101, n);
            }
        } else {
            startForeground(101, n);
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable roundedBg(int radiusDp, int strokeColor, int... colors) {
        GradientDrawable gd = new GradientDrawable();
        if (colors.length == 1) {
            gd.setColor(colors[0]);
        } else {
            gd.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            gd.setColors(colors);
        }
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) gd.setStroke(dp(1), strokeColor);
        return gd;
    }

    private RippleDrawable pressable(int radius, int border, int... colors) {
        boolean transparent = colors[0] == Color.TRANSPARENT;
        boolean dark = !transparent && Color.luminance(colors[0]) < 0.35f;
        int ripple = dark ? 0x48FFE0A3 : 0x247F3C15;
        GradientDrawable mask = transparent ? roundedBg(radius, 0, IVORY) : null;
        return new RippleDrawable(ColorStateList.valueOf(ripple), roundedBg(radius, border, colors), mask);
    }

    private RippleDrawable redButton(int radius) {
        return pressable(radius, GOLD, VERMILION, BRICK);
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams fullRow(int height, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height);
        lp.topMargin = dp(top);
        return lp;
    }

    private LinearLayout.LayoutParams cell(int height, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, 1f);
        lp.setMarginStart(dp(gap));
        return lp;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private Button button(String title, int foreground, RippleDrawable background) {
        Button b = new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(foreground);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setIncludeFontPadding(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(dp(2), 0, dp(2), 0);
        b.setBackground(background);
        return b;
    }

    private void createOverlay() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                overlayWidth(false), WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.setTitle("MT助手");

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackground(roundedBg(15, GOLD, 0xFF503025, LEATHER, 0xFF2D1813));
        container.setPadding(0, 0, 0, 0);
        topBar = buildControlBar();
        container.addView(topBar, fullRow(dp(40), 0));

        // 顶部操作条始终可见，小屏仅滚动下方内容。
        expandedBox = new ScrollView(this);
        expandedBox.setVisibility(View.GONE);
        expandedBox.setVerticalScrollBarEnabled(false);
        expandedBox.setBackground(roundedBg(13, BRONZE, PARCHMENT, 0xFFFFF2D5));
        expandedBox.addView(buildPanel());
        LinearLayout.LayoutParams panel = fullRow(LinearLayout.LayoutParams.WRAP_CONTENT, 0);
        panel.leftMargin = panel.rightMargin = panel.bottomMargin = dp(2);
        container.addView(expandedBox, panel);

        refreshSlotCheckboxes();
        refreshModeUi();
        rootView = container;
        applySafeTopBarPosition();
        rootView.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                // 展开、切换模式后使用新的实测高度，避免底部按钮移到屏幕外。
                mainHandler.post(this::clampAfterLayout);
            }
        });
        wm.addView(container, params);
    }

    private LinearLayout buildControlBar() {
        LinearLayout bar = row();
        bar.setPadding(dp(6), dp(4), dp(4), dp(4));
        DragArea drag = new DragArea();
        ImageView badge = new ImageView(this);
        badge.setImageResource(R.drawable.ic_mt_badge);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        drag.addView(badge, dp(23), dp(23));
        brand = label("MT助手", 13, IVORY, true);
        brand.setPadding(dp(4), 0, dp(2), 0);
        brand.setVisibility(View.GONE);
        drag.addView(brand);
        tvMiniStatus = label(getModeReadyText(), 11, TURQUOISE, true);
        tvMiniStatus.setPadding(dp(6), 0, dp(4), 0);
        drag.addView(tvMiniStatus, cell(LinearLayout.LayoutParams.MATCH_PARENT, 0));
        bar.addView(drag, cell(LinearLayout.LayoutParams.MATCH_PARENT, 0));

        btnToggleRun = button("开始", IVORY, redButton(9));
        styleRunButton(false);
        btnToggleRun.setOnClickListener(v -> {
            if (isAnyRunnerActive()) {
                stopAnyRunner();
            } else if (!displayingStop) {
                // 后台刚释放占用而主线程尚未刷新时，不能把点击「停止」解释成重新启动。
                beginAction(false);
            }
        });
        addBarButton(bar, btnToggleRun, 56);
        btnExpand = button("展开", IVORY, pressable(9, BRONZE, 0xFF81502E, 0xFF583222));
        btnExpand.setOnClickListener(v -> {
            if (!isAnyRunnerActive()) setExpanded(!expanded);
        });
        addBarButton(bar, btnExpand, 46);
        Button close = button("×", GOLD, pressable(9, 0, LEATHER));
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        close.setTypeface(Typeface.DEFAULT);
        close.setContentDescription("停止任务并关闭MT助手悬浮窗");
        close.setOnClickListener(v -> {
            stopAnyRunner();
            stopSelf();
        });
        addBarButton(bar, close, 28);
        return bar;
    }

    private void styleRunButton(boolean running) {
        displayingStop = running;
        btnToggleRun.setText(running ? "停止" : "开始");
        btnToggleRun.setBackground(running ? pressable(9, GOLD, 0xFFA81820, 0xFF6A1012) : redButton(9));
        Drawable icon = null;
        if (getResources().getConfiguration().fontScale <= 1.15f) {
            icon = running ? roundedBg(2, 0, IVORY)
                    : androidx.appcompat.content.res.AppCompatResources.getDrawable(this, R.drawable.ic_play);
        }
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(IVORY);
            int size = dp(running ? 10 : 12);
            icon.setBounds(0, 0, size, size);
        }
        int padding = dp(icon == null ? 2 : 6);
        btnToggleRun.setPadding(padding, 0, padding, 0);
        btnToggleRun.setCompoundDrawablePadding(dp(3));
        btnToggleRun.setCompoundDrawablesRelative(icon, null, null, null);
    }

    private void addBarButton(LinearLayout bar, Button button, int width) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(width), LinearLayout.LayoutParams.MATCH_PARENT);
        lp.setMarginStart(dp(4));
        bar.addView(button, lp);
    }

    private void beginAction(boolean checkOnly) {
        if (isAnyRunnerActive()) return;
        setExpanded(false);
        snapToSafeTopBar();
        if (MtAccessibilityService.isServiceConnected() && !ScreenCaptureManager.getInstance().isReady()) {
            requestScreenCapture(checkOnly ? 2 : 1);
        } else if (checkOnly) {
            runner.startCheckOnly();
        } else {
            startCurrentMode();
        }
    }

    // 拖动柄、徽标和状态共用一块触摸区域，不拦截开始、停止或关闭。
    private final class DragArea extends LinearLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int slop = ViewConfiguration.get(FloatingOverlayService.this).getScaledTouchSlop();
        private int startX, startY;
        private float rawX, rawY;
        private boolean moved;

        DragArea() {
            super(FloatingOverlayService.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            paint.setColor(GOLD);
            setPadding(dp(15), 0, 0, 0);
            setOnClickListener(v -> {
                if (!isAnyRunnerActive()) setExpanded(!expanded);
            });
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            for (int row = -1; row <= 1; row++) {
                float cy = getHeight() * 0.5f + row * dp(5);
                canvas.drawCircle(dp(3), cy, dp(1), paint);
                canvas.drawCircle(dp(8), cy, dp(1), paint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (isAnyRunnerActive()) return true;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x;
                    startY = params.y;
                    rawX = event.getRawX();
                    rawY = event.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - rawX);
                    int dy = Math.round(event.getRawY() - rawY);
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                    if (moved) {
                        params.x = startX + dx;
                        params.y = startY + dy;
                        updatePosition();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    moved = false;
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        @Override public boolean performClick() {
            return super.performClick();
        }
    }

    private LinearLayout buildPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(12), dp(12), dp(12));
        panel.addView(label("运行模式", 13, LEATHER, true));

        LinearLayout modes = row();
        modes.setBackground(roundedBg(11, BRONZE, 0xFFEBD4AB, 0xFFF7E5C5));
        modes.setPadding(dp(3), dp(3), dp(3), dp(3));
        for (int i = 0; i < modeButtons.length; i++) {
            int mode = i;
            Button choice = button(MODE_NAMES[i], MUTED, pressable(9, 0, Color.TRANSPARENT));
            choice.setContentDescription(MODE_NAMES[i]);
            choice.setOnClickListener(v -> {
                if (isAnyRunnerActive() || currentMode == mode) return;
                pendingCaptureAction = 0;
                currentMode = mode;
                DailyConfig.saveActiveMode(this, mode);
                MainActivity.syncOverlayChanges();
                refreshModeUi();
            });
            modes.addView(choice, cell(dp(33), i == 0 ? 0 : 2));
            modeButtons[i] = choice;
        }
        panel.addView(modes, fullRow(LinearLayout.LayoutParams.WRAP_CONTENT, 8));

        slotGridContainer = new LinearLayout(this);
        slotGridContainer.setOrientation(LinearLayout.VERTICAL);
        slotCount = sectionTitle(slotGridContainer, "助战槽位");
        for (int r = 0; r < 2; r++) {
            LinearLayout slots = row();
            for (int c = 0; c < 3; c++) {
                CheckBox cb = new CheckBox(this);
                cb.setMinHeight(0);
                cb.setMinimumHeight(0);
                cb.setButtonDrawable(null);
                cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                cb.setSingleLine(true);
                cb.setIncludeFontPadding(false);
                cb.setEllipsize(TextUtils.TruncateAt.END);
                cb.setTypeface(Typeface.DEFAULT_BOLD);
                cb.setGravity(Gravity.CENTER);
                cb.setPadding(dp(4), 0, dp(4), 0);
                cb.setOnCheckedChangeListener((b, checked) -> {
                    styleSlot(cb);
                    if (!refreshing && !isAnyRunnerActive()) {
                        updateSlotCount();
                        saveSlotCheckboxes();
                    }
                });
                slotCbs[r * 3 + c] = cb;
                slots.addView(cb, cell(dp(34), c == 0 ? 0 : 6));
            }
            slotGridContainer.addView(slots, fullRow(LinearLayout.LayoutParams.WRAP_CONTENT, r == 0 ? 8 : 6));
        }
        panel.addView(slotGridContainer);

        LinearLayout actions = row();
        btnCheck = button("查当前属性", LEATHER, pressable(9, 0xFFAE6C2C, 0xFFFFE7A5, GOLD));
        btnCheck.setOnClickListener(v -> beginAction(true));
        LinearLayout.LayoutParams checkLp = cell(dp(37), 0);
        checkLp.setMarginEnd(dp(8));
        actions.addView(btnCheck, checkLp);

        Button settings = button("设置与清单", LEATHER, pressable(9, BRONZE, PARCHMENT, 0xFFF2DCB5));
        settings.setOnClickListener(v -> {
            if (isAnyRunnerActive()) {
                onLog("请先停止当前任务再打开设置");
                return;
            }
            setExpanded(false);
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try {
                startActivity(intent);
            } catch (RuntimeException denied) {
                onStatus("请从桌面打开MT助手·开源版");
            }
        });
        actions.addView(settings, cell(dp(37), 0));
        panel.addView(actions, fullRow(LinearLayout.LayoutParams.WRAP_CONTENT, 14));

        View divider = new View(this);
        divider.setBackgroundColor(0xFFE3C798);
        panel.addView(divider, fullRow(dp(1), 14));
        logCount = sectionTitle(panel, "运行日志");
        logScroll = new ScrollView(this);
        logScroll.setNestedScrollingEnabled(true);
        logScroll.setBackground(roundedBg(10, 0xFFDCBB85, 0xFFF5E5C6, 0xFFFCEDCB));
        tvLog = label("核对模式与设置后，点击「开始」。", 11, MUTED, false);
        tvLog.setSingleLine(false);
        tvLog.setEllipsize(null);
        tvLog.setLineSpacing(dp(3), 1f);
        tvLog.setPadding(dp(10), dp(9), dp(10), dp(9));
        logScroll.addView(tvLog);
        panel.addView(logScroll, fullRow(dp(116), 8));
        return panel;
    }

    private TextView sectionTitle(LinearLayout parent, String title) {
        LinearLayout heading = row();
        heading.addView(label(title, 13, LEATHER, true), cell(LinearLayout.LayoutParams.WRAP_CONTENT, 0));
        TextView caption = label("", 11, MUTED, false);
        heading.addView(caption);
        parent.addView(heading, fullRow(LinearLayout.LayoutParams.WRAP_CONTENT, 14));
        return caption;
    }

    private void refreshModeUi() {
        if (destroyed || isAnyRunnerActive()) return;
        for (int i = 0; i < modeButtons.length; i++) {
            Button button = modeButtons[i];
            boolean selected = i == currentMode;
            button.setSelected(selected);
            button.setTextColor(selected ? IVORY : LEATHER);
            button.setBackground(selected ? redButton(8) : pressable(8, 0, Color.TRANSPARENT));
        }
        boolean showSlots = currentMode == DailyConfig.MODE_ZHUZHAN;
        slotGridContainer.setVisibility(showSlots ? View.VISIBLE : View.GONE);
        btnCheck.setVisibility(showSlots ? View.VISIBLE : View.GONE);
        setStatus(getModeReadyText());
    }

    private void styleSlot(CheckBox box) {
        boolean selected = box.isChecked();
        String name = String.valueOf(box.getTag());
        box.setText(selected ? getString(R.string.checked_slot, name) : name);
        box.setTextColor(selected ? 0xFF882919 : MUTED);
        box.setBackground(selected ? pressable(9, 0xFFBE7031, 0xFFFFEDBD, 0xFFFFDC90)
                : pressable(9, BRONZE, IVORY));
    }

    private void updateSlotCount() {
        int count = 0;
        for (CheckBox cb : slotCbs) if (cb.isChecked()) count++;
        slotCount.setText(getString(R.string.overlay_slots, count, slotCbs.length));
    }

    private int overlayWidth(boolean showPanel) {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.min(dp(showPanel ? 320 : 280), screen - dp(16));
    }

    private boolean clampPosition() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int oldX = params.x;
        int oldY = params.y;
        params.x = Math.max(0, Math.min(oldX, dm.widthPixels - params.width));
        int height = expanded ? rootView.getHeight() : topBar.getLayoutParams().height;
        params.y = Math.max(0, Math.min(oldY, dm.heightPixels - height));
        return params.x != oldX || params.y != oldY;
    }

    private void clampAfterLayout() {
        if (!destroyed && clampPosition()) updatePosition();
    }

    private void updatePosition() {
        if (destroyed || wm == null || rootView == null || !rootView.isAttachedToWindow()) return;
        clampPosition();
        try {
            wm.updateViewLayout(rootView, params);
        } catch (RuntimeException denied) {
            stopAnyRunner();
            stopSelf();
        }
    }

    private void setExpanded(boolean show) {
        if (show) pendingCaptureAction = 0;
        expanded = show;
        expandedBox.setVisibility(show ? View.VISIBLE : View.GONE);
        btnExpand.setText(show ? "收起" : "展开");
        int width = overlayWidth(show);
        params.x += (params.width - width) / 2;
        params.width = width;
        updateBrandVisibility();
        setStatus(lastStatus);
        updatePosition();
        if (show) renderLogs();
    }

    private void updateBrandVisibility() {
        boolean fits = expanded && params.width >= dp(310) && getResources().getConfiguration().fontScale <= 1.1f;
        brand.setVisibility(fits ? View.VISIBLE : View.GONE);
    }

    private void requestScreenCapture(int autoStartMode) {
        Intent i = new Intent(this, ScreenCaptureRequestActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(ScreenCaptureRequestActivity.EXTRA_AUTO_START_MODE, autoStartMode);
        i.putExtra("expected_mode", currentMode);
        try {
            pendingCaptureAction = autoStartMode;
            startActivity(i);
        } catch (RuntimeException unavailable) {
            pendingCaptureAction = 0;
            onStatus("请从主界面授权录屏");
        }
    }

    private void applySafeTopBarPosition() {
        DisplayMetrics dm = new DisplayMetrics();
        if (wm != null && wm.getDefaultDisplay() != null) {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } else {
            dm = getResources().getDisplayMetrics();
        }
        int width = dm.widthPixels;
        int height = dm.heightPixels;
        int cutout = NonRootController.cutoutTop(this);
        int extra = height - Math.round(width * 16f / 9f);
        if (cutout <= 0 && extra > dp(28)) cutout = dp(28);
        int decoration = (extra - cutout) / 2;
        int barHeight;
        if (decoration >= dp(32)) {
            // 720×1560 真机上的装饰带为 y=70..174，保留两侧余量。
            barHeight = Math.min(dp(40), decoration - dp(4));
            params.y = cutout + (decoration - barHeight) / 2;
        } else {
            // 16:9 没有额外装饰带。避开顶部战斗信息以及 y=145 起的副本标签。
            int firstTab = Math.round(width * 145f / 720f);
            int header = Math.round(width * 72f / 720f);
            barHeight = Math.min(dp(40), firstTab - header - 2);
            params.y = Math.max(0, cutout) + header;
        }
        topBar.getLayoutParams().height = barHeight;
        params.x = Math.max(0, (width - params.width) / 2);
        boolean compact = overlayWidth(true) < dp(285) || getResources().getConfiguration().fontScale > 1.2f;
        for (int i = 0; i < modeButtons.length; i++) {
            modeButtons[i].setText(compact ? SHORT_NAMES[i] : MODE_NAMES[i]);
        }
        int screen = getResources().getDisplayMetrics().heightPixels;
        logScroll.getLayoutParams().height = Math.min(dp(130), Math.max(dp(78), screen - dp(360)));
    }

    private void snapToSafeTopBar() {
        applySafeTopBarPosition();
        updatePosition();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (destroyed || rootView == null) return;
        params.width = overlayWidth(expanded);
        updateBrandVisibility();
        styleRunButton(isAnyRunnerActive());
        snapToSafeTopBar();
        rootView.requestLayout();
    }

    private void refreshSlotCheckboxes() {
        List<ConfigStore.SlotTarget> list = ConfigStore.loadTargets(this);
        refreshing = true;
        try {
            for (int i = 0; i < slotCbs.length; i++) {
                ConfigStore.SlotTarget t = list.get(i);
                CheckBox cb = slotCbs[i];
                cb.setTag(t.slot + "  " + t.hero);
                cb.setContentDescription(t.slot + "号槽位，" + t.hero + "，" + t.attr + "至少" + t.minValue);
                cb.setChecked(t.enabled);
                styleSlot(cb);
            }
            updateSlotCount();
        } finally {
            refreshing = false;
        }
    }

    private void saveSlotCheckboxes() {
        List<ConfigStore.SlotTarget> list = ConfigStore.loadTargets(this);
        for (int i = 0; i < 6 && i < list.size(); i++) {
            if (slotCbs[i] != null) {
                list.get(i).enabled = slotCbs[i].isChecked();
            }
        }
        ConfigStore.saveTargets(this, list);
        MainActivity.syncOverlayChanges();
    }

    @Override
    public void onLog(String msg) {
        mainHandler.post(() -> {
            if (destroyed) return;
            logLines.addLast(msg);
            while (logLines.size() > LOG_LIMIT) logLines.removeFirst();
            if (expanded) renderLogs();
        });
    }

    private void renderLogs() {
        if (logLines.isEmpty()) return;
        logCount.setText(getString(R.string.overlay_logs, logLines.size()));
        SpannableStringBuilder lines = new SpannableStringBuilder();
        for (String line : logLines) {
            if (lines.length() > 0) lines.append('\n');
            int start = lines.length();
            lines.append(line);
            int timestamp = line.startsWith("[") ? line.indexOf(']') + 1 : 0;
            if (timestamp > 0) {
                lines.setSpan(new ForegroundColorSpan(MUTED), start, start + timestamp,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int color = LEATHER;
            if (line.contains("⚠") || line.contains("失败") || line.contains("异常")) {
                color = BRICK;
            } else if (line.contains("✔") || line.contains("命中目标")) {
                color = 0xFF106453;
            }
            if (line.length() > timestamp) {
                lines.setSpan(new ForegroundColorSpan(color), start + timestamp, lines.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        tvLog.setText(lines);
        logScroll.post(() -> {
            if (!destroyed && expanded) logScroll.fullScroll(View.FOCUS_DOWN);
        });
    }

    @Override
    public void onStatus(String statusLine) {
        mainHandler.post(() -> { if (!destroyed) setStatus(statusLine); });
    }

    private void setStatus(String status) {
        lastStatus = status;
        String mode = SHORT_NAMES[currentMode];
        boolean includesMode = status.contains(mode)
                || (currentMode == DailyConfig.MODE_PET_SECRET && status.startsWith("秘境"));
        tvMiniStatus.setText(expanded || includesMode ? status : mode + " · " + status);
    }

    @Override
    public void onStateChanged(boolean running) {
        mainHandler.post(() -> {
            if (destroyed || running != isAnyRunnerActive()) return;
            for (CheckBox cb : slotCbs) cb.setEnabled(!running);
            for (Button mode : modeButtons) mode.setEnabled(!running);
            styleRunButton(running);
            btnCheck.setEnabled(!running);
            btnExpand.setEnabled(!running);
            btnExpand.setAlpha(running ? 0.5f : 1f);
            if (!running) {
                // 保留结束原因，直到下一次操作。
                refreshSlotCheckboxes();
                setExpanded(true);
            }
        });
    }
}
