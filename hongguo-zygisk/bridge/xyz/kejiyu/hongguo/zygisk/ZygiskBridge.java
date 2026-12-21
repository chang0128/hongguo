package xyz.kejiyu.hongguo.zygisk;

import android.app.Application;
import android.content.Context;
import android.util.Log;

/**
 * 原生注入器（libhongguo_zygisk.so）唯一入口。
 * 在 postAppSpecialize 阶段被调用，此时还没有 Application，需要等宿主 attach 完成。
 */
public final class ZygiskBridge {

    private static final String TAG = "HongguoZygisk";
    private static final int MAX_WAIT_MS = 20000;
    private static final int STEP_MS = 10;

    private ZygiskBridge() {
    }

    public static void install(String workDir, String bridgeDex, String dexkitSo,
                               String pineSo, String processName) {
        Log.i(TAG, "install | process=" + processName + " | work=" + workDir);
        Thread worker = new Thread(() -> run(workDir, bridgeDex, dexkitSo, pineSo, processName),
                "hongguo-zygisk");
        worker.setDaemon(true);
        worker.start();
    }

    private static void run(String workDir, String bridgeDex, String dexkitSo,
                            String pineSo, String processName) {
        Application app = null;
        for (int waited = 0; waited < MAX_WAIT_MS && app == null; waited += STEP_MS) {
            app = currentApplication();
            if (app == null) {
                try {
                    Thread.sleep(STEP_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (app == null) {
            Log.e(TAG, "等待 Application 超时，放弃 | process=" + processName);
            return;
        }
        try {
            HostLauncher.launch(app, workDir, bridgeDex, dexkitSo, pineSo, processName);
        } catch (Throwable error) {
            Log.e(TAG, "模块启动失败 | process=" + processName, error);
        }
    }

    private static Application currentApplication() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getMethod("currentActivityThread").invoke(null);
            if (thread == null) return null;
            Object app = activityThread.getMethod("getApplication").invoke(thread);
            return app instanceof Application ? (Application) app : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
