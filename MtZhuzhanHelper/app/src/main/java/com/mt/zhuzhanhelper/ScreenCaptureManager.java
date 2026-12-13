package com.mt.zhuzhanhelper;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.SystemClock;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/**
 * 免 ROOT 屏幕采集管理器：基于 MediaProjection + VirtualDisplay + ImageReader，
 * 在后台线程持续缓存最新一帧 RGBA 画面，避免静态页面 acquireLatestImage() 返回 null。
 */
public class ScreenCaptureManager {
    private static final ScreenCaptureManager INSTANCE = new ScreenCaptureManager();

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private volatile ImageReader imageReader;
    private volatile long generation;
    private static final long FRAME_VALID_MS = 2500;
    private byte[] spare;
    private HandlerThread captureThread;
    private Handler captureHandler;

    private int screenWidth;
    private int screenHeight;
    private int screenDensity;

    private final Object frameLock = new Object();
    private byte[] latestRgba;
    private int latestW;
    private int latestH;
    private long latestTimestampMs;

    public static ScreenCaptureManager getInstance() {
        return INSTANCE;
    }

    public synchronized boolean isReady() {
        return mediaProjection != null && virtualDisplay != null && imageReader != null;
    }

    public synchronized long activeSession() {
        return isReady() ? generation : 0;
    }

    public synchronized boolean matchesDisplay(Context context) {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = context.getSystemService(WindowManager.class);
        if (wm == null || !isReady()) return false;
        wm.getDefaultDisplay().getRealMetrics(dm);
        return screenWidth == dm.widthPixels && screenHeight == dm.heightPixels;
    }

    public synchronized int getScreenWidth() {
        return screenWidth;
    }

    public synchronized int getScreenHeight() {
        return screenHeight;
    }

    public synchronized boolean start(Context context, int resultCode, Intent data) {
        stop();
        try {
            Context appCtx = context.getApplicationContext();
            MediaProjectionManager mpm = (MediaProjectionManager)
                    appCtx.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) return false;

            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(dm);
            } else {
                dm = appCtx.getResources().getDisplayMetrics();
            }
            screenWidth = dm.widthPixels;
            screenHeight = dm.heightPixels;
            screenDensity = dm.densityDpi;
            if (screenWidth <= 0 || screenHeight <= screenWidth) return false;

            captureThread = new HandlerThread("MtScreenCapture");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());

            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) {
                stop();
                return false;
            }
            long id = generation;
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    synchronized (ScreenCaptureManager.this) {
                        if (id == generation) stop();
                    }
                }

                @Override
                public void onCapturedContentResize(int width, int height) {
                    synchronized (ScreenCaptureManager.this) {
                        if (id == generation && (width != screenWidth || height != screenHeight)) stop();
                    }
                }
            }, captureHandler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            imageReader.setOnImageAvailableListener(this::drainLatestImage, captureHandler);

            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "MtZhuzhanCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
            if (virtualDisplay == null) {
                stop();
                return false;
            }
            return true;
        } catch (Exception e) {
            stop();
            return false;
        }
    }

    // 只有采集线程可以从 ImageReader 取图。调用者只读取已完整发布的帧。
    private void drainLatestImage(ImageReader reader) {
        if (reader != imageReader) return;
        try (Image img = reader.acquireLatestImage()) {
            if (img == null) return;
            int w = img.getWidth(), h = img.getHeight();
            Image.Plane p = img.getPlanes()[0];
            byte[] out;
            synchronized (frameLock) {
                if (reader != imageReader) return;
                out = spare;
                spare = null;
            }
            if (out == null || out.length != w * h * 4) out = new byte[w * h * 4];
            copyRgba(p.getBuffer(), w, h, p.getPixelStride(), p.getRowStride(), out);
            synchronized (frameLock) {
                if (reader != imageReader) return;
                spare = latestRgba;
                latestRgba = out;
                latestW = w;
                latestH = h;
                latestTimestampMs = SystemClock.elapsedRealtime();
                frameLock.notifyAll();
            }
        } catch (RuntimeException failure) {
            synchronized (frameLock) {
                if (reader == imageReader) {
                    latestRgba = null;
                    frameLock.notifyAll();
                }
            }
        }
    }

    static void copyRgba(ByteBuffer data, int w, int h, int pixelStride, int rowStride, byte[] out) {
        long rowBytes = (w - 1L) * pixelStride + 4;
        if (w <= 0 || h <= 0 || pixelStride < 4 || rowStride < rowBytes
                || (h - 1L) * rowStride + rowBytes > data.remaining()
                || (long) w * h * 4 != out.length) {
            throw new IllegalArgumentException("录屏帧尺寸或行跨度异常");
        }
        int start = data.position();
        if (pixelStride == 4 && rowStride == w * 4) {
            data.get(out);
            return;
        }
        for (int row = 0; row < h; row++) {
            int offset = start + row * rowStride;
            if (pixelStride == 4) {
                data.position(offset);
                data.get(out, row * w * 4, w * 4);
            } else {
                for (int x = 0; x < w; x++) {
                    data.position(offset + x * pixelStride);
                    data.get(out, (row * w + x) * 4, 4);
                }
            }
        }
    }

    boolean hasFreshFrame(long session) {
        synchronized (frameLock) {
            return session == generation && latestRgba != null
                    && SystemClock.elapsedRealtime() - latestTimestampMs <= FRAME_VALID_MS;
        }
    }

    public RootController.RawFrame captureRawFrame(long session) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + FRAME_VALID_MS;
        synchronized (frameLock) {
            while (true) {
                if (session == 0 || session != generation || imageReader == null) {
                    throw new IllegalStateException("录屏会话已结束，请重新授权");
                }
                if (hasFreshFrame(session)) {
                    if (latestW != screenWidth || latestH != screenHeight) {
                        throw new IllegalStateException("录屏尺寸改变，请重新授权");
                    }
                    return new RootController.RawFrame(latestW, latestH, latestRgba.clone());
                }
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new IllegalStateException("未获取到新画面，请重新授权录屏");
                frameLock.wait(remaining);
            }
        }
    }

    public synchronized void stop() {
        generation++;
        ImageReader oldReader = imageReader;
        imageReader = null;
        try {
            if (virtualDisplay != null) virtualDisplay.release();
        } catch (Exception ignored) {
        }
        try {
            if (oldReader != null) oldReader.close();
        } catch (Exception ignored) {
        }
        try {
            if (mediaProjection != null) mediaProjection.stop();
        } catch (Exception ignored) {
        }
        try {
            if (captureThread != null) captureThread.quitSafely();
        } catch (Exception ignored) {
        }
        virtualDisplay = null;
        imageReader = null;
        mediaProjection = null;
        captureThread = null;
        captureHandler = null;
        synchronized (frameLock) {
            latestRgba = null;
            latestW = 0;
            latestH = 0;
            latestTimestampMs = 0;
            spare = null;
            frameLock.notifyAll();
        }
    }
}
