package uk.ciyun.sanasolver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 螢幕擷取前景服務：持有 MediaProjection 與 VirtualDisplay，
 * 懸浮窗按「截圖識別」時從 ImageReader 取最新一幀。
 *
 * 1.0.7 權限狀態以實際可用為準：
 * - Android 14+ 授權 token 單次使用；選「單一 App」時切換 App／投影停止
 *   後 token 即失效，MediaProjection.Callback.onStop 觸發。
 * - 舊版 isRunning 只看 instance/projection 物件還在，onStop 後要等
 *   onDestroy 才清，主畫面也沒收到通知刷新，於是主程式誤以為還有權限、
 *   懸浮窗卻截不到圖，兩邊狀態不一致。
 * - 現在 authorized 旗標只在投影真的建立成功時為 true，onStop／截圖
 *   無新幀／resize 失敗立刻失效並通知主畫面與懸浮窗同步；不寫入
 *   SharedPreferences，重啟 App 一律未授權（除非本服務還活著）。
 */
public class CaptureService extends Service {

    public interface FrameCallback {
        void onFrame(Bitmap bitmap); // null 表示擷取失敗（多半授權已失效）
    }

    /** 授權狀態變化通知（主畫面卡片與懸浮窗警告同步用）。 */
    public interface StateListener {
        void onCaptureStateChanged(boolean authorized);
    }

    private static final List<StateListener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile CaptureService instance;
    private static volatile boolean authorized = false;
    private static volatile String lastInvalidReason = null;

    public static void addStateListener(StateListener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeStateListener(StateListener l) {
        LISTENERS.remove(l);
    }

    /** 無障礙服務啟用/停用時通知 UI 同步（截圖方式改變）。 */
    public static void notifyCaptureMethodChanged() {
        notifyStateChanged();
    }

    /** 是否有任一可用截圖方式（無障礙優先，MediaProjection 備援）。 */
    public static boolean hasCaptureMethod() {
        return ScreenshotAccessibilityService.isAvailable() || isRunning();
    }

    private static void notifyStateChanged() {
        boolean a = hasCaptureMethod();
        new Handler(Looper.getMainLooper()).post(() -> {
            for (StateListener l : LISTENERS) {
                try { l.onCaptureStateChanged(a); } catch (Throwable ignored) {}
            }
        });
    }

    /** 實際可用才算已授權：服務活著、投影未停、VirtualDisplay 還在。 */
    public static boolean isRunning() {
        CaptureService s = instance;
        return authorized && s != null && s.projection != null
                && s.virtualDisplay != null;
    }

    public static String lastInvalidReason() {
        return lastInvalidReason;
    }

    public static void capture(FrameCallback cb) {
        // 無障礙截圖優先（啟用一次長期有效）；失敗且 MediaProjection
        // 還在就自動改走備援，兩者都沒有才回失敗。
        if (ScreenshotAccessibilityService.isAvailable()) {
            ScreenshotAccessibilityService.capture(bitmap -> {
                if (bitmap != null) {
                    cb.onFrame(bitmap);
                } else if (isRunning() && instance != null) {
                    instance.captureFrame(cb);
                } else {
                    cb.onFrame(null);
                }
            });
            return;
        }
        CaptureService s = instance;
        if (s == null || !isRunning()) {
            cb.onFrame(null);
            return;
        }
        s.captureFrame(cb);
    }

    private volatile MediaProjection projection;
    private volatile VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread thread;
    private Handler handler;
    private volatile Bitmap latestFrame;
    private volatile long latestFrameTime = 0;
    private int captureWidth, captureHeight, captureDpi;
    /** 每次新授權遞增，舊投影的 callback／幀／截圖請求一律忽略。 */
    private volatile int generation = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            invalidate("服務被系統回收", true);
            stopSelf();
            return START_NOT_STICKY;
        }
        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data;
        if (Build.VERSION.SDK_INT >= 33) {
            data = intent.getParcelableExtra("data", Intent.class);
        } else {
            @SuppressWarnings("deprecation")
            Intent d = intent.getParcelableExtra("data");
            data = d;
        }
        if (data == null) {
            invalidate("未取得授權資料", true);
            stopSelf();
            return START_NOT_STICKY;
        }

        // 重新授權時先清掉舊投影，避免舊 callback 之後把新授權一起停掉
        final int gen = ++generation;
        cleanupProjection(false);
        authorized = false;

        try {
            startForegroundWithNotification();
        } catch (Throwable t) {
            invalidate("前景服務啟動失敗：" + t.getMessage(), true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (thread == null) {
            thread = new HandlerThread("sana-capture");
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        MediaProjection proj;
        try {
            proj = mpm.getMediaProjection(resultCode, data);
        } catch (Throwable t) {
            invalidate("授權 token 無效：" + t.getMessage(), true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (proj == null) {
            invalidate("未取得投影", true);
            stopSelf();
            return START_NOT_STICKY;
        }
        projection = proj;
        // Callback 必須在 createVirtualDisplay 前註冊（Android 14+ 強制），
        // 且只認自己這一代的投影，舊投影 onStop 不影響新授權。
        proj.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                if (gen != generation || projection != proj) return;
                // 單一 App 授權切換 App／系統停止投影都會走到這裡：
                // 立刻清狀態並通知兩邊 UI，不要等 onDestroy。
                invalidate("投影已停止（單一 App 授權切換畫面後會失效）", true);
                stopSelf();
            }
        }, handler);

        try {
            DisplayMetrics metrics = currentMetrics();
            captureWidth = metrics.widthPixels;
            captureHeight = metrics.heightPixels;
            captureDpi = metrics.densityDpi;
            latestFrame = null;
            latestFrameTime = 0;
            createReaderAndDisplay(gen, captureWidth, captureHeight, captureDpi);
            if (virtualDisplay == null) {
                throw new IllegalStateException("VirtualDisplay 建立失敗");
            }
        } catch (Throwable t) {
            invalidate("擷取畫面建立失敗：" + t.getMessage(), true);
            stopSelf();
            return START_NOT_STICKY;
        }

        instance = this;
        authorized = true;
        lastInvalidReason = null;
        notifyStateChanged();
        return START_NOT_STICKY;
    }

    /**
     * 授權失效：立刻清旗標與資源、通知主畫面與懸浮窗。
     * stopProjection=false 時不主動 stop（onStop 進來時投影已停）。
     */
    private void invalidate(String reason, boolean stopProjection) {
        boolean wasAuthorized = authorized;
        authorized = false;
        lastInvalidReason = reason;
        cleanupProjection(stopProjection);
        if (instance == this) instance = null;
        if (wasAuthorized || true) notifyStateChanged();
    }

    /** 釋放 VirtualDisplay／ImageReader／投影並清最新幀（不動 thread）。 */
    private void cleanupProjection(boolean stopProjection) {
        VirtualDisplay vd = virtualDisplay;
        virtualDisplay = null;
        if (vd != null) {
            try { vd.release(); } catch (Throwable ignored) {}
        }
        ImageReader reader = imageReader;
        imageReader = null;
        if (reader != null) {
            try { reader.close(); } catch (Throwable ignored) {}
        }
        MediaProjection proj = projection;
        projection = null;
        if (proj != null && stopProjection) {
            try { proj.stop(); } catch (Throwable ignored) {}
        }
        Bitmap old = latestFrame;
        latestFrame = null;
        latestFrameTime = 0;
        if (old != null) {
            try { old.recycle(); } catch (Throwable ignored) {}
        }
    }

    private DisplayMetrics currentMetrics() {
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(metrics);
        return metrics;
    }

    private void createReaderAndDisplay(int gen, int width, int height, int dpi) {
        ImageReader reader = ImageReader.newInstance(
                width, height, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            if (gen != generation || !authorized) return;
            Image image = null;
            try {
                image = r.acquireLatestImage();
                if (image == null) return;
                if (image.getWidth() != captureWidth
                        || image.getHeight() != captureHeight) return;
                Bitmap bmp = imageToBitmap(image, captureWidth, captureHeight);
                if (bmp != null) {
                    Bitmap old = latestFrame;
                    latestFrame = bmp;
                    latestFrameTime = SystemClock.elapsedRealtime();
                    if (old != null && old != bmp) old.recycle();
                }
            } catch (Exception ignored) {
            } finally {
                if (image != null) image.close();
            }
        }, handler);
        imageReader = reader;
        if (virtualDisplay == null) {
            virtualDisplay = projection.createVirtualDisplay(
                    "sana-solver-capture", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, handler);
        } else {
            virtualDisplay.resize(width, height, dpi);
            virtualDisplay.setSurface(reader.getSurface());
        }
    }

    /**
     * 方向/解析度變了就重建擷取尺寸。授權常在直向主畫面取得，
     * 進橫向遊戲後若不 resize，畫面會被旋轉塞進直向框，OCR 讀不到小字。
     * 單一 App 授權下 resize 可能失敗或觸發投影停止：失敗直接拋出，
     * 由 captureFrame 走失效＋重新授權提示，不再吞例外假裝沒事。
     * 回傳 true 表示有重建（需等新幀）。
     */
    private boolean ensureCurrentSize(int gen) {
        DisplayMetrics m = currentMetrics();
        if (m.widthPixels == captureWidth && m.heightPixels == captureHeight) {
            return false;
        }
        captureWidth = m.widthPixels;
        captureHeight = m.heightPixels;
        captureDpi = m.densityDpi;
        latestFrameTime = 0;
        Bitmap oldFrame = latestFrame;
        latestFrame = null; // 舊方向的幀不能用
        if (oldFrame != null) {
            try { oldFrame.recycle(); } catch (Throwable ignored) {}
        }
        ImageReader old = imageReader;
        createReaderAndDisplay(gen, captureWidth, captureHeight, captureDpi);
        if (old != null && old != imageReader) old.close();
        if (virtualDisplay == null) {
            throw new IllegalStateException("resize 後 VirtualDisplay 不存在");
        }
        return true;
    }

    private Bitmap imageToBitmap(Image image, int width, int height) {
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer buffer = planes[0].getBuffer();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int rowPadding = rowStride - pixelStride * width;
        Bitmap bmp = Bitmap.createBitmap(
                width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
        bmp.copyPixelsFromBuffer(buffer);
        if (rowPadding == 0) return bmp;
        Bitmap cropped = Bitmap.createBitmap(bmp, 0, 0, width, height);
        bmp.recycle();
        return cropped;
    }

    private void captureFrame(FrameCallback cb) {
        // 等「懸浮窗隱藏後」的新幀，避免截到面板還擋著紀錄的舊畫面。
        // 1.0.7：等不到新幀不再回退舊幀——單一 App 授權失效時畫面會凍結，
        // 回退舊幀只會 OCR 到過期紀錄；無新幀就判定授權失效請重新授權。
        final int gen = generation;
        final long requestTime = SystemClock.elapsedRealtime();
        Handler h = handler;
        if (h == null || !isRunning()) {
            cb.onFrame(null);
            return;
        }
        h.post(() -> {
            boolean resized = false;
            try {
                resized = ensureCurrentSize(gen);
            } catch (Throwable t) {
                if (gen == generation) {
                    invalidate("擷取尺寸調整失敗（可能為單一 App 授權）："
                            + t.getMessage(), true);
                    stopSelf();
                }
                new Handler(Looper.getMainLooper()).post(() -> cb.onFrame(null));
                return;
            }
            final long deadline = requestTime + (resized ? 3000 : 1500);
            h.post(new Runnable() {
                @Override
                public void run() {
                    if (gen != generation || !authorized) {
                        new Handler(Looper.getMainLooper())
                                .post(() -> cb.onFrame(null));
                        return;
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (latestFrameTime > requestTime && latestFrame != null) {
                        Bitmap copy = latestFrame.copy(
                                Bitmap.Config.ARGB_8888, false);
                        new Handler(Looper.getMainLooper())
                                .post(() -> cb.onFrame(copy));
                    } else if (now >= deadline) {
                        // 無新幀：token 失效／單一 App 已切走／投影凍結
                        invalidate("截圖無新幀，螢幕擷取可能已失效", true);
                        stopSelf();
                        new Handler(Looper.getMainLooper())
                                .post(() -> cb.onFrame(null));
                    } else {
                        h.postDelayed(this, 80);
                    }
                }
            });
        });
    }

    private void startForegroundWithNotification() {
        String channelId = "sana_solver_capture";
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "螢幕擷取", NotificationManager.IMPORTANCE_LOW));
        }
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle("紗奈解題助手")
                .setContentText("螢幕擷取進行中，懸浮窗可截圖識別")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notification);
        }
    }

    @Override
    public void onDestroy() {
        generation++;
        boolean wasAuthorized = authorized;
        authorized = false;
        if (instance == this) instance = null;
        cleanupProjection(true);
        if (thread != null) thread.quitSafely();
        if (wasAuthorized) notifyStateChanged();
        super.onDestroy();
    }
}
