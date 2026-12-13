package com.mt.zhuzhanhelper;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.WindowInsets;
import android.view.WindowManager;

/**
 * 真机免 ROOT 控制器：
 * - 截屏：MediaProjection (ScreenCaptureManager)
 * - 点击：AccessibilityService (MtAccessibilityService)
 * - 分辨率适配：自动检测全面屏上下黑边（letterbox）并将游戏视口归一化至 720x1280 基准坐标，
 *   点击时反向映射到真机物理像素坐标（兼容 720x1560、1080x2340、720x1280 等竖屏分辨率）。
 */
public class NonRootController implements DeviceController {
    public static final int REF_W = 720;
    public static final int REF_H = 1280;

    private final Context context;

    private final GameViewport viewport = new GameViewport();
    private long sessionId;

    public NonRootController(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public boolean openSession() {
        sessionId = ScreenCaptureManager.getInstance().activeSession();
        return MtAccessibilityService.isServiceConnected() && sessionId != 0;
    }

    @Override
    public boolean isNonRootMode() {
        return true;
    }

    @Override
    public String getModeLabel() {
        int sw = ScreenCaptureManager.getInstance().getScreenWidth();
        int sh = ScreenCaptureManager.getInstance().getScreenHeight();
        if (sw > 0 && sh > 0) {
            return "免ROOT模式 (" + sw + "x" + sh + ")";
        }
        return "免ROOT模式";
    }

    private void checkSession() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        ScreenCaptureManager capture = ScreenCaptureManager.getInstance();
        if (sessionId == 0 || sessionId != capture.activeSession()) {
            throw new IllegalStateException("录屏会话已结束，请重新授权");
        }
        if (!capture.matchesDisplay(context)) {
            throw new IllegalStateException("屏幕方向或尺寸改变，请在竖屏重新授权录屏");
        }
    }

    private MtAccessibilityService inputService() throws InterruptedException {
        checkSession();
        MtAccessibilityService svc = MtAccessibilityService.getInstance();
        if (svc == null || !ScreenCaptureManager.getInstance().hasFreshFrame(sessionId)) {
            throw new IllegalStateException("无障碍服务已断开或录屏画面已失效");
        }
        if (!ConfigStore.GAME_PACKAGE.equals(getFocusedWindow())) {
            throw new IllegalStateException("游戏不在前台，已停止操作");
        }
        return svc;
    }

    private static void requireGesture(boolean completed) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (!completed) throw new IllegalStateException("手势未完成或游戏已切出，已停止操作");
    }

    @Override
    public void tap(int x, int y) throws Exception {
        requireGesture(inputService().tapSync(viewport.x(x), viewport.y(y)));
    }

    @Override
    public void swipe(int x1, int y1, int x2, int y2, int durationMs) throws Exception {
        requireGesture(inputService().swipeSync(viewport.x(x1), viewport.y(y1),
                viewport.x(x2), viewport.y(y2), durationMs));
    }

    @Override
    public void heldDrag(int x1, int y1, int x2, int y2, int dragMs, int holdMs) throws Exception {
        requireGesture(inputService().heldDragSync(viewport.x(x1), viewport.y(y1),
                viewport.x(x2), viewport.y(y2), dragMs, holdMs));
    }

    @Override
    public boolean inputText(String text) throws Exception {
        return inputService().setTextInFocusedEdit(text);
    }

    @Override
    public void launchGame() throws Exception {
        checkSession();
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(ConfigStore.GAME_PACKAGE);
        if (launch == null) {
            launch = new Intent();
            launch.setClassName(ConfigStore.GAME_PACKAGE, ConfigStore.GAME_ACTIVITY);
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            context.startActivity(launch);
        } catch (Exception e) {
            throw new RuntimeException("未能启动 豆豆mt，请确认手机已安装该游戏 (" + ConfigStore.GAME_PACKAGE + ")");
        }
    }

    @Override
    public void forceRestartGame() throws Exception {
        // 不猜测弹窗的确认位置。未识别断线对话框时只重新拉起游戏。
        launchGame();
        Thread.sleep(3500);
    }

    @Override
    public String getFocusedWindow() {
        return MtAccessibilityService.getCurrentPackageName();
    }

    @Override
    public RootController.RawFrame captureScreen() throws Exception {
        checkSession();
        RootController.RawFrame raw = ScreenCaptureManager.getInstance().captureRawFrame(sessionId);
        return viewport.normalize(raw, cutoutTop(context));
    }

    static int cutoutTop(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager wm = context.getSystemService(WindowManager.class);
            if (wm != null) {
                WindowInsets insets = wm.getCurrentWindowMetrics().getWindowInsets();
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) return cutout.getSafeInsetTop();
            }
        }
        return 0;
    }

    @Override
    public void close() {
        sessionId = 0; // 录屏由悬浮窗统一释放。
    }
}
