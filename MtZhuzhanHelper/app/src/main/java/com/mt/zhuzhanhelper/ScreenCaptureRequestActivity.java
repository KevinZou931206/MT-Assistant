package com.mt.zhuzhanhelper;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 透明录屏授权中转 Activity：支持从悬浮窗或主界面一键拉起系统 MediaProjection 授权弹窗，
 * 并在授权成功后将 token 交给前台服务 FloatingOverlayService 启动屏幕采集。
 */
public class ScreenCaptureRequestActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 2001;
    public static final String EXTRA_AUTO_START_MODE = "auto_start_mode"; // 0=none, 1=farm, 2=check

    private int autoStartMode = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        autoStartMode = getIntent().getIntExtra(EXTRA_AUTO_START_MODE, 0);
        if (savedInstanceState != null) return;
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            Toast.makeText(this, "当前设备不支持录屏取帧", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        try {
            Intent request = Build.VERSION.SDK_INT >= 34
                    ? mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
                    : mpm.createScreenCaptureIntent();
            startActivityForResult(request, REQ_MEDIA_PROJECTION);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "系统无法启动录屏授权", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, FloatingOverlayService.class);
                svc.setAction(FloatingOverlayService.ACTION_INIT_PROJECTION);
                svc.putExtra(FloatingOverlayService.EXTRA_RESULT_CODE, resultCode);
                svc.putExtra(FloatingOverlayService.EXTRA_RESULT_DATA, data);
                svc.putExtra(EXTRA_AUTO_START_MODE, autoStartMode);
                svc.putExtra("expected_mode", getIntent().getIntExtra("expected_mode", -1));
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
                    else startService(svc);
                } catch (RuntimeException failure) {
                    Toast.makeText(this, "录屏服务未能启动，请在前台重试", Toast.LENGTH_LONG).show();
                }
            } else {
                Toast.makeText(this, "未授予录屏权限，无法免 ROOT 截屏", Toast.LENGTH_SHORT).show();
            }
        }
        finish();
    }
}
