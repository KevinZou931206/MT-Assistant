package com.mt.zhuzhanhelper;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;

import java.io.File;
import java.io.FileOutputStream;

public class FrameAnalyzer {
    private static boolean valid(RootController.RawFrame f) {
        return f != null && f.width > 0 && f.height > 0 && f.rgba != null
                && (long) f.width * f.height <= f.rgba.length / 4;
    }

    static boolean isReferenceFrame(RootController.RawFrame f) {
        return valid(f) && f.width == 720 && f.height == 1280;
    }

    // mode 0: 原彩裁剪放大 (公告页/确认框)
    // mode 1: max(R,G) 115..215 反色黑字白底 (助战黄/绿/橙红文字，首选)
    // mode 2: max(R,G,B) 130..220 反色黑字白底 (白/黄/绿亮文字，登录页/勋章/导航)
    // mode 3: max(R,G) 95..195 反色黑字白底 (备用增强阈值，复核用)
    // mode 4: 鲜绿字分离 G - max(R,B) 30..110 黑字白底 (符文能量副本/元能材料自选/青龙塔/元能困难)
    // mode 5: 红橙字分离 R - max(G,B) 85..165 黑字白底 (四圣兽)
    // mode 6: 金黄色标题（英灵殿堂困难）
    // mode 7: min(R,G,B) 145..215 分离白字，排除体力球的亮绿背景
    public static Bitmap cropEnhanced(RootController.RawFrame f, int x, int y, int w, int h, int scale, int mode) {
        if (!valid(f) || x >= f.width || y >= f.height || scale < 1
                || (long) x + w <= 0 || (long) y + h <= 0 || w <= 0 || h <= 0) {
            throw new IllegalArgumentException("截图无效或 OCR 区域超出画布");
        }
        w = (int) Math.min((long) x + w, f.width) - Math.max(x, 0);
        h = (int) Math.min((long) y + h, f.height) - Math.max(y, 0);
        x = Math.max(x, 0);
        y = Math.max(y, 0);

        int[] pixels = new int[w * h];
        byte[] src = f.rgba;
        int fw = f.width;

        for (int row = 0; row < h; row++) {
            int srcRowOff = ((y + row) * fw + x) * 4;
            int dstRowOff = row * w;
            for (int col = 0; col < w; col++) {
                int si = srcRowOff + col * 4;
                int r = src[si] & 0xFF;
                int g = src[si + 1] & 0xFF;
                int b = src[si + 2] & 0xFF;

                if (mode == 0) {
                    pixels[dstRowOff + col] = Color.rgb(r, g, b);
                } else {
                    int m, lo, hi;
                    if (mode == 1) {
                        m = Math.max(r, g);
                        lo = 115;
                        hi = 215;
                    } else if (mode == 2) {
                        m = Math.max(r, Math.max(g, b));
                        lo = 130;
                        hi = 220;
                    } else if (mode == 4) {
                        m = g - Math.max(r, b);
                        lo = 30;
                        hi = 110;
                    } else if (mode == 5) {
                        m = r - Math.max(g, b);
                        lo = 85;
                        hi = 165;
                    } else if (mode == 6) {
                        m = Math.min(r, g) - b;
                        lo = 100;
                        hi = 185;
                    } else if (mode == 7) {
                        m = Math.min(r, Math.min(g, b));
                        lo = 145;
                        hi = 215;
                    } else {
                        m = Math.max(r, g);
                        lo = 95;
                        hi = 195;
                    }

                    int v;
                    if (m <= lo) v = 255;
                    else if (m >= hi) v = 0;
                    else v = 255 - (int) ((m - lo) * 255.0 / (hi - lo));
                    pixels[dstRowOff + col] = Color.rgb(v, v, v);
                }
            }
        }

        Bitmap crop = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
        int sw = w * scale;
        int sh = h * scale;
        Bitmap scaled = (scale > 1) ? Bitmap.createScaledBitmap(crop, sw, sh, true) : crop;
        if (scaled != crop) crop.recycle();

        int pad = (mode == 0) ? 0 : 20;
        if (pad == 0) {
            return scaled;
        }
        Bitmap padded = Bitmap.createBitmap(sw + pad * 2, sh + pad * 2, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(padded);
        c.drawColor(Color.WHITE);
        c.drawBitmap(scaled, pad, pad, null);
        scaled.recycle();
        return padded;
    }

    public static double regionDiffRatio(RootController.RawFrame a, RootController.RawFrame b, int x, int y, int w, int h) {
        if (!valid(a) || !valid(b) || a.width != b.width || a.height != b.height
                || x < 0 || y < 0 || w <= 0 || h <= 0 || x > a.width - w || y > a.height - h) {
            throw new IllegalArgumentException("截图不匹配或对比区域超出画布");
        }
        int fw = a.width;
        byte[] ra = a.rgba;
        byte[] rb = b.rgba;
        int changed = 0, total = 0;
        for (int row = y; row < y + h; row += 2) {
            int off = row * fw * 4;
            for (int col = x; col < x + w; col += 2) {
                int i = off + col * 4;
                int diff = Math.abs((ra[i] & 0xFF) - (rb[i] & 0xFF))
                        + Math.abs((ra[i + 1] & 0xFF) - (rb[i + 1] & 0xFF))
                        + Math.abs((ra[i + 2] & 0xFF) - (rb[i + 2] & 0xFF));
                if (diff > 30) changed++;
                total++;
            }
        }
        return total == 0 ? 0.0 : (double) changed / total;
    }

    // 检测游戏断线卡死弹窗 (黑底 "Network Connect Error!" + 浅灰 "ok" 按钮区域)
    public static boolean isNetworkErrorDialog(RootController.RawFrame f) {
        if (!isReferenceFrame(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        long br = 0, bg = 0, bb = 0;
        int bn = 0;
        for (int y = 500; y <= 650; y += 10) {
            int off = y * fw * 4;
            for (int x = 55; x <= 130; x += 10) {
                int i = off + x * 4;
                br += (px[i] & 0xFF);
                bg += (px[i + 1] & 0xFF);
                bb += (px[i + 2] & 0xFF);
                bn++;
            }
        }
        int abr = (int) (br / bn), abg = (int) (bg / bn), abb = (int) (bb / bn);
        if (abr >= 45 || abg >= 45 || abb >= 45) return false;

        long gr = 0, gg = 0, gb = 0;
        int gn = 0;
        for (int y = 705; y <= 770; y += 5) {
            int off = y * fw * 4;
            for (int x = 220; x <= 500; x += 15) {
                int i = off + x * 4;
                gr += (px[i] & 0xFF);
                gg += (px[i + 1] & 0xFF);
                gb += (px[i + 2] & 0xFF);
                gn++;
            }
        }
        int agr = (int) (gr / gn), agg = (int) (gg / gn), agb = (int) (gb / gn);
        return agr >= 190 && agg >= 190 && agb >= 190 && Math.abs(agr - agb) <= 15;
    }

    // 重置激活弹窗右上角蓝色返回按钮 (648, 348)
    public static boolean isPopupOpen(RootController.RawFrame f) {
        if (!isReferenceFrame(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        long rSum = 0, bSum = 0;
        int n = 0;
        for (int y = 338; y <= 358; y += 2) {
            int off = y * fw * 4;
            for (int x = 638; x <= 658; x += 2) {
                int i = off + x * 4;
                rSum += (px[i] & 0xFF);
                bSum += (px[i + 2] & 0xFF);
                n++;
            }
        }
        int r = (int) (rSum / n);
        int b = (int) (bSum / n);
        // 余额不足时按钮可能变灰，按弹窗背景判定弹窗是否存在。
        if (b < 170 || b - r < 100) return false;
        int dark = 0;
        for (int y = 518; y < 560; y += 4) {
            for (int x = 100; x < 615; x += 4) {
                int i = (y * fw + x) * 4;
                if ((px[i] & 255) < 70 && (px[i + 1] & 255) < 60 && (px[i + 2] & 255) < 60) dark++;
            }
        }
        return dark >= 900;
    }

    // 棕色「继续重置」按钮和两项费用的绿色/黄色文字需同时可见。
    public static boolean canContinueRoll(RootController.RawFrame f) {
        if (!isPopupOpen(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        int brown = 0;
        for (int y = 600; y <= 606; y += 2) {
            for (int x = 420; x <= 514; x += 2) {
                int i = (y * fw + x) * 4;
                if ((px[i] & 255) - (px[i + 2] & 255) >= 95) brown++;
            }
        }
        int green = 0, yellow = 0;
        for (int y = 518; y < 560; y += 2) {
            for (int x = 272; x <= 500; x += 2) {
                int i = (y * fw + x) * 4;
                if ((px[i + 1] & 255) <= 180 || (px[i + 2] & 255) >= 100) continue;
                if (x < 310 && (px[i] & 255) < 100) green++;
                if (x >= 410 && (px[i] & 255) > 180) yellow++;
            }
        }
        return brown >= 100 && green >= 15 && yellow >= 60;
    }

    // 弹窗「保存属性」按钮启用状态检测 (灰色=未刷新，棕色=已有可保存属性)
    public static boolean isSaveButtonEnabled(RootController.RawFrame f) {
        if (!isPopupOpen(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        long rSum = 0, bSum = 0;
        int n = 0;
        for (int y = 602; y <= 612; y += 2) {
            int off = y * fw * 4;
            for (int x = 180; x <= 210; x += 2) {
                int i = off + x * 4;
                rSum += (px[i] & 0xFF);
                bSum += (px[i + 2] & 0xFF);
                n++;
            }
        }
        int r = (int) (rSum / n);
        int b = (int) (bSum / n);
        return (r - b) >= 40;
    }

    // 「选择英雄」页右上角蓝色返回按钮 (670, 174)
    public static boolean isHeroSelectBackButtonVisible(RootController.RawFrame f) {
        if (!isReferenceFrame(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        long rSum = 0, bSum = 0;
        int bluePx = 0, n = 0;
        for (int y = 156; y <= 192; y += 2) {
            int off = y * fw * 4;
            for (int x = 652; x <= 688; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF;
                int b = px[i + 2] & 0xFF;
                rSum += r;
                bSum += b;
                if (b >= 150 && (b - r) >= 90) bluePx++;
                n++;
            }
        }
        int r = (int) (rSum / n);
        int b = (int) (bSum / n);
        return (b >= 160 && (b - r) >= 100 && bluePx >= 180);
    }

    // 场外激活左侧静态罗马数字徽章 (I..VI, x=70..112, y=781..807, step=2, 22x14=308位)
    // 完全静态不受紫框英雄流光动画干扰
    private static final String[] SLOT_ROMAN_MASKS = {
            "00011101111111100000000001100001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000001010000000000000000011111110000000",
            "00000000000000000000000001111110000111110000000011110000001110000000001110000000111000000000111000000011100000000011100000001110000000001110000000111000000000111000000011100000000011100000001110000000001110000000111000000000111000000011100000000011100000001110000000001101000000111100000000000000000000000000",
            "00000000000000000000000111111011111101111100000111000111100011100000011100011110001110000001110001110000111000000111000111000011100000011100011100001110000001110001110000111000000111000011000011100000011100001100001110000001110000110000111000000101000111100000010000000000000000000000000000000000000000000000",
            "01111110111110001111100011110001111000111100001111000111100011110000111100001110001110000011110000111101111000001111000011110111000000111100000111111100000011110000011111110000000111000000111110000000011100000011111000000001110000000111100000000001000000011100000000100110000001110000000000000000000000000000",
            "00111111100001111110000001111100000011110000000011110000011110000000001111100001111000000000011110000111000000000001111100111100000000000011110011110000000000000111111110000000000000011111111000000000000000111111000000000000000011111000000000000000000101100000000000000000011100000000000000000000110000000000",
            "11111100111111111111000111110001111001111100001111000111000011110000111100111100001110000001110011110000111000000111101110000011100000001111111000001110000000111111100000111000000011111100000011100000000111110000001110000000011110000000111000000000111000000000110000000011000000011011000000000000000000000000"
    };

    // 通过左侧静态罗马数字徽章 (I..VI) 判断当前选中的槽位 (1..6)，彻底避免紫框流光动画误判
    public static int getSelectedSlot(RootController.RawFrame f) {
        if (!isReferenceFrame(f) || isHeroSelectBackButtonVisible(f)) return 0;
        int fw = f.width;
        byte[] px = f.rgba;

        // 先校验红色圆底徽章是否存在，避免非助战页面误识别
        int redCnt = 0;
        for (int y = 775; y <= 815; y += 2) {
            int off = y * fw * 4;
            for (int x = 66; x <= 116; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF;
                int g = px[i + 1] & 0xFF;
                if (r > 120 && (r - g) > 35) redCnt++;
            }
        }
        if (redCnt < 220) return 0;

        char[] bits = new char[308];
        int idx = 0;
        for (int y = 781; y <= 807; y += 2) {
            int off = y * fw * 4;
            for (int x = 70; x <= 112; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF;
                int g = px[i + 1] & 0xFF;
                int b = px[i + 2] & 0xFF;
                bits[idx++] = (r > 190 && g > 170 && b > 170) ? '1' : '0';
            }
        }

        int bestIdx = -1;
        int bestSame = -1;
        int secondSame = -1;
        for (int s = 0; s < 6; s++) {
            String mask = SLOT_ROMAN_MASKS[s];
            int same = 0;
            for (int k = 0; k < 308; k++) {
                if (bits[k] == mask.charAt(k)) same++;
            }
            if (same > bestSame) {
                secondSame = bestSame;
                bestSame = same;
                bestIdx = s;
            } else if (same > secondSame) {
                secondSame = same;
            }
        }
        // 正常匹配为 308/308 (100%)，次高 <= 230 (74.7%)
        if (bestIdx >= 0 && bestSame >= 265 && (bestSame - secondSame) >= 30) {
            return bestIdx + 1;
        }
        return 0;
    }

    // 战斗界面左下角最高倍速「X9」/「X12」金色精灵模板 (ref x=56..100 step=2, y=1217..1255 step=3, 23x13=299位)
    private static final String BATTLE_SPEED_X9_MASK =
            "00000000000000000000000000001111110000000000000001111111111100000000001111111111111100000000011111111111111100000001111111101111111000000011111110011111110000000111111111111111100000000111111111111111000000000011111111111100000000000011111111110000000000000001111111100000000000000011111110000000000";
    private static final String BATTLE_SPEED_X12_MASK =
            "00000000000000000000000100011111111100000000001100111111111100000000011000000011111000000000110000000011110000000001100000001111100000000011000000111110000000000110000011111100000000001100001111110000000000011000111111000000000000110011111000000000000001100111111111100000000010001111111111000000000";

    // 检测战斗界面左下角「X」倍速按钮是否可见（左侧 X 区域 ref x=16..54, y=1218..1255 金色像素计数）
    public static boolean hasBattleSpeedButton(RootController.RawFrame f) {
        if (!isReferenceFrame(f)) return false;
        int fw = f.width;
        byte[] px = f.rgba;
        int goldCnt = 0;
        for (int y = 1218; y <= 1255; y += 3) {
            int off = y * fw * 4;
            for (int x = 16; x <= 54; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 200 && g > 130 && b < 110) goldCnt++;
            }
        }
        return goldCnt >= 45;
    }

    private static int matchBattleSpeedMask(RootController.RawFrame f, String mask) {
        int fw = f.width;
        byte[] px = f.rgba;
        int same = 0;
        int idx = 0;
        for (int y = 1217; y <= 1255; y += 3) {
            int off = y * fw * 4;
            for (int x = 56; x <= 100; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                char bit = (r > 200 && g > 130 && b < 110) ? '1' : '0';
                if (bit == mask.charAt(idx)) same++;
                idx++;
            }
        }
        return same;
    }

    // 精准判定战斗左下角倍速是否已切至高倍速 X9 或 X12 (X9=99.3%, X12=100%, 其他 <=84.9%)
    public static boolean isBattleSpeedX9(RootController.RawFrame f) {
        if (!hasBattleSpeedButton(f)) return false;
        return matchBattleSpeedMask(f, BATTLE_SPEED_X9_MASK) >= 272;
    }

    public static boolean isBattleSpeedX12(RootController.RawFrame f) {
        if (!hasBattleSpeedButton(f)) return false;
        return matchBattleSpeedMask(f, BATTLE_SPEED_X12_MASK) >= 272;
    }

    public static boolean isBattleSpeedHigh(RootController.RawFrame f) {
        if (!hasBattleSpeedButton(f)) return false;
        return matchBattleSpeedMask(f, BATTLE_SPEED_X12_MASK) >= 272
                || matchBattleSpeedMask(f, BATTLE_SPEED_X9_MASK) >= 272;
    }

    public static String saveRawPng(RootController.RawFrame f, File dir, String fileName) {
        try {
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, fileName);
            int[] pixels = new int[f.width * f.height];
            byte[] src = f.rgba;
            for (int i = 0, p = 0; p < pixels.length; p++, i += 4) {
                pixels[p] = Color.rgb(src[i] & 0xFF, src[i + 1] & 0xFF, src[i + 2] & 0xFF);
            }
            Bitmap bmp = Bitmap.createBitmap(pixels, f.width, f.height, Bitmap.Config.ARGB_8888);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)) return "";
            } finally {
                bmp.recycle();
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            return "";
        }
    }
}
