package com.mt.zhuzhanhelper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 免 ROOT 无障碍手势服务：负责在未 ROOT 真机上执行模拟点击与前台应用包名感知。
 */
public class MtAccessibilityService extends AccessibilityService {
    private static volatile MtAccessibilityService instance;

    public static MtAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isServiceConnected() {
        return instance != null;
    }

    public static boolean isEnabledInSettings(Context ctx) {
        if (instance != null) return true;
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(enabled)) return false;
            String expected = new ComponentName(ctx, MtAccessibilityService.class).flattenToString();
            String expectedShort = new ComponentName(ctx, MtAccessibilityService.class).flattenToShortString();
            for (String s : enabled.split(":")) {
                if (expected.equalsIgnoreCase(s) || expectedShort.equalsIgnoreCase(s)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static String getCurrentPackageName() {
        MtAccessibilityService svc = instance;
        if (svc == null) return "";
        // 切出应用或系统窗口覆盖时绝不能用之前的事件包名代替当前窗口。
        try {
            AccessibilityNodeInfo root = svc.getRootInActiveWindow();
            if (root == null) return "";
            try {
                CharSequence pkg = root.getPackageName();
                return pkg == null ? "" : pkg.toString();
            } finally {
                root.recycle();
            }
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    private boolean canDispatch() {
        return instance == this && !Thread.currentThread().isInterrupted()
                && ConfigStore.GAME_PACKAGE.equals(getCurrentPackageName());
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 手势派发前实时检查活动窗口，不存储其他应用的窗口事件。
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public boolean tapSync(float x, float y) {
        return dispatchStrokeSync(x, y, x, y, 45);
    }

    public boolean swipeSync(float x1, float y1, float x2, float y2, long durationMs) {
        long dur = Math.max(80L, Math.min(3000L, durationMs));
        return dispatchStrokeSync(x1, y1, x2, y2, dur);
    }

    // 静止的续接手势可能不产生移动事件，游戏会沿用上一段的高速滑动惯性。
    // 将最后至多 6 像素留给减速段，两段在原路径内连续，禁止越过目标。
    static float slowStart(float start, float end) {
        return end - Math.copySign(Math.min(6f, Math.abs(end - start) / 2f), end - start);
    }

    public boolean heldDragSync(float x1, float y1, float x2, float y2, long dragMs, long holdMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return swipeSync(x1, y1, x2, y2, Math.max(600L, dragMs));
        }
        return dragWithHold(x1, y1, x2, y2, dragMs, holdMs);
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private boolean dragWithHold(float x1, float y1, float x2, float y2, long dragMs, long holdMs) {
        if (!canDispatch()) return false;
        long dMs = Math.max(150L, Math.min(2500L, dragMs));
        long hMs = Math.max(80L, Math.min(800L, holdMs));

        Path movePath = new Path();
        movePath.moveTo(x1, y1);
        float slowX = slowStart(x1, x2), slowY = slowStart(y1, y2);
        movePath.lineTo(slowX, slowY);
        GestureDescription.StrokeDescription moveStroke =
                new GestureDescription.StrokeDescription(movePath, 0, dMs, true);
        GestureDescription moveGesture = new GestureDescription.Builder().addStroke(moveStroke).build();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        AtomicBoolean cancelled = new AtomicBoolean();
        boolean dispatched = dispatchGesture(moveGesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                if (cancelled.get() || instance != MtAccessibilityService.this) {
                    latch.countDown();
                    return;
                }
                Path holdPath = new Path();
                holdPath.moveTo(slowX, slowY);
                holdPath.lineTo(x2, y2);
                GestureDescription.StrokeDescription holdStroke =
                        moveStroke.continueStroke(holdPath, 0, hMs, false);
                GestureDescription holdGesture = new GestureDescription.Builder().addStroke(holdStroke).build();
                boolean holdDispatched = dispatchGesture(holdGesture, new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gd) {
                        ok.set(true);
                        latch.countDown();
                    }

                    @Override
                    public void onCancelled(GestureDescription gd) {
                        ok.set(false);
                        latch.countDown();
                    }
                }, null);
                if (!holdDispatched) {
                    ok.set(false);
                    latch.countDown();
                }
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                ok.set(false);
                latch.countDown();
            }
        }, null);
        if (!dispatched) return false;
        try {
            if (!latch.await(dMs + hMs + 1800L, TimeUnit.MILLISECONDS)) {
                cancelled.set(true);
                return false;
            }
        } catch (InterruptedException ie) {
            cancelled.set(true);
            Thread.currentThread().interrupt();
            return false;
        }
        return ok.get();
    }

    private boolean dispatchStrokeSync(float x1, float y1, float x2, float y2, long durationMs) {
        if (!canDispatch()) return false;
        Path path = new Path();
        path.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) {
            path.lineTo(x2, y2);
        }
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, durationMs);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                ok.set(true);
                latch.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                ok.set(false);
                latch.countDown();
            }
        }, null);
        if (!dispatched) return false;
        try {
            if (!latch.await(durationMs + 1500L, TimeUnit.MILLISECONDS)) return false;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        return ok.get();
    }

    public boolean setTextInFocusedEdit(String text) {
        if (text == null || !canDispatch()) return false;
        try {
            AccessibilityNodeInfo target = findEditableNode();
            if (target == null) return false;
            try {
                // 优先直接 ACTION_SET_TEXT（原生支持任意中文字符，最稳）
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                if (!ok && canDispatch()) {
                    // 兜底：写入剪贴板并执行 ACTION_PASTE
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("pet_name", text));
                        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                        ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                    }
                }
                if (ok && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // 尝试触发输入法完成键（部分 Cocos2dxEditBoxDialog 需要回车确认）
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                }
                return ok;
            } finally {
                target.recycle();
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private AccessibilityNodeInfo findEditableNode() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        try {
            if (!ConfigStore.GAME_PACKAGE.contentEquals(String.valueOf(root.getPackageName()))) return null;
            AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target == null) return null;
            if (target.isEditable() && target.isEnabled() && target.isVisibleToUser()
                    && ConfigStore.GAME_PACKAGE.equals(String.valueOf(target.getPackageName()))) return target;
            target.recycle();
            return null;
        } finally {
            root.recycle();
        }
    }
}
