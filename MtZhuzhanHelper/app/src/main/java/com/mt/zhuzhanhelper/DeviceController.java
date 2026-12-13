package com.mt.zhuzhanhelper;

/**
 * 统一设备控制接口：支持真机免 ROOT（无障碍 + 录屏）与模拟器 ROOT（su）两种模式。
 * 所有坐标与输出帧统一归一化到 720x1280 基准坐标系。
 */
public interface DeviceController {
    boolean openSession();
    boolean isNonRootMode();
    String getModeLabel();
    void tap(int refX, int refY) throws Exception;
    void swipe(int refX1, int refY1, int refX2, int refY2, int durationMs) throws Exception;
    void heldDrag(int refX1, int refY1, int refX2, int refY2, int dragMs, int holdMs) throws Exception;
    boolean inputText(String text) throws Exception;
    void launchGame() throws Exception;
    void forceRestartGame() throws Exception;
    String getFocusedWindow() throws Exception;
    RootController.RawFrame captureScreen() throws Exception;
    void close();
}
