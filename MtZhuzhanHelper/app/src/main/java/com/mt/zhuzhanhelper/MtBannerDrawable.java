package com.mt.zhuzhanhelper;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Original key art and a four-column transparent icon sheet. The title and the live count remain native, accessible text. */
final class MtBannerDrawable extends Drawable {
    private final Resources resources;
    private final int mode;
    private final float dp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect source = new Rect();
    private final RectF poster = new RectF();
    private final RectF hero = new RectF();
    private final Rect icon = new Rect();
    private final RectF frame = new RectF();
    private final Path clip = new Path();
    private final Path rays = new Path();
    private Bitmap image;
    private Bitmap mascot;
    private Shader shade;
    private Shader trim;
    private int opacity = 255;

    MtBannerDrawable(Resources resources, int mode) {
        this.resources = resources;
        this.mode = mode;
        dp = resources.getDisplayMetrics().density;
    }

    private Bitmap load(int id, int sample) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeResource(resources, id, options);
    }

    private void prepareArtwork() {
        image = load(R.drawable.mt_sky, 2);
        source.set(0, 0, image.getWidth(), image.getHeight());
        if (mode != DailyConfig.MODE_ZHUZHAN) {
            mascot = load(R.drawable.mt_modes, 2);
            int slot = mode == DailyConfig.MODE_DAILY ? 1
                    : mode == DailyConfig.MODE_GUILD_ENERGY ? 2 : 3;
            int width = mascot.getWidth();
            icon.set(width * slot / 4, 0, width * (slot + 1) / 4, mascot.getHeight());
        }
        layoutArtwork();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        if (image != null) layoutArtwork();
    }

    private void layoutArtwork() {
        float w = getBounds().width(), h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        // The warrior stays on the right. Other modes show their own emblem against sky.
        float width = h * source.width() / source.height();
        if (mascot == null) {
            poster.set(w - width, 0, w, h);
        } else {
            width = Math.max(width * 1.6f, w * 1.4f);
            float top = (h - width * source.height() / source.width()) * .45f;
            poster.set(w * .46f, top, w * .46f + width, h - top);
            float size = Math.min(h * 1.40f, w * .46f);
            float center = w * .79f;
            float half = size * icon.width() / icon.height() / 2;
            hero.set(center - half, (h - size) / 2, center + half, (h + size) / 2);
        }
        float edge = .43f * w;
        float end = .665f * w;
        shade = new LinearGradient(0, 0, end, 0,
                new int[]{0xFF691C16, 0xFF942A17, 0xFFAC3519, 0x00BE4219},
                new float[]{0f, edge * .69f / end, edge / end, 1f}, Shader.TileMode.CLAMP);
        trim = new LinearGradient(0, 0, 0, h,
                new int[]{0xFFFFE59B, 0xFFBF792D, 0xFFF4B854}, null, Shader.TileMode.CLAMP);
        clip.rewind();
        clip.addRoundRect(0, 0, w, h, dp * 12, dp * 12, Path.Direction.CW);
        frame.set(dp, dp, w - dp, h - dp);
        rays.rewind();
        for (int i = 0; i < 8; i++) {
            rays.moveTo(end - width * .07f, h * .5f);
            rays.lineTo(0, h * (.44f * i - 1.1f));
            rays.lineTo(0, h * (.44f * i - .99f));
            rays.close();
        }
    }

    @Override public void draw(Canvas canvas) {
        if (getBounds().isEmpty()) return;
        if (image == null) prepareArtwork();
        int saved = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.clipPath(clip);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(opacity);
        canvas.drawBitmap(image, source, poster, paint);
        paint.setShader(shade);
        canvas.drawPaint(paint);
        paint.setShader(null);
        paint.setColor(0xFFFFD766);
        paint.setAlpha(opacity / 12);
        canvas.drawPath(rays, paint);
        paint.setAlpha(opacity);
        if (mascot != null) canvas.drawBitmap(mascot, icon, hero, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * dp);
        paint.setShader(trim);
        canvas.drawRoundRect(frame, dp * 11, dp * 11, paint);
        paint.setShader(null);
        canvas.restoreToCount(saved);
    }

    @Override public void setAlpha(int alpha) {
        opacity = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
