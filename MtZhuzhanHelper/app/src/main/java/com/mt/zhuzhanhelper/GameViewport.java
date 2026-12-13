package com.mt.zhuzhanhelper;

/** 每次运行独享，采集和手势必须使用同一组裁剪参数。 */
final class GameViewport {
    private static final int REF_W = 720, REF_H = 1280;
    private int viewY, viewW, viewH;

    float x(int x) {
        return map(x, REF_W, viewW);
    }

    float y(int y) {
        return viewY + map(y, REF_H, viewH);
    }

    private static float map(int coordinate, int reference, int size) {
        if (size <= 0) throw new IllegalStateException("请先采集画面再操作");
        if (coordinate < 0 || coordinate >= reference) throw new IllegalArgumentException("操作坐标超出游戏画布");
        return (coordinate + 0.5f) * size / reference;
    }

    /**
     * 将任意竖屏分辨率画面归一化到 720x1280，并自动剔除全面屏游戏上下纯黑边（若有）。
     */
    RootController.RawFrame normalize(RootController.RawFrame src, int cutout) {
        int sw = src.width;
        int sh = src.height;
        if (sw <= 0 || sh <= sw || src.rgba == null || sw * (long) sh * 4 != src.rgba.length) {
            throw new IllegalArgumentException("无效的竖屏 RGBA 帧");
        }

        if (sw == REF_W && sh == REF_H) {
            viewY = 0;
            viewW = REF_W;
            viewH = REF_H;
            return src;
        }

        // 豆豆MT 在全面屏（如 720x1560 / 1080x2340, 高宽比 > 16:9）上的实际渲染布局：
        // 顶部为刘海黑条 (notchTop)，下方剩余区域居中绘制严格 9:16 游戏画布 (sw x sw*16/9)，
        // 上下多出的区域填充棕色木纹装饰条与底部 LOCOJOY 装饰条（并非纯黑边）。
        int top = 0;
        int cropH = sh;
        int expected16x9H = Math.round(sw * 16f / 9f);
        if (sh > expected16x9H + 16) {
            int notchTop = cutout > 0 && cutout <= sh - expected16x9H
                    ? cutout : detectTopNotchHeight(src.rgba, sw, sh, sh - expected16x9H);
            int usableH = sh - notchTop;
            if (usableH >= expected16x9H) {
                top = notchTop + (usableH - expected16x9H) / 2;
                cropH = expected16x9H;
            }
        }
        int bottom = top + cropH;

        viewY = top;
        viewW = sw;
        viewH = cropH;

        // 零缩放快速路径：例如从 y=175 复制 1280 行
        if (sw == REF_W && cropH == REF_H) {
            byte[] out = new byte[REF_W * REF_H * 4];
            System.arraycopy(src.rgba, top * sw * 4, out, 0, out.length);
            return new RootController.RawFrame(REF_W, REF_H, out);
        }

        // 通用缩放路径：直接 RGBA 采样到 720x1280，避免每帧分配大 Bitmap 引起 GC 抖动
        byte[] dst = new byte[REF_W * REF_H * 4];
        byte[] srgba = src.rgba;
        int[] xMap = new int[REF_W];
        for (int dx = 0; dx < REF_W; dx++) {
            int sx = (int) (((dx + 0.5) * sw) / REF_W);
            if (sx >= sw) sx = sw - 1;
            xMap[dx] = sx * 4;
        }
        for (int dy = 0; dy < REF_H; dy++) {
            int sy = top + (int) (((dy + 0.5) * cropH) / REF_H);
            if (sy >= bottom) sy = bottom - 1;
            int srcRowOff = sy * sw * 4;
            int dstRowOff = dy * REF_W * 4;
            for (int dx = 0; dx < REF_W; dx++) {
                int si = srcRowOff + xMap[dx];
                int di = dstRowOff + dx * 4;
                dst[di] = srgba[si];
                dst[di + 1] = srgba[si + 1];
                dst[di + 2] = srgba[si + 2];
                dst[di + 3] = srgba[si + 3];
            }
        }
        return new RootController.RawFrame(REF_W, REF_H, dst);
    }

    private int detectTopNotchHeight(byte[] rgba, int sw, int sh, int maxExcess) {
        // 其次扫描顶部纯黑刘海行（RGB <= 6）
        int limit = Math.min(maxExcess, sh / 6);
        int t = 0;
        while (t < limit && isBlackRow(rgba, sw, t)) {
            t++;
        }
        if (t > 0 && t < limit) return t;
        return 0;
    }

    private static boolean isBlackRow(byte[] rgba, int w, int y) {
        int off = y * w * 4;
        int xStart = w / 6;
        int xEnd = w - w / 6;
        int step = Math.max(4, w / 36);
        for (int x = xStart; x < xEnd; x += step) {
            int i = off + x * 4;
            int r = rgba[i] & 0xFF;
            int g = rgba[i + 1] & 0xFF;
            int b = rgba[i + 2] & 0xFF;
            if (r > 6 || g > 6 || b > 6) return false;
        }
        return true;
    }

}
