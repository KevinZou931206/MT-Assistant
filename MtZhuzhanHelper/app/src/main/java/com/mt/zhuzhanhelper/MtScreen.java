package com.mt.zhuzhanhelper;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;

/** Shared native controls. All public sizing arguments are dp, type sizes sp. */
abstract class MtScreen extends AppCompatActivity {
    static final int INK = 0xFF3D2216, SECONDARY = 0xFF73503B, MUTED = 0xFF835F42;
    static final int BRAND = 0xFFB2361B, ACCENT = 0xFF93280F, SOFT = 0xFFFFE4AD;
    static final int PAPER = 0xFFFFF8E8, CANVAS = 0xFF38231D, INPUT = 0xFFFFFDF4;
    static final int LINE = 0xFFE3C99A, POSITIVE = 0xFF146341, DANGER = 0xFFAE1F13;
    static final int GOLD = 0xFFFFD582, BRONZE = 0xFFD89B4D;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    GradientDrawable surface(int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    RippleDrawable touch(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(fill == BRAND ? 0x35FFFFFF : 0x259E3616),
                surface(fill, radius, 0), surface(PAPER, radius, 0));
    }

    GradientDrawable gradient(int top, int bottom, int radius, int border) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    RippleDrawable framed(boolean primary) {
        Drawable face = primary ? gradient(0xFFC83E1F, 0xFF942616, 9, GOLD)
                : gradient(0xFFFFEDB2, 0xFFF3BB63, 9, BRONZE);
        return new RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), face, null);
    }

    Drawable icon(int id, int color, int size) {
        Drawable drawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, id).mutate();
        drawable.setTint(color);
        drawable.setBounds(0, 0, dp(size), dp(size));
        return drawable;
    }

    LinearLayout.LayoutParams full(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(top);
        return p;
    }

    LinearLayout.LayoutParams cell(float weight, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, WRAP, weight);
        p.setMarginStart(dp(gap));
        return p;
    }

    LinearLayout.LayoutParams size(int w, int h) {
        return new LinearLayout.LayoutParams(w > 0 ? dp(w) : w, h > 0 ? dp(h) : h);
    }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    LinearLayout line() {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setOrientation(LinearLayout.HORIZONTAL);
        return line;
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout box = column();
        box.setBackground(gradient(0xFFFFFAED, 0xFFFFF0D2, 12, BRONZE));
        box.setPadding(dp(14), dp(12), dp(14), dp(14));
        box.setElevation(dp(1));
        parent.addView(box, full(12));
        return box;
    }

    void divider(LinearLayout layout, int margin) {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams p = full(margin);
        p.height = Math.max(1, dp(1) / 2);
        p.bottomMargin = dp(margin);
        layout.addView(v, p);
    }

    TextView label(CharSequence s, int sp, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(2), 1f);
        if (strong) emphasize(t);
        return t;
    }

    void emphasize(TextView t) {
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.getPaint().setFakeBoldText(true);
    }

    void note(LinearLayout parent, String text) {
        boolean onWood = String.valueOf(parent.getTag()).startsWith("mt.panel.");
        TextView tip = label(text, 12, onWood ? SOFT : SECONDARY, false);
        tip.setLineSpacing(dp(3), 1.03f);
        parent.addView(tip, full(6));
    }

    LinearLayout heading(LinearLayout parent, String title, int id) {
        LinearLayout header = line();
        TextView t = label(title, 16, INK, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(32));
        if (id != 0) {
            t.setCompoundDrawablesRelative(icon(id, BRAND, 18), null, null, null);
            t.setCompoundDrawablePadding(dp(7));
        }
        header.addView(t, cell(1, 0));
        parent.addView(header, full(0));
        return header;
    }

    Button action(String text, int fg, int bg, int sp, int minHeight) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(sp);
        b.setTextColor(fg);
        b.setIncludeFontPadding(false);
        b.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(minHeight));
        b.setBackgroundTintList(null);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(touch(bg, minHeight >= 44 ? 13 : 9));
        b.setPadding(dp(4), dp(5), dp(4), dp(5));
        return b;
    }

    Button link(String text, View.OnClickListener onClick) {
        Button b = action(text, ACCENT, 0, 13, 38);
        b.setOnClickListener(onClick);
        return b;
    }

    CheckBox option(String text, boolean checked) {
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setChecked(checked);
        c.setTextColor(INK);
        c.setTextSize(14);
        c.setMinHeight(dp(44));
        c.setPadding(dp(4), dp(5), dp(2), dp(5));
        c.setButtonTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
                new int[]{BRAND, 0xFFA47C56}));
        return c;
    }

    private Drawable fieldSurface() {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, surface(PAPER, 9, BRAND));
        bg.addState(new int[]{android.R.attr.state_pressed}, surface(SOFT, 9, BRAND));
        bg.addState(new int[0], surface(INPUT, 9, LINE));
        return bg;
    }

    EditText field(String value, String name, boolean numeric) {
        EditText edit = new EditText(this);
        edit.setTextSize(14);
        edit.setSingleLine(true);
        edit.setMinWidth(0);
        edit.setMinHeight(dp(41));
        edit.setTextColor(INK);
        edit.setHintTextColor(MUTED);
        edit.setHint(name);
        edit.setContentDescription(name);
        edit.setBackgroundTintList(null);
        edit.setBackground(fieldSurface());
        edit.setPadding(dp(7), dp(6), dp(7), dp(6));
        edit.setGravity(Gravity.CENTER);
        if (numeric) edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setText(value);
        return edit;
    }

    EditText numberField(LinearLayout parent, String caption, int value, int gap) {
        LinearLayout section = column();
        section.addView(label(caption, 12, SECONDARY, false));
        EditText edit = field(String.valueOf(value), caption, true);
        section.addView(edit, full(6));
        parent.addView(section, cell(1, gap));
        return edit;
    }

    Spinner select(List<String> items, String selected, String description) {
        Spinner spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        spinner.setContentDescription(description);
        spinner.setBackgroundTintList(null);
        spinner.setBackground(fieldSurface());
        spinner.setPadding(0, 0, 0, 0);
        spinner.setMinimumHeight(dp(41));
        spinner.setPopupBackgroundDrawable(surface(PAPER, 12, 0));
        spinner.setDropDownWidth(WRAP);
        bind(spinner, items, selected);
        return spinner;
    }

    void bind(Spinner spinner, List<String> items, String selected) {
        spinner.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int pos, View old, ViewGroup parent) {
                TextView t = old instanceof TextView ? (TextView) old : label("", 14, INK, false);
                t.setText(getItem(pos));
                t.setTextSize(14);
                t.setTextColor(INK);
                t.setGravity(Gravity.CENTER);
                t.setMaxLines(2);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setPadding(dp(5), dp(5), dp(5), dp(5));
                t.setMinHeight(dp(41));
                t.setCompoundDrawablesRelative(null, null, icon(R.drawable.ic_down, SECONDARY, 15), null);
                return t;
            }
            @Override public View getDropDownView(int pos, View old, ViewGroup parent) {
                boolean current = spinner.getSelectedItemPosition() == pos;
                TextView t = old instanceof TextView ? (TextView) old : label("", 14, INK, false);
                t.setText(getItem(pos));
                t.setMaxLines(4);
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setTextColor(current ? ACCENT : INK);
                t.setBackgroundColor(current ? SOFT : PAPER);
                t.setMinHeight(dp(48));
                t.setPadding(dp(15), dp(9), dp(15), dp(9));
                t.setCompoundDrawables(null, null, null, null);
                return t;
            }
        });
        int position = items.indexOf(selected);
        spinner.setSelection(Math.max(0, position));
    }
}
