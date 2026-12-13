package com.mt.zhuzhanhelper;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static org.junit.Assert.*;

/** 仅测试隔离包。只切换编辑页和校验无效草稿，不授权、启动悬浮窗或进入游戏。 */
@RunWith(AndroidJUnit4.class)
public class UiSmokeTest {
    private static final String[] TABS = {"助战", "日常", "工会", "宠物"};
    private static final String[] GROUPS = {"副本活动", "工会与推塔", "执行设置"};
    private static final String HERO = "mt.slot.1.hero";
    private final Map<SharedPreferences, Map<String, ?>> initial = new LinkedHashMap<>();
    private final AtomicBoolean wasWritten = new AtomicBoolean();
    private final SharedPreferences.OnSharedPreferenceChangeListener onWrite =
            (prefs, key) -> wasWritten.set(true);
    private Context target;

    @Before public void isolate() {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue("仅在 -PisolatedReplay 的独立测试包运行",
                "com.mt.zhuzhanhelper.oss.replay".equals(target.getPackageName()));
        for (String name : new String[]{"mt_zhuzhan_config", "mt_daily_config_v2", "mt_pet_secret_config_v2"}) {
            SharedPreferences prefs = target.getSharedPreferences(name, Context.MODE_PRIVATE);
            initial.put(prefs, new HashMap<>(prefs.getAll()));
            prefs.registerOnSharedPreferenceChangeListener(onWrite);
        }
    }

    @After public void checkNoWrites() {
        if (initial.isEmpty()) return;
        try {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertFalse("浏览或无效草稿触发了配置写入", wasWritten.get());
            for (SharedPreferences prefs : initial.keySet()) {
                assertTrue("原有配置发生变化", prefs.getAll().equals(initial.get(prefs)));
            }
        } finally {
            for (SharedPreferences prefs : initial.keySet()) {
                prefs.unregisterOnSharedPreferenceChangeListener(onWrite);
            }
        }
    }

    @Test public void launcherBrandIconAndPortrait() throws Exception {
        PackageManager pm = target.getPackageManager();
        ApplicationInfo app = target.getApplicationInfo();
        ActivityInfo main = pm.getActivityInfo(new ComponentName(target, MainActivity.class), 0);
        assertEquals("MT助手·开源版", app.loadLabel(pm).toString());
        assertEquals("MT助手·开源版", main.loadLabel(pm).toString());
        assertEquals("MT助手·开源版", pm.getServiceInfo(new ComponentName(target, MtAccessibilityService.class), 0)
                .loadLabel(pm).toString());
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, main.screenOrientation);
        assertTrue("缺少桌面图标", app.icon != 0);
        assertEquals(app.icon, main.getIconResource());
        Drawable icon = pm.getApplicationIcon(app);
        assertNotNull(icon);
        assertTrue("图标尺寸无效", icon.getIntrinsicWidth() > 0 && icon.getIntrinsicHeight() > 0);
        if (Build.VERSION.SDK_INT >= 26) {
            assertTrue("Android 8 及以上应使用自适应图标", icon instanceof AdaptiveIconDrawable);
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
            assertNotNull("缺少图标前景", adaptive.getForeground());
            assertNotNull("缺少图标背景", adaptive.getBackground());
            if (Build.VERSION.SDK_INT >= 33) assertNotNull("缺少单色图标", adaptive.getMonochrome());
        }
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            rendered(screen);
            screen.onActivity(activity -> {
                assertEquals(Configuration.ORIENTATION_PORTRAIT,
                        activity.getResources().getConfiguration().orientation);
                assertNotNull("主界面缺少应用名", label(root(activity), "MT助手"));
                chrome(activity);
            });
        }
    }

    @Test public void modeAndDailyNavigationKeepDraft() throws Exception {
        String saved = ConfigStore.loadTargets(target).get(0).hero;
        String draft = "界面草稿".equals(saved) ? "切页草稿" : "界面草稿";
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            rendered(screen);
            tab(screen, 0);
            screen.onActivity(activity -> {
                EditText hero = hero(activity);
                assertTrue("一号英雄没有载入已保存值", saved.contentEquals(hero.getText()));
                hero.setText(draft);
            });
            tab(screen, 1);
            for (int index = 0; index < GROUPS.length; index++) dailyGroup(screen, index);
            tab(screen, 2);
            screen.onActivity(a -> assertContent(tagged(a, "mt.panel.2"), "工会能量", "33-4"));
            tab(screen, 3);
            screen.onActivity(a -> assertContent(tagged(a, "mt.panel.3"), "召唤券", "鹰眼术"));
            tab(screen, 0);
            screen.onActivity(a -> assertTrue("切页后草稿丢失", draft.contentEquals(hero(a).getText())));
        }
    }

    @Test public void allBannersShowCompleteTitlesAndSummaries() throws Exception {
        String[] titles = {"场外助战", "每日日常", "工会能量", "秘境宠物"};
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            rendered(screen);
            for (int i = 0; i < titles.length; i++) {
                int page = i;
                tab(screen, page);
                screen.onActivity(a -> {
                    View banner = tagged(a, "mt.panel." + page).findViewWithTag("mt.banner");
                    assertNotNull("缺少横幅 " + titles[page], banner);
                    assertTrue("缺少本地海报", banner.getBackground() instanceof MtBannerDrawable);
                    Rect bounds = fullyVisible(banner);
                    assertTrue("导航遮挡横幅", fullyVisible(tagged(a, "mt.tab." + page)).bottom <= bounds.top);
                    assertTrue("操作区遮挡横幅", bounds.bottom <= fullyVisible(tagged(a, "mt.launch")).top);
                    TextView title = bannerText(banner, "mt.banner.title");
                    TextView summary = bannerText(banner, "mt.banner.summary");
                    assertEquals(titles[page], title.getText().toString());
                    if (page == DailyConfig.MODE_GUILD_ENERGY) {
                        assertEquals("按游戏余次核算", summary.getText().toString());
                        assertContent(tagged(a, "mt.panel.2"), "实际次数以游戏余次变化为准");
                    }
                    assertFalse("横幅文字重叠", Rect.intersects(fullyVisible(title), fullyVisible(summary)));
                });
            }
        }
    }

    @Test public void bannerCountsFollowUnsavedSelections() throws Exception {
        String[] options = {"1 号位", "精英副本扫荡"};
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            for (int i = 0; i < options.length; i++) {
                int page = i;
                tab(screen, page);
                screen.onActivity(a -> {
                    View panel = tagged(a, "mt.panel." + page);
                    assertNotNull(options[page], label(panel, options[page]));
                });
                AtomicBoolean checked = new AtomicBoolean();
                String[] initial = new String[1];
                for (int tap = 0; tap < 2; tap++) {
                    boolean restore = tap == 1;
                    screen.onActivity(a -> {
                        View panel = tagged(a, "mt.panel." + page);
                        CheckBox option = (CheckBox) label(panel, options[page]);
                        TextView summary = panel.findViewWithTag("mt.banner.summary");
                        if (!restore) {
                            checked.set(option.isChecked());
                            initial[0] = summary.getText().toString();
                        }
                        tapCheckbox(option);
                    });
                    rendered(screen);
                    screen.onActivity(a -> {
                        View panel = tagged(a, "mt.panel." + page);
                        CheckBox option = (CheckBox) label(panel, options[page]);
                        TextView summary = bannerText(panel, "mt.banner.summary");
                        assertEquals("勾选状态不符", restore, checked.get() == option.isChecked());
                        assertEquals("计数未随勾选更新", restore, initial[0].contentEquals(summary.getText()));
                    });
                }
            }
        }
    }

    // CompoundButton can toggle without an OnClickListener. Check touch handling and state.
    private static void tapCheckbox(View view) {
        fullyVisible(view);
        assertTrue("复选框不可操作", view instanceof CheckBox && view.isEnabled() && view.isClickable());
        CheckBox box = (CheckBox) view;
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent touch = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                    box.getWidth() / 2f, box.getHeight() / 2f, 0);
            try {
                assertTrue("未处理触摸事件", box.dispatchTouchEvent(touch));
            } finally {
                touch.recycle();
            }
        }
    }

    private static TextView bannerText(View banner, String tag) {
        View field = banner.findViewWithTag(tag);
        assertTrue("横幅缺少文字控件 " + tag, field instanceof TextView);
        TextView text = (TextView) field;
        assertTrue("横幅文字透明 " + tag, banner.getAlpha() > 0 && text.getAlpha() > 0
                && Color.alpha(text.getCurrentTextColor()) > 0);
        assertFalse("横幅文字为空 " + tag, text.getText().toString().trim().isEmpty());
        Layout layout = text.getLayout();
        assertNotNull("横幅文字尚未排版 " + tag, layout);
        assertTrue("横幅文字未完整排版 " + tag, layout.getLineCount() > 0
                && layout.getLineEnd(layout.getLineCount() - 1) == text.length());
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        int height = text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom();
        assertTrue("横幅文字高度不足 " + tag, layout.getHeight() <= height);
        for (int i = 0; i < layout.getLineCount(); i++) {
            assertEquals("横幅文字被省略 " + tag, 0, layout.getEllipsisCount(i));
            assertTrue("横幅文字超宽 " + tag, layout.getLineMax(i) <= width + 1);
        }
        return text;
    }

    @Test public void longListKeepsActionsAndTabsOnScreen() throws Exception {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            rendered(screen);
            tab(screen, 1);
            dailyGroup(screen, 0);
            screen.onActivity(activity -> {
                ScrollView scroll = listScroll(activity);
                scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
            });
            rendered(screen);
            screen.onActivity(activity -> {
                ScrollView scroll = listScroll(activity);
                assertTrue("长列表未滚动", scroll.getScrollY() > 0);
                assertFalse("未到达列表末端", scroll.canScrollVertically(1));
                chrome(activity);
                Rect viewport = fullyVisible(scroll);
                assertTrue("列表末端被操作区遮挡", viewport.bottom <= fullyVisible(tagged(activity, "mt.save")).top
                        && viewport.bottom <= fullyVisible(tagged(activity, "mt.launch")).top);
            });
        }
    }

    @Test public void invalidHeroReturnsToFieldWithoutSaving() throws Exception {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            rendered(screen);
            tab(screen, 0);
            screen.onActivity(a -> hero(a).setText(""));
            tab(screen, 3);
            screen.onActivity(a -> {
                EditText field = (EditText) tagged(a, HERO);
                assertEquals("必须保持空值才能测试无效保存", 0, field.length());
                click(tagged(a, "mt.save"));
            });
            rendered(screen);
            screen.onActivity(a -> {
                exclusive(a, "mt.panel.", TABS.length, 0);
                EditText hero = hero(a);
                assertNotNull("一号英雄没有校验提示", hero.getError());
                fullyVisible(hero);
            });
        }
    }

    private static void tab(ActivityScenario<MainActivity> screen, int index) throws Exception {
        screen.onActivity(a -> click(tagged(a, "mt.tab." + index)));
        rendered(screen);
        screen.onActivity(a -> {
            chrome(a);
            exclusive(a, "mt.panel.", TABS.length, index);
            for (int i = 0; i < TABS.length; i++) {
                assertEquals("选中状态错误 " + TABS[i], index == i, tagged(a, "mt.tab." + i).isSelected());
            }
            if (index != 0) {
                View field = root(a).findViewWithTag(HERO);
                assertTrue("其他模式仍显示助战输入框", field == null || !field.isShown());
            }
        });
    }

    private static void dailyGroup(ActivityScenario<MainActivity> screen, int index) throws Exception {
        screen.onActivity(a -> {
            View daily = tagged(a, "mt.panel.1");
            View button = label(daily, GROUPS[index]);
            assertNotNull("缺少日常分组 " + GROUPS[index], button);
            // 图文按钮可能把点击监听设在文字的父布局上。
            while (!button.isClickable() && button != daily && button.getParent() instanceof View) {
                button = (View) button.getParent();
            }
            assertNotSame("日常分组不可点击", daily, button);
            click(button);
        });
        rendered(screen);
        screen.onActivity(a -> {
            chrome(a);
            exclusive(a, "mt.daily.", GROUPS.length, index);
            View panel = tagged(a, "mt.daily." + index);
            if (index == 0) assertContent(panel, "精英副本", "召唤之门", "十字军试炼");
            if (index == 1) assertContent(panel, "黑石塔", "青龙塔", "火焰之心");
            if (index == 2) assertContent(panel, "体力药水", "购买体力", "自动购买");
        });
    }

    private static void chrome(MainActivity a) {
        Rect previous = null;
        for (int i = 0; i < TABS.length; i++) {
            View tab = tagged(a, "mt.tab." + i);
            assertNotNull("导航文字不符 " + TABS[i], label(tab, TABS[i]));
            Rect rect = fullyVisible(tab);
            if (previous != null) assertFalse("导航重叠", Rect.intersects(rect, previous));
            previous = rect;
        }
        View save = tagged(a, "mt.save"), launch = tagged(a, "mt.launch");
        assertTrue("缺少保存或启动入口", save.isClickable() && launch.isClickable());
        assertFalse("保存与启动操作重叠", Rect.intersects(fullyVisible(save), fullyVisible(launch)));
    }

    private static void exclusive(MainActivity a, String prefix, int count, int active) {
        for (int i = 0; i < count; i++) {
            View panel = root(a).findViewWithTag(prefix + i);
            assertEquals("页面显示不正确 " + prefix + i, i == active, panel != null && panel.isShown());
            if (i == active) assertTrue("活动页没有内容", panel.getWidth() > 0 && panel.getHeight() > 0);
        }
    }

    private static ScrollView listScroll(MainActivity a) {
        ViewParent p = tagged(a, "mt.daily.0").getParent();
        while (p != null && !(p instanceof ScrollView)) p = p.getParent();
        assertNotNull("副本活动没有可滚动的容器", p);
        return (ScrollView) p;
    }

    private static EditText hero(MainActivity a) {
        View field = tagged(a, HERO);
        assertTrue("一号英雄不可编辑", field instanceof EditText && field.isShown());
        return (EditText) field;
    }

    private static void click(View control) {
        fullyVisible(control);
        assertTrue("控件不可点击 " + control.getTag(), control.isEnabled() && control.performClick());
    }

    private static Rect fullyVisible(View view) {
        Rect rect = new Rect();
        assertTrue("控件未显示 " + view.getTag(), view.isShown() && view.getGlobalVisibleRect(rect));
        assertEquals("控件左右被裁剪 " + view.getTag(), view.getWidth(), rect.width());
        assertEquals("控件上下被裁剪 " + view.getTag(), view.getHeight(), rect.height());
        return rect;
    }

    private static View root(MainActivity a) {
        return a.findViewById(android.R.id.content);
    }

    private static View tagged(MainActivity a, String tag) {
        View view = root(a).findViewWithTag(tag);
        assertNotNull("缺少控件 " + tag, view);
        return view;
    }

    private static View label(View view, String name) {
        return findText(view, name::equals);
    }

    private static void assertContent(View panel, String... expected) {
        assertNotNull("未显示预期内容 " + expected[0], findText(panel, text -> {
            for (String word : expected) if (text.contains(word)) return true;
            return false;
        }));
    }

    private static View findText(View view, Predicate<String> match) {
        if (!view.isShown()) return null;
        if (view instanceof TextView && match.test(((TextView) view).getText().toString())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = findText(group.getChildAt(i), match);
                if (result != null) return result;
            }
        }
        return null;
    }

    // 等待下一帧布局和视图队列完成，避免用固定时长猜测渲染速度。
    private static void rendered(ActivityScenario<MainActivity> screen) throws InterruptedException {
        CountDownLatch frame = new CountDownLatch(1);
        screen.onActivity(a -> {
            View content = root(a);
            content.postOnAnimation(() -> content.post(frame::countDown));
        });
        assertTrue("界面未完成绘制", frame.await(5, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
}
