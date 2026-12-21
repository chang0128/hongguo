package xyz.kejiyu.hongguo.zygisk;

import android.app.AppComponentFactory;
import android.content.pm.ApplicationInfo;

import io.github.libxposed.api.XposedModuleInterface;

/** libxposed 生命周期参数对象。必须由模块自己的 ClassLoader 创建，所以用静态工厂。 */
public final class Params {

    private Params() {
    }

    public static Object moduleLoaded(String processName) {
        return new ModuleLoaded(processName);
    }

    public static Object packageLoaded(String packageName, ApplicationInfo info, boolean first,
                                       ClassLoader defaultLoader) {
        return new PackageLoaded(packageName, info, first, defaultLoader);
    }

    public static Object packageReady(String packageName, ApplicationInfo info, boolean first,
                                      ClassLoader defaultLoader, ClassLoader classLoader,
                                      AppComponentFactory factory) {
        return new PackageReady(packageName, info, first, defaultLoader, classLoader, factory);
    }

    private static final class ModuleLoaded implements XposedModuleInterface.ModuleLoadedParam {
        private final String processName;

        ModuleLoaded(String processName) {
            this.processName = processName;
        }

        @Override
        public boolean isSystemServer() {
            return false;
        }

        @Override
        public String getProcessName() {
            return processName;
        }
    }

    private static class PackageLoaded implements XposedModuleInterface.PackageLoadedParam {
        private final String packageName;
        private final ApplicationInfo info;
        private final boolean first;
        private final ClassLoader loader;

        PackageLoaded(String packageName, ApplicationInfo info, boolean first, ClassLoader loader) {
            this.packageName = packageName;
            this.info = info;
            this.first = first;
            this.loader = loader;
        }

        @Override
        public String getPackageName() {
            return packageName;
        }

        @Override
        public ApplicationInfo getApplicationInfo() {
            return info;
        }

        @Override
        public boolean isFirstPackage() {
            return first;
        }

        @Override
        public ClassLoader getDefaultClassLoader() {
            return loader;
        }
    }

    private static final class PackageReady extends PackageLoaded
            implements XposedModuleInterface.PackageReadyParam {
        private final ClassLoader classLoader;
        private final AppComponentFactory factory;

        PackageReady(String packageName, ApplicationInfo info, boolean first,
                     ClassLoader defaultLoader, ClassLoader classLoader,
                     AppComponentFactory factory) {
            super(packageName, info, first, defaultLoader);
            this.classLoader = classLoader;
            this.factory = factory;
        }

        @Override
        public ClassLoader getClassLoader() {
            return classLoader;
        }

        @Override
        public AppComponentFactory getAppComponentFactory() {
            return factory;
        }
    }
}
