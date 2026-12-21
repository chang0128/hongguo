package xyz.kejiyu.hongguo.zygisk;

import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileNotFoundException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import top.canyie.pine.Pine;
import top.canyie.pine.callback.MethodHook;

/**
 * 把 libxposed API 102 直接映射到 Pine 的 ART Java hook。
 * 模块源码一行不用改，hook()/Chain 语义按 libxposed 实现。
 */
final class ZygiskFramework implements XposedInterface {

    private static final String TAG = "HongguoZygisk";

    private final Application app;
    private final ApplicationInfo moduleInfo;

    ZygiskFramework(Application app) {
        this.app = app;
        this.moduleInfo = new ApplicationInfo(app.getApplicationInfo());
    }

    @Override
    public String getFrameworkName() {
        return "Zygisk-Pine";
    }

    @Override
    public String getFrameworkVersion() {
        return "1.0.0";
    }

    @Override
    public long getFrameworkVersionCode() {
        return 1L;
    }

    @Override
    public long getFrameworkProperties() {
        return 0L;
    }

    @Override
    public HookBuilder hook(Executable executable) {
        return new Builder(executable);
    }

    @Override
    public HookBuilder hookClassInitializer(Class<?> type) {
        throw new UnsupportedOperationException("静态初始化拦截未实现: " + type.getName());
    }

    @Override
    public boolean deoptimize(Executable executable) {
        return Pine.decompile(executable, true);
    }

    @Override
    public Invoker<?, Method> getInvoker(Method method) {
        throw new UnsupportedOperationException("getInvoker 未实现: " + method);
    }

    @Override
    public <T> CtorInvoker<T> getInvoker(Constructor<T> constructor) {
        throw new UnsupportedOperationException("getInvoker 未实现: " + constructor);
    }

    @Override
    public void log(int level, String tag, String message) {
        Log.println(level, tag, message);
    }

    @Override
    public void log(int level, String tag, String message, Throwable error) {
        Log.println(level, tag, message + " | " + error);
    }

    @Override
    public ApplicationInfo getModuleApplicationInfo() {
        return moduleInfo;
    }

    @Override
    public SharedPreferences getRemotePreferences(String name) {
        return app.getSharedPreferences(name, Application.MODE_PRIVATE);
    }

    @Override
    public String[] listRemoteFiles() {
        return new String[0];
    }

    @Override
    public ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException {
        throw new FileNotFoundException(name);
    }

    private final class Builder implements HookBuilder {
        private final Executable executable;
        private ExceptionMode mode = ExceptionMode.PROTECTIVE;
        private String id;

        Builder(Executable executable) {
            this.executable = executable;
        }

        @Override
        public HookBuilder setPriority(int priority) {
            return this;
        }

        @Override
        public HookBuilder setExceptionMode(ExceptionMode exceptionMode) {
            this.mode = exceptionMode;
            return this;
        }

        @Override
        public HookBuilder setId(String value) {
            this.id = value;
            return this;
        }

        @Override
        public HookHandle intercept(Hooker callback) {
            MethodHook.Unhook unhook = Pine.hook(executable, new Bridge(executable, callback, mode));
            Log.i(TAG, "hook 已接通 | id=" + id + " | " + executable);
            return new Handle(executable, unhook, id);
        }
    }

    private final class Handle implements HookHandle {
        private final Executable executable;
        private final MethodHook.Unhook unhook;
        private final String id;

        Handle(Executable executable, MethodHook.Unhook unhook, String id) {
            this.executable = executable;
            this.unhook = unhook;
            this.id = id;
        }

        @Override
        public Executable getExecutable() {
            return executable;
        }

        @Override
        public void unhook() {
            if (unhook != null) unhook.unhook();
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public HookHandle replaceHook(Hooker hooker) {
            unhook();
            ZygiskFramework.this.hook(executable).setId(id).intercept(hooker);
            return this;
        }
    }

    /** libxposed Hooker → Pine MethodHook 的适配。 */
    private static final class Bridge extends MethodHook {
        private final Executable executable;
        private final Hooker hooker;
        private final ExceptionMode mode;

        Bridge(Executable executable, Hooker hooker, ExceptionMode mode) {
            this.executable = executable;
            this.hooker = hooker;
            this.mode = mode;
        }

        @Override
        public void beforeCall(Pine.CallFrame frame) {
            Chain chain = new Frame(executable, frame);
            Object result;
            try {
                result = hooker.intercept(chain);
            } catch (Throwable error) {
                if (mode == ExceptionMode.PROTECTIVE) {
                    Log.w(TAG, "hook 回调异常，放行原方法 | " + executable, error);
                    return;
                }
                sneakyThrow(error);
                return;
            }
            frame.setResultIfNoException(result);
            skipOriginal(frame);
        }

        @Override
        public void afterCall(Pine.CallFrame frame) {
            // 结果已由 beforeCall 交付，这里不需要再处理
        }
    }

    private static final class Frame implements Chain {
        private final Executable executable;
        private final Pine.CallFrame frame;

        Frame(Executable executable, Pine.CallFrame frame) {
            this.executable = executable;
            this.frame = frame;
        }

        @Override
        public Executable getExecutable() {
            return executable;
        }

        @Override
        public Object getThisObject() {
            return frame.thisObject;
        }

        @Override
        public List<Object> getArgs() {
            return frame.args == null ? Collections.emptyList() : Arrays.asList(frame.args);
        }

        @Override
        public Object getArg(int index) {
            return frame.args[index];
        }

        @Override
        public Object proceed() {
            try {
                return frame.invokeOriginalMethod();
            } catch (Throwable error) {
                return sneakyThrow(error);
            }
        }

        @Override
        public Object proceed(Object[] args) {
            try {
                return frame.invokeOriginalMethod(frame.thisObject, args);
            } catch (Throwable error) {
                return sneakyThrow(error);
            }
        }

        @Override
        public Object proceedWith(Object result) {
            frame.setResult(result);
            return result;
        }

        @Override
        public Object proceedWith(Object result, Object[] args) {
            frame.setResult(result);
            return result;
        }
    }

    /** Pine 的 returnEarly 是包内字段，这里反射置位表示不再执行原方法。 */
    private static void skipOriginal(Pine.CallFrame frame) {
        try {
            RETURN_EARLY.setBoolean(frame, true);
        } catch (Throwable error) {
            Log.w(TAG, "设置 returnEarly 失败", error);
        }
    }

    private static final java.lang.reflect.Field RETURN_EARLY;

    static {
        java.lang.reflect.Field field = null;
        try {
            field = Pine.CallFrame.class.getDeclaredField("returnEarly");
            field.setAccessible(true);
        } catch (Throwable error) {
            Log.e(TAG, "Pine.CallFrame.returnEarly 不可用", error);
        }
        RETURN_EARLY = field;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> Object sneakyThrow(Throwable error) throws T {
        throw (T) error;
    }
}
