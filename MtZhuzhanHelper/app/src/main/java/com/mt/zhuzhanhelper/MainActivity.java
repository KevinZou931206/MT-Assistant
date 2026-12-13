package com.mt.zhuzhanhelper;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends MtScreen {
    private static final int REQ_OVERLAY = 1001;

    private static class RowViews {
        int slot;
        CheckBox enabled;
        boolean savedEnabled;
        EditText hero;
        Spinner attr;
        EditText minVal;
        TextView hint;
        ProgressBar progress;
        String lastAttr;
    }

    private final List<RowViews> rows = new ArrayList<>();
    private final Map<String, CheckBox> dailyCbs = new LinkedHashMap<>();
    private final Map<String, Spinner> dailyLevelSpinners = new LinkedHashMap<>();
    private final Map<String, CheckBox> guildRaidCbs = new LinkedHashMap<>();

    private EditText etMinMedals;
    private EditText etMaxRolls;
    private CheckBox cbSkipDoneToday;
    private CheckBox cbAllowPotion;
    private CheckBox cbAutoBuyStamina;
    private CheckBox cbAutoBuyStaminaEnergy;
    private CheckBox cbAutoSpeed4;
    private CheckBox cbSkipFriend;
    private EditText etCrusadeResets;
    private TextView tvStatus;
    private TextView tvDailyCount;
    private TextView tvDailyRecords;

    private Spinner spPetAction;
    private Spinner spPetChestSeries;
    private Spinner spPetChestPet;
    private EditText etPetMaxLoops;
    private EditText etPetMinTickets;
    private EditText etPetMinDualDef;
    private EditText etPetDualDefSubs;
    private CheckBox cbPetEagleFirst;
    private CheckBox cbPetKeepDualDef;
    private CheckBox cbPetDualDefReqDr;
    private CheckBox cbPetKeepFourDmg;
    private CheckBox cbPetReqMaxMainDmg;
    private CheckBox cbPetReqHitForFourDmg;
    private CheckBox cbPetKeepMaxSingleDef;
    private CheckBox cbPetKeepFourSurvive;
    private CheckBox cbPetAutoRename;
    private CheckBox cbPetAutoProtect;
    private CheckBox cbPetAutoSell;

    private static WeakReference<MainActivity> current = new WeakReference<>(null);
    private int savedMode;
    private int activeMode = DailyConfig.MODE_ZHUZHAN;
    private int activeDailySubTab = 0; // 0=副本活动, 1=公会与推塔, 2=执行设置

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = new WeakReference<>(this);
        buildUi();
        checkEnvironmentAsync();
    }

    private final Button[] tabs = new Button[4];
    private final Button[] groups = new Button[3];
    private final LinearLayout[] panels = new LinearLayout[4];
    private final LinearLayout[] dailyGroups = new LinearLayout[3];
    private final int[] navIcons = {R.drawable.ic_assist, R.drawable.ic_daily, R.drawable.ic_guild, R.drawable.ic_pet};
    private ScrollView scroll;
    private TextView slotCount;
    private final List<Button> presetButtons = new ArrayList<>();

    private void buildUi() {
        savedMode = activeMode = DailyConfig.loadActiveMode(this);
        LinearLayout root = column();
        root.setBackgroundColor(CANVAS);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        LinearLayout top = column();
        top.setBackground(gradient(0xFF633721, 0xFF382019, 0, 0));
        top.setElevation(dp(2));
        root.addView(top);
        LinearLayout title = line();
        title.setPadding(dp(16), dp(6), dp(6), dp(3));
        top.addView(title);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_mt_badge);
        title.addView(mark, size(34, 34));
        TextView name = label(getString(R.string.app_name), 21, GOLD, true);
        name.setShadowLayer(dp(2), 0, dp(1), 0xD9220C04);
        title.addView(name, cell(1, 9));
        tvStatus = action("检查权限", SECONDARY, INPUT, 12, 34);
        tvStatus.setTag("mt.permissions");
        tvStatus.setPadding(dp(11), dp(5), dp(7), dp(5));
        tvStatus.setCompoundDrawablePadding(dp(5));
        tvStatus.setOnClickListener(v -> showPermissions());
        title.addView(tvStatus, size(WRAP, WRAP));
        ImageButton settings = new ImageButton(this);
        settings.setImageDrawable(icon(R.drawable.ic_settings, GOLD, 21));
        settings.setBackground(touch(0, 12));
        settings.setContentDescription("更多操作");
        settings.setOnClickListener(v -> showActions());
        title.addView(settings, size(44, 44));

        LinearLayout bar = line();
        bar.setPadding(dp(12), dp(2), dp(12), dp(8));
        top.addView(bar);
        String[] labels = {"助战", "日常", "工会", "宠物"};
        for (int i = 0; i < tabs.length; i++) {
            int mode = i;
            Button b = tabs[i] = action(labels[i], GOLD, 0, 15, 46);
            b.setTag("mt.tab." + i);
            b.setCompoundDrawablePadding(dp(5));
            b.setOnClickListener(v -> switchModeTab(mode));
            // Wrap each icon-label pair so it stays centered at every screen width.
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setOnClickListener(v -> switchModeTab(mode));
            item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(b, size(WRAP, WRAP));
            bar.addView(item, cell(1, i == 0 ? 0 : 4));
        }

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusableInTouchMode(false);
        LinearLayout content = column();
        int inset = Math.max(14, (getResources().getConfiguration().screenWidthDp - 560) / 2);
        content.setPadding(dp(inset), dp(12), dp(inset), dp(22));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        for (int i = 0; i < panels.length; i++) {
            panels[i] = column();
            panels[i].setTag("mt.panel." + i);
            content.addView(panels[i]);
        }
        buildZhuzhanPanel();
        buildDailyPanel();
        buildEnergyPanel();
        buildPetPanel();

        LinearLayout dock = line();
        dock.setBackground(gradient(0xFF684028, 0xFF361C14, 0, 0));
        dock.setElevation(dp(9));
        dock.setPadding(dp(inset), dp(10), dp(inset), dp(10));
        Button save = action("保存配置", ACCENT, SOFT, 15, 48);
        save.setTag("mt.save");
        save.setBackground(framed(false));
        save.setTextColor(INK);
        emphasize(save);
        save.setOnClickListener(v -> {
            if (saveAllConfig()) Toast.makeText(getApplicationContext(), "全部配置已保存", Toast.LENGTH_SHORT).show();
        });
        dock.addView(save, cell(1, 0));
        Button launch = action("开启悬浮窗并进游戏", PAPER, BRAND, 15, 48);
        launch.setTag("mt.launch");
        launch.setBackground(framed(true));
        launch.setShadowLayer(dp(1), 0, dp(1), 0xAA510D08);
        emphasize(launch);
        launch.setOnClickListener(v -> startOverlayAndGame(true));
        dock.addView(launch, cell(1.85f, 10));
        root.addView(dock);
        setContentView(root);
        switchModeTab(activeMode);
    }

    private void switchModeTab(int mode) {
        activeMode = mode;
        for (int i = 0; i < panels.length; i++) {
            boolean selected = mode == i;
            panels[i].setVisibility(selected ? View.VISIBLE : View.GONE);
            Button b = tabs[i];
            b.setSelected(selected);
            b.getPaint().setFakeBoldText(selected);
            b.setTextColor(selected ? PAPER : GOLD);
            b.setCompoundDrawablesRelative(icon(navIcons[i], selected ? PAPER : GOLD, 19), null, null, null);
            ((LinearLayout) b.getParent()).setBackground(selected ? framed(true)
                    : gradient(0xFF68412B, 0xFF4A2B1F, 9, 0xFF986539));
        }
        scroll.scrollTo(0, 0);
        hideKeyboard();
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view instanceof EditText) {
            view.clearFocus();
            InputMethodManager ime = getSystemService(InputMethodManager.class);
            if (ime != null) ime.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private TextView banner(int mode, String title, String summary) {
        LinearLayout artwork = line();
        artwork.setTag("mt.banner");
        artwork.setBackground(new MtBannerDrawable(getResources(), mode));
        artwork.setMinimumHeight(dp(96));
        LinearLayout captions = column();
        captions.setPadding(dp(17), dp(12), dp(2), dp(12));
        TextView heading = label(title, 23, 0xFFFFE599, true);
        heading.setTag("mt.banner.title");
        heading.setShadowLayer(dp(2), 0, dp(2), 0xBB47130D);
        captions.addView(heading);
        TextView line = label(summary, 13, PAPER, false);
        line.setTag("mt.banner.summary");
        line.setShadowLayer(dp(2), 0, dp(1), 0xFF4A1B11);
        captions.addView(line, full(6));
        artwork.addView(captions, cell(1.1f, 0));
        artwork.addView(new android.widget.Space(this), cell(1, 0));
        panels[mode].addView(artwork, full(0));
        return line;
    }

    private void showActions() {
        new AlertDialog.Builder(this).setTitle("更多操作")
                .setItems(new String[]{"仅开启悬浮窗", "关闭悬浮窗", "权限与后台运行", "恢复默认配置"}, (dialog, which) -> {
                    if (which == 0) startOverlayAndGame(false);
                    if (which == 1) {
                        stopService(new Intent(this, FloatingOverlayService.class));
                        tvStatus.postDelayed(this::checkEnvironmentAsync, 300);
                        Toast.makeText(getApplicationContext(), "悬浮窗已关闭", Toast.LENGTH_SHORT).show();
                    }
                    if (which == 2) showPermissions();
                    if (which == 3) confirmReset();
                }).setNegativeButton("取消", null).show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("恢复全部默认配置？")
                .setMessage("将覆盖四个模式的目标与执行设置，保留今日记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复默认", (dialog, which) -> resetDefaults()).show();
    }

    private void resetDefaults() {
        ConfigStore.saveTargets(this, ConfigStore.getDefaultTargets());
        ConfigStore.saveMinMedals(this, 50);
        ConfigStore.saveMaxRollsPerSlot(this, 0);
        Map<String, Boolean> defDaily = new LinkedHashMap<>();
        Map<String, String> defLevels = new LinkedHashMap<>();
        for (DailyConfig.DailyTaskDef d : DailyConfig.ALL_TASKS) {
            defDaily.put(d.id, d.defaultEnabled);
            if (!d.levels.isEmpty()) defLevels.put(d.id, d.levels.get(0));
        }
        DailyConfig.saveTaskFlags(this, defDaily);
        DailyConfig.saveSelectedLevels(this, defLevels);
        Map<String, Boolean> defGd = new LinkedHashMap<>();
        for (int i = 0; i < DailyConfig.GUILD_DUNGEONS.size(); i++) {
            defGd.put(DailyConfig.GUILD_DUNGEONS.get(i), i < 3);
        }
        DailyConfig.saveGuildDungeonFlags(this, defGd);
        DailyConfig.saveSkipDoneToday(this, true);
        DailyConfig.saveAllowPotion(this, false);
        DailyConfig.saveAutoBuyStamina(this, false);
        DailyConfig.saveAutoSpeed4(this, true);
        DailyConfig.saveSkipFriend(this, true);
        DailyConfig.saveCrusadeResets(this, 0);
        PetConfig.save(this, new PetConfig());
        buildUi();
        checkEnvironmentAsync();
        FloatingOverlayService.refreshIfIdle();
        Toast.makeText(getApplicationContext(), "已恢复默认配置", Toast.LENGTH_SHORT).show();
    }

    private boolean[] connectionState() {
        return new boolean[]{Settings.canDrawOverlays(this), MtAccessibilityService.isServiceConnected(),
                ScreenCaptureManager.getInstance().isReady()};
    }

    private void checkEnvironmentAsync() {
        int n = 0;
        for (boolean ready : connectionState()) if (ready) n++;
        int color = n == 3 ? POSITIVE : 0xFF703010;
        tvStatus.setText(n == 3 ? "权限就绪" : "权限 " + n + "/3");
        tvStatus.setBackground(touch(n == 3 ? 0xFFE1F7F0 : 0xFFFFE3A2, 20));
        tvStatus.setTextColor(color);
        GradientDrawable dot = surface(n == 3 ? 0xFF12A685 : 0xFFD86A13, 4, 0);
        dot.setBounds(0, 0, dp(7), dp(7));
        tvStatus.setCompoundDrawablesRelative(dot, null, icon(R.drawable.ic_next, color, 13), null);
    }

    private void showPermissions() {
        boolean[] ready = connectionState();
        boolean pending = !ready[1] && MtAccessibilityService.isEnabledInSettings(this);
        String[] titles = {"悬浮窗", "无障碍服务", "屏幕录制", "后台运行与耗电管理"};
        String[] states = {ready[0] ? "已授权" : "去授权", ready[1] ? "已连接" : pending ? "未连接" : "去开启",
                ready[2] ? "识别中" : "去授权", "查看"};
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        LinearLayout body = column();
        body.setPadding(dp(22), dp(4), dp(22), 0);
        note(body, "免 ROOT 模式需前三项就绪。屏幕录制用于识别游戏画面，关闭悬浮窗会结束录制。");
        if (pending) note(body, "无障碍已开启但未连接，请在系统设置中重新连接 MT助手·开源版。");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("权限与后台运行")
                .setNegativeButton("完成", null).create();
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            LinearLayout row = line();
            row.setMinimumHeight(dp(52));
            row.setBackground(touch(0, 8));
            row.addView(label(titles[i], 15, INK, true), cell(1, 0));
            int tint = i < 3 && ready[i] ? POSITIVE : ACCENT;
            TextView status = label(states[i], 14, tint, false);
            status.setCompoundDrawablesRelative(null, null, icon(R.drawable.ic_next, tint, 16), null);
            row.addView(status);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                openPermission(index);
            });
            body.addView(row);
            divider(body, 0);
        }
        note(body, "MT助手  " + getVersion() + "     ·     " + dm.widthPixels + " × " + dm.heightPixels);
        ScrollView holder = new ScrollView(this);
        holder.addView(body);
        dialog.setView(holder);
        dialog.show();
    }

    private String getVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    private void openPermission(int index) {
        try {
            if (index == 0) {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
            } else if (index == 1) {
                Toast.makeText(getApplicationContext(), "请在系统无障碍服务中选择「MT助手·开源版」", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } else if (index == 2) {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(getApplicationContext(), "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                    openPermission(0);
                } else if (ScreenCaptureManager.getInstance().isReady()) {
                    Toast.makeText(getApplicationContext(), "屏幕识别已开启", Toast.LENGTH_SHORT).show();
                } else {
                    Intent cap = new Intent(this, ScreenCaptureRequestActivity.class);
                    cap.putExtra(ScreenCaptureRequestActivity.EXTRA_AUTO_START_MODE, 0);
                    startActivity(cap);
                }
            } else openBatteryOptimizationSettings();
        } catch (RuntimeException failure) {
            Toast.makeText(getApplicationContext(), "无法打开授权页面，请在系统设置中查看 MT助手·开源版", Toast.LENGTH_LONG).show();
        }
    }

    private void buildZhuzhanPanel() {
        LinearLayout panel = panels[0];
        slotCount = banner(DailyConfig.MODE_ZHUZHAN, "场外助战", "");
        LinearLayout card = card(panel);
        LinearLayout header = heading(card, "目标槽位", R.drawable.ic_grid);
        Button ref = link("属性上限", v -> showLimits());
        ref.setCompoundDrawablesRelative(null, null, icon(R.drawable.ic_info, ACCENT, 15), null);
        ref.setCompoundDrawablePadding(dp(5));
        header.addView(ref);
        card.addView(label("批量设置已选槽位的目标值", 12, SECONDARY, false));
        LinearLayout presets = line();
        card.addView(presets, full(9));
        presetButtons.clear();
        rows.clear();
        for (int pct : new int[]{85, 90, 95, 98, 99, 100}) {
            Button preset = action(pct == 100 ? "满值" : pct + "%", ACCENT, SOFT, 13, 36);
            preset.setPadding(dp(2), dp(5), dp(2), dp(5));
            preset.setOnClickListener(v -> applyZhuzhanPercentPreset(pct));
            presetButtons.add(preset);
            presets.addView(preset, cell(1, pct == 85 ? 0 : 4));
        }
        for (ConfigStore.SlotTarget t : ConfigStore.loadTargets(this)) {
            divider(card, 8);
            card.addView(createSlotRow(t));
        }
        updateSlotCount();
        LinearLayout limits = card(panel);
        heading(limits, "重置限制", R.drawable.ic_settings);
        LinearLayout fields = line();
        limits.addView(fields, full(9));
        etMinMedals = numberField(fields, "至少保留勋章", ConfigStore.loadMinMedals(this), 0);
        etMaxRolls = numberField(fields, "单槽次数上限 · 0 不限", ConfigStore.loadMaxRollsPerSlot(this), 10);
        note(limits, "每次重置消耗 5 枚勋章和 1 万金币。扣费后，勋章余额不能低于保留量。");
    }

    private void showLimits() {
        Map<Integer, List<String>> values = new LinkedHashMap<>();
        for (String attr : ConfigStore.ALL_ATTRS) {
            values.computeIfAbsent(ConfigStore.getAttrMaxValue(attr), k -> new ArrayList<>()).add(attr);
        }
        StringBuilder msg = new StringBuilder("目标值取游戏第二行「+」后的数字。");
        for (Map.Entry<Integer, List<String>> limit : values.entrySet()) {
            msg.append("\n\n").append(limit.getKey()).append("    ").append(android.text.TextUtils.join("、", limit.getValue()));
        }
        new AlertDialog.Builder(this).setTitle("属性上限").setMessage(msg)
                .setPositiveButton("知道了", null).show();
    }

    private void updateSlotCount() {
        int n = 0;
        for (RowViews rv : rows) if (rv.enabled.isChecked()) n++;
        slotCount.setText(getString(R.string.selected_slots, n, rows.size()));
        for (Button b : presetButtons) {
            b.setEnabled(n > 0);
            b.setAlpha(n > 0 ? 1f : .5f);
        }
    }

    private View createSlotRow(ConfigStore.SlotTarget t) {
        LinearLayout container = column();
        RowViews rv = new RowViews();
        rv.slot = t.slot;
        rv.savedEnabled = t.enabled;
        LinearLayout head = line();
        container.addView(head);
        rv.enabled = option(t.slot + " 号位", t.enabled);
        rv.enabled.setMinHeight(dp(38));
        emphasize(rv.enabled);
        rv.enabled.setOnCheckedChangeListener((c, checked) -> updateSlotCount());
        head.addView(rv.enabled, cell(1, 0));
        for (int pct : new int[]{90, 95, 100}) {
            Button b = action(pct == 100 ? "满值" : pct + "%", ACCENT, 0, 12, 36);
            b.setContentDescription(t.slot + " 号位设为 " + pct + "%");
            b.setOnClickListener(v -> {
                int val = ConfigStore.calcValueByPercent(String.valueOf(rv.attr.getSelectedItem()), pct);
                if (val > 0) rv.minVal.setText(String.valueOf(val));
            });
            head.addView(b, size(44, WRAP));
        }
        LinearLayout fields = line();
        container.addView(fields, full(3));
        rv.hero = field(t.hero, t.slot + " 号英雄", false);
        rv.hero.setTag("mt.slot." + t.slot + ".hero");
        fields.addView(rv.hero, cell(1.08f, 0));
        rv.lastAttr = ConfigStore.normalizeStoredAttr(t.attr);
        Spinner sp = rv.attr = select(Arrays.asList(ConfigStore.ALL_ATTRS), rv.lastAttr, t.slot + " 号属性");
        fields.addView(rv.attr, cell(1.14f, 7));
        EditText etVal = rv.minVal = field(String.valueOf(t.minValue), t.slot + " 号目标", true);
        fields.addView(rv.minVal, cell(.78f, 7));
        LinearLayout status = line();
        container.addView(status, full(7));
        rv.hint = label("", 12, SECONDARY, false);
        status.addView(rv.hint);
        rv.progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        rv.progress.setMax(1000);
        rv.progress.setProgressTintList(ColorStateList.valueOf(BRAND));
        rv.progress.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        rv.progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        status.addView(rv.progress, cell(1, 12));

        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String newAttr = String.valueOf(parent.getItemAtPosition(position));
                int newMax = ConfigStore.getAttrMaxValue(newAttr);
                if (rv.lastAttr != null && !rv.lastAttr.equals(newAttr) && newMax > 0) {
                    int oldVal = 0;
                    try { oldVal = Integer.parseInt(rv.minVal.getText().toString().trim()); } catch (Exception ignored) {}
                    if (oldVal > newMax) {
                        int oldMax = ConfigStore.getAttrMaxValue(rv.lastAttr);
                        int pct = (oldMax > 0) ? Math.min(100, Math.max(80, (int) Math.round(oldVal * 100.0 / oldMax))) : 95;
                        rv.minVal.setText(String.valueOf(ConfigStore.calcValueByPercent(newAttr, pct)));
                    }
                }
                rv.lastAttr = newAttr;
                updateSlotHint(rv);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        etVal.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updateSlotHint(rv); }
        });

        updateSlotHint(rv);
        rows.add(rv);
        return container;
    }

    private void updateSlotHint(RowViews rv) {
        int max = ConfigStore.getAttrMaxValue(String.valueOf(rv.attr.getSelectedItem()));
        int cur = ConfigStore.parseNumber(rv.minVal.getText().toString(), 1, Integer.MAX_VALUE);
        boolean valid = cur > 0 && cur <= max;
        double pct = valid ? cur * 100.0 / max : 0;
        rv.hint.setText(valid ? String.format(Locale.US, "上限 %d    ·    %.1f%%", max, pct)
                : "目标值须在 1 至 " + max + " 之间");
        rv.hint.setTextColor(valid ? SECONDARY : DANGER);
        rv.progress.setProgress((int) Math.round(pct * 10));
    }

    private void buildDailyPanel() {
        LinearLayout panel = panels[1];
        tvDailyCount = banner(DailyConfig.MODE_DAILY, "每日日常", "");
        dailyCbs.clear();
        dailyLevelSpinners.clear();
        guildRaidCbs.clear();
        LinearLayout segmented = line();
        segmented.setPadding(dp(4), dp(4), dp(4), dp(4));
        segmented.setBackground(surface(0xFF573322, 11, 0xFF9E683A));
        panel.addView(segmented, full(12));
        String[] names = {"副本活动", "工会与推塔", "执行设置"};
        for (int i = 0; i < names.length; i++) {
            int idx = i;
            Button b = groups[i] = action(names[i], SECONDARY, 0, 13, 38);
            b.setOnClickListener(v -> switchDailySubTab(idx));
            segmented.addView(b, cell(i == 1 ? 1.18f : 1, 0));
            dailyGroups[i] = card(panel);
            dailyGroups[i].setTag("mt.daily." + i);
        }
        Map<String, Boolean> flags = DailyConfig.loadTaskFlags(this);
        Map<String, String> levels = DailyConfig.loadSelectedLevels(this);
        for (int i = 0; i < 2; i++) {
            LinearLayout page = dailyGroups[i];
            LinearLayout title = heading(page, i == 0 ? "活动清单" : "工会与推塔", R.drawable.ic_daily);
            selectionLinks(title, dailyCbs, "全部日常");
            for (DailyConfig.DailyTaskDef d : DailyConfig.ALL_TASKS) {
                if (DailyConfig.GROUP_DUNGEON.equals(d.group) != (i == 0)) continue;
                divider(page, 3);
                LinearLayout row = line();
                CheckBox check = option(d.title, Boolean.TRUE.equals(flags.get(d.id)));
                check.setOnCheckedChangeListener((v, enabled) -> updateDailyCountLabel());
                dailyCbs.put(d.id, check);
                row.addView(check, cell(1, 0));
                if (!d.levels.isEmpty()) {
                    Spinner level = select(d.levels, levels.get(d.id), d.title + "关卡");
                    dailyLevelSpinners.put(d.id, level);
                    row.addView(level, cell(.96f, 4));
                }
                page.addView(row);
            }
        }
        LinearLayout guild = dailyGroups[1];
        divider(guild, 8);
        selectionLinks(heading(guild, "团队副本", R.drawable.ic_guild), guildRaidCbs, "团队副本");
        Map<String, Boolean> gdFlags = DailyConfig.loadGuildDungeonFlags(this);
        LinearLayout pair = null;
        for (String raid : DailyConfig.GUILD_DUNGEONS) {
            if (guildRaidCbs.size() % 2 == 0) {
                pair = line();
                guild.addView(pair);
            }
            CheckBox check = option(raid.replace("公会奖励副本(", "奖励副本（").replace(")", "）"),
                    Boolean.TRUE.equals(gdFlags.get(raid)));
            guildRaidCbs.put(raid, check);
            pair.addView(check, cell(1, 0));
        }
        LinearLayout page = dailyGroups[2];
        heading(page, "运行选项", R.drawable.ic_settings);
        page.addView(cbSkipDoneToday = option("跳过今天已完成的任务（凌晨 4 点重置）", DailyConfig.loadSkipDoneToday(this)));
        page.addView(cbAllowPotion = option("扫荡时允许使用体力药水", DailyConfig.loadAllowPotion(this)));
        page.addView(cbAutoBuyStamina = option("自动购买体力（与工会能量共用）", DailyConfig.loadAutoBuyStamina(this)));
        page.addView(cbAutoSpeed4 = option("战斗时自动切换至最高倍速", DailyConfig.loadAutoSpeed4(this)));
        page.addView(cbSkipFriend = option("自动跳过好友选择", DailyConfig.loadSkipFriend(this)));
        LinearLayout resets = line();
        resets.addView(label("十字军额外重置次数（0–8）", 14, INK, false), cell(1, 0));
        etCrusadeResets = field(String.valueOf(DailyConfig.loadCrusadeResets(this)), "额外重置次数", true);
        resets.addView(etCrusadeResets, size(66, WRAP));
        page.addView(resets, full(5));
        divider(page, 12);
        Button clear = action("清空记录", DANGER, 0, 13, 38);
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("清空今日记录？")
                .setMessage("已完成的日常可能会再次执行。").setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    DailyConfig.clearTodayRecords(this);
                    refreshDailyRecordsView();
                }).show());
        heading(page, "今日记录", R.drawable.ic_daily).addView(clear);
        tvDailyRecords = label("", 13, SECONDARY, false);
        tvDailyRecords.setLineSpacing(dp(5), 1);
        page.addView(tvDailyRecords, full(6));
        updateDailyCountLabel();
        switchDailySubTab(activeDailySubTab);
    }

    private void selectionLinks(LinearLayout title, Map<String, CheckBox> checks, String scope) {
        boolean daily = checks == dailyCbs;
        for (boolean value : new boolean[]{true, false}) {
            Button b = link(value ? (daily ? "全选日常" : "全选") : (daily ? "清空日常" : "清空"), v -> {
                for (CheckBox check : checks.values()) check.setChecked(value);
            });
            b.setContentDescription((value ? "全选" : "清空") + scope);
            b.setMinimumWidth(dp(daily ? 68 : 49));
            title.addView(b, size(WRAP, WRAP));
        }
    }

    private void switchDailySubTab(int sub) {
        activeDailySubTab = sub;
        for (int i = 0; i < groups.length; i++) {
            boolean on = i == sub;
            dailyGroups[i].setVisibility(on ? View.VISIBLE : View.GONE);
            groups[i].setSelected(on);
            groups[i].setBackground(on ? framed(false) : touch(0, 9));
            groups[i].setTextColor(on ? INK : GOLD);
            groups[i].getPaint().setFakeBoldText(on);
        }
        if (sub == 2) refreshDailyRecordsView();
    }

    private void updateDailyCountLabel() {
        int checked = 0;
        for (CheckBox cb : dailyCbs.values()) if (cb.isChecked()) checked++;
        tvDailyCount.setText(getString(R.string.selected_tasks, checked, DailyConfig.ALL_TASKS.size()));
    }

    private void refreshDailyRecordsView() {
        if (tvDailyRecords != null) tvDailyRecords.setText(DailyConfig.formatTodayRecords(this));
    }

    private void buildEnergyPanel() {
        LinearLayout panel = panels[2];
        banner(DailyConfig.MODE_GUILD_ENERGY, "工会能量", "按游戏余次核算");
        LinearLayout target = card(panel);
        heading(target, "扫荡关卡", R.drawable.ic_guild);
        LinearLayout destination = line();
        TextView stage = label("普通 33-4", 14, ACCENT, true);
        stage.setBackground(surface(SOFT, 9, 0));
        stage.setPadding(dp(10), dp(8), dp(10), dp(8));
        destination.addView(stage);
        destination.addView(label("女祭司埃苏尔", 16, INK, true), cell(1, 12));
        target.addView(destination, full(9));
        note(target, "独立于日常运行。每批点击「扫100次」，实际次数以游戏余次变化为准。余次少于 100 或按钮变灰时停止。");
        LinearLayout energy = card(panel);
        heading(energy, "体力设置", R.drawable.ic_zap);
        cbAutoBuyStaminaEnergy = option("体力不足时自动购买体力", cbAutoBuyStamina.isChecked());
        cbAutoBuyStaminaEnergy.setOnCheckedChangeListener((b, checked) -> cbAutoBuyStamina.setChecked(checked));
        cbAutoBuyStamina.setOnCheckedChangeListener((b, checked) -> cbAutoBuyStaminaEnergy.setChecked(checked));
        energy.addView(cbAutoBuyStaminaEnergy);
        note(energy, "与日常共用开关。工会能量只在确认 0 符石补充 900 体力时购买。关闭后，体力不足就停止。");
        note(panel, "进入游戏后，点悬浮窗的「开始」执行工会能量任务。");
    }

    private void buildPetPanel() {
        PetConfig pc = PetConfig.load(this);
        LinearLayout panel = panels[3];
        TextView summary = banner(DailyConfig.MODE_PET_SECRET, "秘境宠物", "");
        LinearLayout run = card(panel);
        heading(run, "运行方式", R.drawable.ic_pet);
        String[] titles = {"秘境五连抽与清理", "清理背包", "识宠与保护", "保护已命名宠物", "复检与出售", "开启宠物自选包"};
        List<String> actions = Arrays.asList(PetConfig.ACTION_LABELS);
        spPetAction = select(actions, actions.get(pc.runAction), "运行方式");
        run.addView(spPetAction, full(6));
        LinearLayout limits = line();
        run.addView(limits, full(12));
        etPetMaxLoops = numberField(limits, "最多轮数 · 0 不限", pc.maxLoops, 0);
        etPetMinTickets = numberField(limits, "至少保留召唤券", pc.minTickets, 10);
        run.addView(cbPetEagleFirst = option("优先用完免费鹰眼术", pc.useEagleFirst));
        LinearLayout chest = column();
        run.addView(chest);
        chest.addView(label("自选包与目标宠物 · 每包 20 只", 13, SECONDARY, false));
        LinearLayout choices = line();
        chest.addView(choices, full(6));
        spPetChestSeries = select(Arrays.asList(PetConfig.CHEST_SERIES_NAMES),
                PetConfig.CHEST_SERIES_NAMES[pc.chestSeriesIdx], "自选包系列");
        choices.addView(spPetChestSeries, cell(1.44f, 0));
        String[] pets = PetConfig.CHEST_PET_NAMES[pc.chestSeriesIdx];
        spPetChestPet = select(Arrays.asList(pets), pets[pc.chestPetIdx], "目标宠物");
        choices.addView(spPetChestPet, cell(1, 8));
        final int[] last = {pc.chestSeriesIdx};
        spPetChestSeries.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (last[0] == position) return;
                last[0] = position;
                bind(spPetChestPet, Arrays.asList(PetConfig.CHEST_PET_NAMES[position]), null);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        java.util.function.IntConsumer showAction = position -> {
            summary.setText(titles[position]);
            chest.setVisibility(position == PetConfig.ACTION_OPEN_CHEST_LOOP ? View.VISIBLE : View.GONE);
        };
        showAction.accept(pc.runAction);
        spPetAction.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                showAction.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        LinearLayout automation = card(panel);
        heading(automation, "鉴定后操作", R.drawable.ic_assist);
        automation.addView(cbPetAutoRename = option("达标宠物按属性简写改名", pc.autoRename));
        automation.addView(cbPetAutoProtect = option("为达标宠物开启卡牌保护", pc.autoProtect));
        automation.addView(cbPetAutoSell = option("允许出售，复检时允许解锁", pc.autoSellTrash));
        cbPetAutoSell.setTextColor(DANGER);
        TextView warning = label("游戏可能预选 20 只宠物。仅允许出售已核对的 1 级原名宠物，信息不全时保留。只想识别时，请选择识宠模式并关闭改名和保护。", 12, 0xFF89510F, false);
        warning.setBackground(surface(0xFFFFF5E3, 10, 0));
        warning.setPadding(dp(12), dp(10), dp(12), dp(10));
        warning.setLineSpacing(dp(3), 1);
        automation.addView(warning, full(6));

        LinearLayout rules = card(panel);
        heading(rules, "1 级宠物保留规则", R.drawable.ic_settings);
        note(rules, "符合任意一条已选规则就会保留。");
        rules.addView(cbPetKeepDualDef = option("双防与核心副属性达标", pc.keepDualDef));
        LinearLayout defense = line();
        rules.addView(defense, full(4));
        etPetMinDualDef = numberField(defense, "双防合计最低值", pc.minDualDef, 0);
        etPetDualDefSubs = numberField(defense, "核心副属性最少条数", pc.dualDefMinGoodSubs, 10);
        rules.addView(cbPetDualDefReqDr = option("双防必须含免伤", pc.dualDefRequireDr));
        divider(rules, 5);
        rules.addView(cbPetKeepFourDmg = option("物理或法术四伤", pc.keepFourDmg));
        rules.addView(cbPetReqMaxMainDmg = option("要求主伤满级（9 级，数值 113）", pc.requireMaxMainDmg));
        rules.addView(cbPetReqHitForFourDmg = option("四伤必须带命中", pc.requireHitForFourDmg));
        divider(rules, 5);
        rules.addView(cbPetKeepMaxSingleDef = option("满单属性，且有双抗或防御", pc.keepMaxSingleDef));
        rules.addView(cbPetKeepFourSurvive = option("同时具备暴击、闪避、韧性和免伤", pc.keepFourSurvive));
    }


    private void applyZhuzhanPercentPreset(int pct) {
        int updated = 0;
        for (RowViews rv : rows) {
            if (!rv.enabled.isChecked()) continue;
            String attr = String.valueOf(rv.attr.getSelectedItem());
            int val = ConfigStore.calcValueByPercent(attr, pct);
            if (val > 0) {
                rv.minVal.setText(String.valueOf(val));
                updated++;
            }
        }
        String tag = (pct == 100) ? "满值(100%)" : (pct + "%");
        Toast.makeText(getApplicationContext(), "已按 " + tag + " 填充 " + updated + " 个已勾选槽位", Toast.LENGTH_SHORT).show();
    }

    private void openBatteryOptimizationSettings() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                Toast.makeText(getApplicationContext(), "请在列表中查看 MT助手·开源版 的电池优化设置", Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            Toast.makeText(getApplicationContext(), "请在「耗电管理/应用启动管理」中允许后台运行并关闭自动管理", Toast.LENGTH_LONG).show();
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private boolean invalid(EditText field, int mode, String message) {
        switchModeTab(mode);
        if (mode == DailyConfig.MODE_DAILY) switchDailySubTab(2);
        field.requestFocus();
        field.setError(message);
        field.post(() -> {
            if (field.isShown()) field.requestRectangleOnScreen(
                    new android.graphics.Rect(0, -dp(15), field.getWidth(), field.getHeight() + dp(15)), true);
        });
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
        return false;
    }

    private static int number(EditText field, int min, int max) {
        return ConfigStore.parseNumber(field.getText().toString(), min, max);
    }

    private boolean saveAllConfig() {
        List<ConfigStore.SlotTarget> list = new ArrayList<>();
        for (RowViews rv : rows) {
            String hero = rv.hero.getText().toString().trim();
            String attr = String.valueOf(rv.attr.getSelectedItem());
            int max = ConfigStore.getAttrMaxValue(attr);
            int minVal = number(rv.minVal, 1, max);
            if (hero.isEmpty()) return invalid(rv.hero, DailyConfig.MODE_ZHUZHAN, rv.slot + " 号槽需要英雄名称");
            if (minVal < 1) return invalid(rv.minVal, DailyConfig.MODE_ZHUZHAN,
                    rv.slot + " 号槽的" + attr + "目标应在 1 至 " + max + " 之间");
            list.add(new ConfigStore.SlotTarget(rv.slot, hero, null, attr, minVal, rv.enabled.isChecked()));
        }
        int medals = number(etMinMedals, 0, Integer.MAX_VALUE);
        int rolls = number(etMaxRolls, 0, Integer.MAX_VALUE);
        int resets = number(etCrusadeResets, 0, 8);
        int loops = number(etPetMaxLoops, 0, 999);
        int tickets = number(etPetMinTickets, 0, Integer.MAX_VALUE);
        int defense = number(etPetMinDualDef, 200, 378);
        int subs = number(etPetDualDefSubs, 0, 4);
        if (medals < 0) return invalid(etMinMedals, DailyConfig.MODE_ZHUZHAN, "保留勋章应为非负整数");
        if (rolls < 0) return invalid(etMaxRolls, DailyConfig.MODE_ZHUZHAN, "单槽上限应为非负整数，0 表示不限");
        if (resets < 0) return invalid(etCrusadeResets, DailyConfig.MODE_DAILY, "重置次数应为 0 至 8");
        int pet = DailyConfig.MODE_PET_SECRET;
        if (loops < 0) return invalid(etPetMaxLoops, pet, "轮数应为 0 至 999，0 表示不限");
        if (tickets < 0) return invalid(etPetMinTickets, pet, "保留召唤券应为非负整数");
        if (defense < 0) return invalid(etPetMinDualDef, pet, "双防门槛应为 200 至 378");
        if (subs < 0) return invalid(etPetDualDefSubs, pet, "核心副属性应为 0 至 4 条");
        if (cbPetAutoSell.isChecked() && !cbPetKeepDualDef.isChecked() && !cbPetKeepFourDmg.isChecked()
                && !cbPetKeepMaxSingleDef.isChecked() && !cbPetKeepFourSurvive.isChecked()) {
            switchModeTab(pet);
            cbPetKeepDualDef.post(() -> cbPetKeepDualDef.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, 1, cbPetKeepDualDef.getHeight()), true));
            Toast.makeText(getApplicationContext(), "允许出售前至少选择一条保留规则", Toast.LENGTH_LONG).show();
            return false;
        }
        int series = spPetChestSeries.getSelectedItemPosition();
        int target = spPetChestPet.getSelectedItemPosition();
        if (series < 0 || target < 0 || target >= PetConfig.CHEST_PET_NAMES[series].length
                || !PetConfig.CHEST_PET_NAMES[series][target].equals(spPetChestPet.getSelectedItem())) {
            switchModeTab(pet);
            Toast.makeText(getApplicationContext(), "请重新选择宠物自选包和目标宠物", Toast.LENGTH_LONG).show();
            return false;
        }

        ConfigStore.saveTargets(this, list);
        ConfigStore.saveMinMedals(this, medals);
        ConfigStore.saveMaxRollsPerSlot(this, rolls);

        Map<String, Boolean> dFlags = new LinkedHashMap<>();
        for (Map.Entry<String, CheckBox> e : dailyCbs.entrySet()) {
            dFlags.put(e.getKey(), e.getValue().isChecked());
        }
        DailyConfig.saveTaskFlags(this, dFlags);

        Map<String, String> levels = new LinkedHashMap<>();
        for (Map.Entry<String, Spinner> e : dailyLevelSpinners.entrySet()) {
            Object sel = e.getValue().getSelectedItem();
            if (sel != null) levels.put(e.getKey(), String.valueOf(sel));
        }
        DailyConfig.saveSelectedLevels(this, levels);

        Map<String, Boolean> gdFlags = new LinkedHashMap<>();
        for (Map.Entry<String, CheckBox> e : guildRaidCbs.entrySet()) {
            gdFlags.put(e.getKey(), e.getValue().isChecked());
        }
        DailyConfig.saveGuildDungeonFlags(this, gdFlags);

        if (cbSkipDoneToday != null) DailyConfig.saveSkipDoneToday(this, cbSkipDoneToday.isChecked());
        if (cbAllowPotion != null) DailyConfig.saveAllowPotion(this, cbAllowPotion.isChecked());
        if (cbAutoBuyStamina != null) DailyConfig.saveAutoBuyStamina(this, cbAutoBuyStamina.isChecked());
        if (cbAutoSpeed4 != null) DailyConfig.saveAutoSpeed4(this, cbAutoSpeed4.isChecked());
        if (cbSkipFriend != null) DailyConfig.saveSkipFriend(this, cbSkipFriend.isChecked());
        DailyConfig.saveCrusadeResets(this, resets);

        if (spPetAction != null) {
            PetConfig pc = PetConfig.load(this);
            pc.runAction = spPetAction.getSelectedItemPosition();
            pc.chestSeriesIdx = series;
            pc.chestPetIdx = target;
            pc.maxLoops = loops;
            pc.minTickets = tickets;
            pc.minDualDef = defense;
            pc.dualDefMinGoodSubs = subs;
            if (cbPetEagleFirst != null) pc.useEagleFirst = cbPetEagleFirst.isChecked();
            if (cbPetKeepDualDef != null) pc.keepDualDef = cbPetKeepDualDef.isChecked();
            if (cbPetDualDefReqDr != null) pc.dualDefRequireDr = cbPetDualDefReqDr.isChecked();
            if (cbPetKeepFourDmg != null) pc.keepFourDmg = cbPetKeepFourDmg.isChecked();
            if (cbPetReqMaxMainDmg != null) pc.requireMaxMainDmg = cbPetReqMaxMainDmg.isChecked();
            if (cbPetReqHitForFourDmg != null) pc.requireHitForFourDmg = cbPetReqHitForFourDmg.isChecked();
            if (cbPetKeepMaxSingleDef != null) pc.keepMaxSingleDef = cbPetKeepMaxSingleDef.isChecked();
            if (cbPetKeepFourSurvive != null) pc.keepFourSurvive = cbPetKeepFourSurvive.isChecked();
            if (cbPetAutoRename != null) pc.autoRename = cbPetAutoRename.isChecked();
            if (cbPetAutoProtect != null) pc.autoProtect = cbPetAutoProtect.isChecked();
            if (cbPetAutoSell != null) pc.autoSellTrash = cbPetAutoSell.isChecked();
            PetConfig.save(this, pc);
        }

        DailyConfig.saveActiveMode(this, activeMode);
        savedMode = activeMode;
        for (RowViews row : rows) row.savedEnabled = row.enabled.isChecked();
        FloatingOverlayService.refreshIfIdle();
        return true;
    }

    private void startOverlayAndGame(boolean jumpToGame) {
        if (!saveAllConfig()) return;
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(getApplicationContext(), "请先授予悬浮窗权限", Toast.LENGTH_LONG).show();
            openPermission(0);
            return;
        }
        Intent svc = new Intent(this, FloatingOverlayService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        } catch (RuntimeException failure) {
            Toast.makeText(getApplicationContext(), "无法启动悬浮窗，请检查权限并重试", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(getApplicationContext(), "悬浮窗已开启", Toast.LENGTH_SHORT).show();
        if (jumpToGame) {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage(ConfigStore.GAME_PACKAGE);
                if (launch == null) launch = new Intent().setClassName(ConfigStore.GAME_PACKAGE, ConfigStore.GAME_ACTIVITY);
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException unavailable) {
                Toast.makeText(getApplicationContext(), "无法打开游戏，请检查是否已安装豆豆 MT", Toast.LENGTH_LONG).show();
            }
        }
    }

    static void syncOverlayChanges() {
        MainActivity screen = current.get();
        if (screen == null || screen.isDestroyed() || screen.isFinishing()) return;
        int mode = DailyConfig.loadActiveMode(screen);
        if (mode != screen.savedMode) screen.switchModeTab(mode);
        screen.savedMode = mode;
        List<ConfigStore.SlotTarget> targets = ConfigStore.loadTargets(screen);
        for (RowViews row : screen.rows) {
            boolean enabled = targets.get(row.slot - 1).enabled;
            if (enabled != row.savedEnabled) row.enabled.setChecked(enabled);
            row.savedEnabled = enabled;
        }
    }

    @Override
    protected void onDestroy() {
        if (current.get() == this) current.clear();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = new WeakReference<>(this);
        syncOverlayChanges();
        checkEnvironmentAsync();
        tvStatus.postDelayed(() -> {
            if (!isDestroyed() && !isFinishing()) checkEnvironmentAsync();
        }, 600);
        refreshDailyRecordsView();
    }
}
