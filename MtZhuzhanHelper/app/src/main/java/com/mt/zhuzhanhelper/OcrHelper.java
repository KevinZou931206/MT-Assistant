package com.mt.zhuzhanhelper;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class OcrHelper {
    private final TextRecognizer recognizer;

    private static final Pattern PAT_LINE1 = Pattern.compile("(?:可[为力]|激活:?(?:可[为力]|可|为))(.+?)(?:增加|增如)([^\\d\\r\\n+:]+?)(\\d+)");
    private static final Pattern PAT_LINE2_PLUS = Pattern.compile("([\\u4e00-\\u9fa5]{2,6})\\+(\\d+)");
    private static final Pattern PAT_LINE2_FALLBACK = Pattern.compile("(生命|攻击|物[理埋運]{1,3}穿透|法[术木]穿透|物[理埋運]{1,3}防御|法[术木]防御|物[理埋運]{1,3}[抗坑]性|法[术木][抗坑]性|暴击[伤仿][害書]|暴击|[韧初]性|命中|闪[避过]|免[伤仿]|受疗效果|被治疗|治疗|物[伤仿]加成|法[伤仿]加成|物理[伤仿][害書]|法[术木][伤仿][害書]|物[伤仿]|法[伤仿])[+\\-=]?(\\d+)");
    private static final Pattern PAT_PCT1 = Pattern.compile("比例[^\\d]{0,2}(\\d+)%");
    private static final Pattern PAT_PCT2 = Pattern.compile("(\\d+)%");
    private static final Pattern PAT_MEDALS = Pattern.compile("(?:助战勋章[:：]?)?([0-9]{1,9})");

    public static class OcrResultBox {
        public final List<String> lines;
        public final String joined;
        public final Text rawText;

        public OcrResultBox(List<String> lines, Text rawText) {
            this.lines = lines;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append(" | ");
                sb.append(lines.get(i));
            }
            this.joined = sb.toString();
            this.rawText = rawText;
        }
    }

    public static class ActivationInfo {
        public String hero = "";
        public String attr = "";
        public String attr1 = "";
        public String attr2 = "";
        public int baseVal = -1;
        public int effVal = -1;
        public int pct = -1;
        public boolean consistent = false;
        public boolean waiting = false;
        public String rawText = "";
    }

    public static class MatchEval {
        public boolean heroOk;
        public boolean attrOk;
        public boolean isHit;
        public boolean isSuspect;
    }

    public OcrHelper() {
        this.recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
    }

    public void close() {
        try {
            recognizer.close();
        } catch (Exception ignored) {
        }
    }

    public OcrResultBox recognizeRegion(RootController.RawFrame f, int x, int y, int w, int h, int scale, int mode) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        Bitmap bmp = FrameAnalyzer.cropEnhanced(f, x, y, w, h, scale, mode);
        Task<Text> task = null;
        try {
            InputImage image = InputImage.fromBitmap(bmp, 0);
            task = recognizer.process(image);
            Text result = Tasks.await(task, 8, TimeUnit.SECONDS);
            List<Fragment> fragments = new ArrayList<>();
            for (Text.TextBlock block : result.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String cleaned = normalize(line.getText());
                    if (cleaned.isEmpty()) continue;
                    Rect r = line.getBoundingBox();
                    fragments.add(new Fragment(r == null ? 0 : r.left, r == null ? 0 : r.centerY(), cleaned));
                }
            }
            return new OcrResultBox(mergeRows(fragments, scale), result);
        } finally {
            // await 超时或被停止时，ML Kit 仍可能持有图像。
            if (task == null || task.isComplete()) bmp.recycle();
            else task.addOnCompleteListener(ignored -> bmp.recycle());
        }
    }

    static final class Fragment {
        final int left, centerY;
        final String text;

        Fragment(int left, int centerY, String text) {
            this.left = left;
            this.centerY = centerY;
            this.text = text;
        }
    }

    static List<String> mergeRows(List<Fragment> fragments, int scale) {
        // “高度相近按 X 排，否则按 Y 排”不具传递性。先按 Y 分组，再在各行内按 X 排序。
        fragments.sort(Comparator.comparingInt(f -> f.centerY));
        List<String> lines = new ArrayList<>();
        for (int from = 0; from < fragments.size();) {
            int firstY = fragments.get(from).centerY;
            int to = from + 1;
            while (to < fragments.size() && fragments.get(to).centerY - firstY <= 22 * scale) to++;
            List<Fragment> row = fragments.subList(from, to);
            row.sort(Comparator.comparingInt(f -> f.left));
            StringBuilder text = new StringBuilder();
            for (Fragment f : row) text.append(f.text);
            lines.add(text.toString());
            from = to;
        }
        return lines;
    }

    public static String normalize(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", "")
                .replace('：', ':')
                .replace('＋', '+')
                .replace('％', '%')
                .replace('（', '(')
                .replace('）', ')')
                .replace('増', '增')
                .replace('為', '为')
                .replace('撃', '击');
    }

    public static String normalizeAttr(String a) {
        if (a == null) return "";
        String s = a.trim();
        if (s.matches("物[理埋運]{1,3}穿透")) return "物理穿透";
        if (s.matches("法[术木]穿透")) return "法术穿透";
        if (s.matches("物[理埋運]{1,3}防御") || "物防".equals(s)) return "物理防御";
        if (s.matches("法[术木]防御") || "法防".equals(s)) return "法术防御";
        if (s.matches("物[理埋運]{1,3}[抗坑]性")) return "物理抗性";
        if (s.matches("法[术木][抗坑]性")) return "法术抗性";
        if ("初性".equals(s) || "韧性".equals(s)) return "韧性";
        if ("闪过".equals(s) || "闪避".equals(s)) return "闪避";
        if (s.matches("暴击[伤仿][害書]") || "暴伤".equals(s)) return "暴击伤害";
        if ("免仿".equals(s) || "免伤".equals(s)) return "免伤";
        if ("被治疗".equals(s) || "受疗效果".equals(s) || "受疗".equals(s)) return "受疗效果";
        if (s.matches("物[伤仿](?:加成)?") || s.matches("物[理埋]{1,2}[伤仿][害書]")) return "物伤";
        if (s.matches("法[伤仿](?:加成)?") || s.matches("法术[伤仿][害書]")) return "法伤";
        return s;
    }

    public static ActivationInfo parseActivation(List<String> lines) {
        ActivationInfo info = new ActivationInfo();
        StringBuilder all = new StringBuilder();
        StringBuilder line2 = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String l = normalize(lines.get(i));
            if (i > 0) all.append('\n');
            all.append(l);
            if (!l.contains("可为") && !l.contains("可力") && !l.contains("场外激活")) {
                line2.append(l).append(' ');
            }
        }
        String joined = all.toString();
        info.rawText = joined.replace('\n', '|');
        info.waiting = joined.contains("请点击继续重置");

        Matcher m1 = PAT_LINE1.matcher(joined);
        if (m1.find()) {
            info.hero = m1.group(1).trim();
            // 六号槽实机回放中的完整名称误读，保留 rawText 供排查。
            if ("幽暗游伙".equals(info.hero) || "幽暗游快".equals(info.hero)) info.hero = "幽暗游侠";
            info.attr1 = normalizeAttr(m1.group(2));
            try { info.effVal = Integer.parseInt(m1.group(3)); } catch (Exception ignored) {}
        }

        String l2 = line2.toString();
        Matcher m2 = PAT_LINE2_PLUS.matcher(l2);
        if (m2.find()) {
            info.attr2 = normalizeAttr(m2.group(1));
            try { info.baseVal = Integer.parseInt(m2.group(2)); } catch (Exception ignored) {}
        } else {
            Matcher m2f = PAT_LINE2_FALLBACK.matcher(l2);
            if (m2f.find()) {
                info.attr2 = normalizeAttr(m2f.group(1));
                try { info.baseVal = Integer.parseInt(m2f.group(2)); } catch (Exception ignored) {}
            }
        }

        Matcher mp = PAT_PCT1.matcher(l2);
        if (mp.find()) {
            try { info.pct = Integer.parseInt(mp.group(1)); } catch (Exception ignored) {}
        } else {
            Matcher mp2 = PAT_PCT2.matcher(l2);
            if (mp2.find()) {
                try { info.pct = Integer.parseInt(mp2.group(1)); } catch (Exception ignored) {}
            }
        }

        info.attr = !info.attr2.isEmpty() ? info.attr2 : info.attr1;
        if (!info.waiting && !info.hero.isEmpty() && info.attr1.equals(info.attr2)
                && info.effVal >= 0 && info.baseVal > 0 && info.pct > 0 && info.pct <= 50
                && info.baseVal <= ConfigStore.getAttrMaxValue(info.attr)) {
            info.consistent = info.baseVal * info.pct / 100 == info.effVal;
        }
        return info;
    }

    public ActivationInfo readActivation(RootController.RawFrame f, int x, int y, int w, int h, boolean highPrecision) throws Exception {
        // Google MLKit 深度神经网络模型对原彩抗锯齿图像 (mode=0) 识别率最高，优先使用原彩 2x/3x，再以高对比度灰度兜底
        if (!highPrecision) {
            OcrResultBox o1 = recognizeRegion(f, x, y, w, h, 2, 0);
            ActivationInfo p1 = parseActivation(o1.lines);
            if (p1.consistent || p1.waiting) return p1;
        }
        OcrResultBox o2 = recognizeRegion(f, x, y, w, h, 3, 0);
        ActivationInfo p2 = parseActivation(o2.lines);
        if (p2.consistent || p2.waiting) return p2;

        OcrResultBox o3 = recognizeRegion(f, x, y, w, h, 2, 1);
        ActivationInfo p3 = parseActivation(o3.lines);
        if (p3.consistent) return p3;
        if (!p2.hero.isEmpty() && p2.baseVal >= 0) return p2;
        if (!p3.hero.isEmpty() && p3.baseVal >= 0) return p3;
        return p2;
    }

    // 复核使用另一倍率的单次原色读数，不能回退到先前的高精度结果。
    ActivationInfo readSavedAt2x(RootController.RawFrame frame) throws Exception {
        return parseActivation(recognizeRegion(frame, 155, 740, 500, 115, 2, 0).lines);
    }

    static int parseMedals(String text) {
        Matcher m = PAT_MEDALS.matcher(normalize(text));
        return m.matches() ? Integer.parseInt(m.group(1)) : -1;
    }

    public int readMedals(RootController.RawFrame f) throws Exception {
        int normal = parseMedals(recognizeRegion(f, 520, 1070, 200, 38, 2, 0).joined);
        int enhanced = parseMedals(recognizeRegion(f, 520, 1070, 200, 38, 2, 2).joined);
        if (normal >= 0 && enhanced >= 0 && normal != enhanced) return -1;
        return Math.max(normal, enhanced);
    }

    public static MatchEval evaluateTarget(ActivationInfo p, ConfigStore.SlotTarget t) {
        MatchEval ev = new MatchEval();
        boolean partialName = false;
        for (String name : t.getAllNames()) {
            // “泰兰”等短别名只能提示复核，不能凭子串覆盖其他英雄。
            if (name.equals(p.hero) && name.length() >= t.hero.trim().length()) {
                ev.heroOk = true;
                break;
            }
            if (p.hero.contains(name)) partialName = true;
        }
        String normTargetAttr = normalizeAttr(t.attr);
        ev.attrOk = normTargetAttr.equals(p.attr);
        boolean meetsValue = ev.attrOk && p.baseVal >= t.minValue;
        ev.isHit = p.consistent && ev.heroOk && meetsValue;
        ev.isSuspect = !p.waiting && (!p.consistent || (!ev.heroOk && partialName && meetsValue));
        return ev;
    }

    public String detectPageState(RootController.RawFrame f) throws Exception {
        // 优先检测网络断线/卡死弹窗（它半透明遮盖全屏，必须排在「场外助战」之前检测！）
        if (FrameAnalyzer.isNetworkErrorDialog(f)) {
            return "NETWORK_ERROR";
        }

        OcrResultBox hdr = recognizeRegion(f, 5, 155, 135, 45, 2, 2);
        if (hdr.joined.contains("场外助战") || hdr.joined.contains("助战")) {
            return FrameAnalyzer.isPopupOpen(f) ? "ZHUZHAN_POPUP" : "ZHUZHAN";
        }
        if (hdr.joined.contains("选择英雄") || FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
            return "HERO_SELECT";
        }

        OcrResultBox ntTitle = recognizeRegion(f, 250, 175, 220, 75, 1, 0);
        OcrResultBox ntClose = recognizeRegion(f, 230, 905, 260, 95, 2, 0);
        if (ntTitle.joined.contains("公告") && ntClose.joined.contains("关闭")) {
            return "NOTICE";
        }

        OcrResultBox homeBtn = recognizeRegion(f, 370, 925, 150, 55, 2, 2);
        if (homeBtn.joined.contains("场外助战")) {
            return "HOME";
        }

        OcrResultBox loginBot = recognizeRegion(f, 120, 970, 500, 180, 2, 2);
        if (loginBot.joined.contains("选区") || loginBot.joined.contains("进入游戏") || loginBot.joined.contains("永恒守护")) {
            return "LOGIN";
        }

        OcrResultBox navHome = recognizeRegion(f, 10, 1230, 115, 48, 2, 2);
        if (navHome.joined.contains("主页")) {
            return "INGAME_OTHER";
        }

        return "UNKNOWN";
    }

    // 检查保存确认或断线提示弹窗按钮（「确定」/「确认」/「ok」/「重试」）
    public int[] findConfirmButton(RootController.RawFrame f) {
        return findDialogButton(f, 120, 480, 480, 280);
    }

    public int[] findDialogButton(RootController.RawFrame f, int x, int y, int w, int h) {
        try {
            OcrResultBox box = recognizeRegion(f, x, y, w, h, 2, 0);
            for (Text.TextBlock block : box.rawText.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String t = normalize(line.getText()).toLowerCase(Locale.ROOT);
                    if ("确定".equals(t) || "确认".equals(t) || "ok".equals(t) || "重试".equals(t) || "重新连接".equals(t)) {
                        Rect r = line.getBoundingBox();
                        if (r != null) {
                            int cx = x + r.centerX() / 2;
                            int cy = y + r.centerY() / 2;
                            return new int[]{cx, cy};
                        }
                    }
                }
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
        return null;
    }
}
