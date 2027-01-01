package uk.ciyun.sanasolver;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.util.concurrent.Executors;

/**
 * 無障礙截圖（1.0.7 追加）：使用者在系統設定啟用一次後長期有效，
 * 懸浮窗截圖走 AccessibilityService.takeScreenshot（Android 11+），
 * 不再需要 MediaProjection 每次授權；MediaProjection 保留為備援。
 *
 * 隱私：本服務只在使用者按「識別」時截一幀做離線 OCR，
 * 不讀取畫面內容（canRetrieveWindowContent=false）、不收集/不上傳資料。
 * 截圖有系統頻率限制，這裡再加 1 秒冷卻避免連按被系統拒絕。
 */
public class ScreenshotAccessibilityService extends AccessibilityService {

    private static volatile ScreenshotAccessibilityService instance;
    private static volatile long lastShotTime = 0;

    public static boolean isAvailable() {
        return Build.VERSION.SDK_INT >= 30 && instance != null;
    }

    /** 截一幀；失敗回 null（未啟用/冷卻中/系統拒絕）。 */
    public static void capture(CaptureService.FrameCallback cb) {
        ScreenshotAccessibilityService s = instance;
        if (s == null || Build.VERSION.SDK_INT < 30) {
            cb.onFrame(null);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastShotTime < 1000) {
            cb.onFrame(null);
            return;
        }
        lastShotTime = now;
        try {
            s.takeScreenshot(Display.DEFAULT_DISPLAY,
                    Executors.newSingleThreadExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            Bitmap copy = null;
                            HardwareBuffer buffer = null;
                            try {
                                buffer = result.getHardwareBuffer();
                                Bitmap hw = Bitmap.wrapHardwareBuffer(
                                        buffer, result.getColorSpace());
                                if (hw != null) {
                                    copy = hw.copy(Bitmap.Config.ARGB_8888, false);
                                    hw.recycle();
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                if (buffer != null) {
                                    try { buffer.close(); } catch (Throwable ignored) {}
                                }
                            }
                            Bitmap out = copy;
                            new Handler(Looper.getMainLooper())
                                    .post(() -> cb.onFrame(out));
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            new Handler(Looper.getMainLooper())
                                    .post(() -> cb.onFrame(null));
                        }
                    });
        } catch (Throwable t) {
            cb.onFrame(null);
        }
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        CaptureService.notifyCaptureMethodChanged();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不處理任何事件：只用 takeScreenshot，不讀畫面內容
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        CaptureService.notifyCaptureMethodChanged();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        CaptureService.notifyCaptureMethodChanged();
        super.onDestroy();
    }
}
