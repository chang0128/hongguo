package xyz.kejiyu.hongguo.zygisk;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dalvik.system.DexClassLoader;

/**
 * 在宿主进程里把模块 dex 装起来，并按 libxposed 的时序回调 MainHook。
 *
 * 之所以全程反射：本类由原生注入时创建的 loader 载入，而模块与框架类来自下面这个
 * 合并 loader，两者不是同一个 ClassLoader，直接强转会 ClassCastException。
 */
final class HostLauncher {

    private static final String TAG = "HongguoZygisk";
    private static final String MAIN_HOOK = "xyz.kejiyu.hongguo.MainHook";
    private static final String API = "io.github.libxposed.api.";
    private static final String SELF = "xyz.kejiyu.hongguo.zygisk.";

    private static volatile boolean launched;

    private HostLauncher() {
    }

    static void launch(Application app, String workDir, String bridgeDex, String dexkitSo,
                       String pineSo, String processName) throws Exception {
        if (launched) return;
        launched = true;

        System.load(pineSo);
        System.load(dexkitSo);

        String dexPath = buildDexPath(workDir, bridgeDex);
        File optDir = new File(app.getCodeCacheDir(), "hongguo-zygisk");
        if (!optDir.isDirectory() && !optDir.mkdirs()) {
            throw new IllegalStateException("无法创建优化目录: " + optDir);
        }
        Log.i(TAG, "dexPath=" + dexPath);

        ClassLoader host = app.getClassLoader();
        DexClassLoader loader = new ModuleLoader(dexPath, optDir.getAbsolutePath(), host);

        Class<?> mainClass = Class.forName(MAIN_HOOK, true, loader);
        Object module = mainClass.getDeclaredConstructor().newInstance();
        Class<?> frameworkClass = Class.forName(SELF + "ZygiskFramework", true, loader);
        Object framework = frameworkClass.getConstructor(Application.class).newInstance(app);

        Class<?> apiInterface = Class.forName(API + "XposedInterface", true, loader);
        Method attach = module.getClass().getMethod("attachFramework", apiInterface, Runnable.class);
        attach.invoke(module, framework, (Runnable) () -> {
        });

        Class<?> params = Class.forName(SELF + "Params", true, loader);
        ApplicationInfo info = new ApplicationInfo(app.getApplicationInfo());
        String pkg = app.getPackageName();

        invoke(module, "onModuleLoaded",
                new Class<?>[]{Class.forName(API + "XposedModuleInterface$ModuleLoadedParam", true, loader)},
                params.getMethod("moduleLoaded", String.class).invoke(null, processName));

        invoke(module, "onPackageLoaded",
                new Class<?>[]{Class.forName(API + "XposedModuleInterface$PackageLoadedParam", true, loader)},
                params.getMethod("packageLoaded", String.class, ApplicationInfo.class, boolean.class,
                                ClassLoader.class)
                        .invoke(null, pkg, info, true, host));

        invoke(module, "onPackageReady",
                new Class<?>[]{Class.forName(API + "XposedModuleInterface$PackageReadyParam", true, loader)},
                params.getMethod("packageReady", String.class, ApplicationInfo.class, boolean.class,
                                ClassLoader.class, ClassLoader.class, android.app.AppComponentFactory.class)
                        .invoke(null, pkg, info, true, host, host, appComponentFactory(app)));

        Log.i(TAG, "模块回调完成 | package=" + pkg + " | process=" + processName);
    }

    private static String buildDexPath(String workDir, String bridgeDex) {
        List<String> paths = new ArrayList<>();
        paths.add(bridgeDex);
        File[] files = new File(workDir).listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File file : files) {
                String name = file.getName();
                if (name.startsWith("module") && name.endsWith(".dex")) {
                    paths.add(file.getAbsolutePath());
                }
            }
        }
        return String.join(":", paths);
    }

    private static android.app.AppComponentFactory appComponentFactory(Application app) {
        try {
            Method getter = app.getClass().getMethod("getAppComponentFactory");
            Object value = getter.invoke(app);
            return value instanceof android.app.AppComponentFactory
                    ? (android.app.AppComponentFactory) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void invoke(Object module, String name, Class<?>[] types, Object argument)
            throws Exception {
        Method method = module.getClass().getMethod(name, types);
        method.invoke(module, argument);
    }

    /** 模块自己的类优先，其余交给宿主 ClassLoader。 */
    static final class ModuleLoader extends DexClassLoader {

        ModuleLoader(String dexPath, String optimizedDirectory, ClassLoader parent) {
            super(dexPath, optimizedDirectory, null, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (needsOwnFirst(name)) {
                synchronized (this) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        try {
                            loaded = findClass(name);
                        } catch (ClassNotFoundException ignored) {
                        }
                    }
                    if (loaded != null) {
                        if (resolve) resolveClass(loaded);
                        return loaded;
                    }
                }
            }
            return super.loadClass(name, resolve);
        }

        private static boolean needsOwnFirst(String name) {
            return name.startsWith(SELF)
                    || name.startsWith(API)
                    || name.startsWith("top.canyie.pine")
                    || name.startsWith("org.luckypray.")
                    || name.startsWith("kotlin.")
                    || name.startsWith("kotlinx.")
                    || (name.startsWith("xyz.kejiyu.hongguo.")
                    && !name.startsWith(SELF));
        }
    }
}
