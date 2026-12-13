package com.mt.zhuzhanhelper;

import android.content.Context;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 持久化单 su 会话控制器：整个运行周期只拉起 1 次 su，
 * 所有 screencap / input tap / dumpsys / am start 全部复用同一个 su 管道，
 * 彻底消除雷电模拟器反复弹出「已授予超级用户权限」Toast 遮挡勋章的问题，同时速度大幅提升。
 */
public class RootController implements DeviceController {
    private static final String MARKER_PREFIX = "__MT_DONE_";

    private static final Pattern GAME_WINDOW = Pattern.compile(
            "(?m)^\\s*mCurrentFocus=Window\\{[^\\r\\n]*\\s" + Pattern.quote(ConfigStore.GAME_PACKAGE) + "/");
    private final File captureFile;
    private final Context context;
    private final GameViewport viewport = new GameViewport();
    private final ExecutorService outputReader = Executors.newSingleThreadExecutor();
    private boolean closed;
    private Process suProc;
    private DataOutputStream suIn;
    private BufferedReader suOut;
    private int seq = 0;

    public static class RawFrame {
        public final int width;
        public final int height;
        public final byte[] rgba;

        public RawFrame(int width, int height, byte[] rgba) {
            this.width = width;
            this.height = height;
            this.rgba = rgba;
        }
    }

    public RootController(Context context) {
        this.context = context.getApplicationContext();
        File cacheDir = this.context.getCacheDir();
        if (!cacheDir.exists()) cacheDir.mkdirs();
        this.captureFile = new File(cacheDir, "mt_cap_" + java.util.UUID.randomUUID() + ".raw");
    }

    @Override
    public synchronized boolean openSession() {
        try {
            ensureSession();
            String id = execInSession("id");
            if (id.contains("uid=0") && captureFile.createNewFile()) return true;
            close();
            return false;
        } catch (Exception e) {
            close();
            return false;
        }
    }

    @Override
    public boolean isNonRootMode() {
        return false;
    }

    @Override
    public String getModeLabel() {
        return "ROOT模式";
    }

    private synchronized void ensureSession() throws Exception {
        if (closed) throw new IOException("ROOT 会话已结束");
        if (suProc != null) {
            try {
                suProc.exitValue();
                throw new IOException("ROOT 进程已退出");
            } catch (IllegalThreadStateException alive) {
                return;
            }
        }
        ProcessBuilder pb = new ProcessBuilder("su");
        pb.redirectErrorStream(true);
        suProc = pb.start();
        suIn = new DataOutputStream(suProc.getOutputStream());
        suOut = new BufferedReader(new InputStreamReader(suProc.getInputStream()));
    }

    private synchronized String execInSession(String cmd) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        ensureSession();
        String marker = MARKER_PREFIX + (++seq) + "__";
        suIn.writeBytes(cmd + "\necho " + marker + "$?\n");
        suIn.flush();
        BufferedReader stream = suOut;
        try {
            return outputReader.submit(() -> {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = stream.readLine()) != null) {
                    if (line.startsWith(marker)) {
                        if (!line.equals(marker + "0")) throw new IOException("ROOT 命令未成功执行");
                        return sb.toString();
                    }
                    sb.append(line).append('\n');
                }
                throw new IOException("ROOT 会话意外中断");
            }).get(12, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException failure) {
            close();
            throw failure;
        }
    }

    static boolean gameFocused(String window) {
        return window != null && GAME_WINDOW.matcher(window).find();
    }

    private void checkGame() throws Exception {
        if (!gameFocused(getFocusedWindow())) throw new IllegalStateException("游戏不在前台，已停止操作");
    }

    @Override
    public synchronized void tap(int x, int y) throws Exception {
        checkGame();
        execInSession("input tap " + (int) viewport.x(x) + " " + (int) viewport.y(y));
    }

    @Override
    public synchronized void swipe(int x1, int y1, int x2, int y2, int durationMs) throws Exception {
        checkGame();
        execInSession("input swipe " + (int) viewport.x(x1) + " " + (int) viewport.y(y1) + " "
                + (int) viewport.x(x2) + " " + (int) viewport.y(y2) + " " + Math.max(80, durationMs));
    }

    @Override
    public synchronized void heldDrag(int x1, int y1, int x2, int y2, int dragMs, int holdMs) throws Exception {
        swipe(x1, y1, x2, y2, Math.max(650, dragMs + holdMs));
    }

    @Override
    public synchronized boolean inputText(String text) throws Exception {
        checkGame();
        MtAccessibilityService svc = MtAccessibilityService.getInstance();
        if (svc != null && svc.setTextInFocusedEdit(text)) {
            return true;
        }
        if (text != null && text.matches("[\\x20-\\x7E]+")) {
            execInSession("input text '" + text.replace("'", "") + "'");
            return true;
        }
        return false;
    }

    public synchronized void launchGame() throws Exception {
        execInSession("am start -n " + ConfigStore.GAME_PACKAGE + "/" + ConfigStore.GAME_ACTIVITY);
    }

    public synchronized void forceRestartGame() throws Exception {
        checkGame();
        execInSession("am force-stop " + ConfigStore.GAME_PACKAGE);
        Thread.sleep(2200);
        launchGame();
        Thread.sleep(4000);
    }

    public synchronized String getFocusedWindow() throws Exception {
        return execInSession("dumpsys window | grep 'mCurrentFocus='");
    }

    public synchronized RawFrame captureScreen() throws Exception {
        String path = captureFile.getAbsolutePath();
        execInSession("screencap > '" + path + "'");

        if (!captureFile.exists() || captureFile.length() < 16) {
            throw new RuntimeException("screencap 失败 (size=" + captureFile.length() + ")，请确认已授予 ROOT 权限");
        }
        if (captureFile.length() > 64L * 1024 * 1024) throw new IOException("录屏尺寸异常");
        int len = (int) captureFile.length();
        byte[] raw = new byte[len];
        try (FileInputStream fis = new FileInputStream(captureFile)) {
            int off = 0;
            while (off < len) {
                int r = fis.read(raw, off, len - off);
                if (r < 0) throw new IOException("截屏数据不完整");
                off += r;
            }
        }

        return viewport.normalize(decodeRaw(raw), NonRootController.cutoutTop(context));
    }

    static RawFrame decodeRaw(byte[] raw) throws IOException {
        if (raw == null || raw.length < 16) throw new IOException("截屏数据过短");
        ByteBuffer bb = ByteBuffer.wrap(raw, 0, 12).order(ByteOrder.LITTLE_ENDIAN);
        int w = bb.getInt();
        int h = bb.getInt();
        int format = bb.getInt();
        long pixels = (long) w * h;
        if (w <= 0 || h <= 0 || pixels > raw.length / 4 || (format != 1 && format != 2)) {
            throw new IOException("不支持的截屏格式或尺寸");
        }
        int expected = (int) pixels * 4;
        int headerLen = raw.length - expected;
        if (headerLen != 12 && headerLen != 16) throw new IOException("截屏数据长度异常");
        byte[] rgba = new byte[expected];
        System.arraycopy(raw, headerLen, rgba, 0, expected);
        return new RawFrame(w, h, rgba);
    }

    public synchronized void close() {
        closed = true;
        if (suProc != null) suProc.destroy();
        outputReader.shutdownNow();
        try {
            if (suIn != null) suIn.close();
        } catch (IOException ignored) {}
        // 进程退出后阻塞的 readLine 会返回，不在停止路径等待输入流锁。
        suIn = null;
        suOut = null;
        suProc = null;
        if (captureFile.exists() && !captureFile.delete()) captureFile.deleteOnExit();
    }
}
