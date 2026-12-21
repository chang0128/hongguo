# 红果综合模块 · Zygisk 版

把 `KEJIYUNB/hongguo`（libxposed API 102 模块）改成**不依赖 LSPosed** 的 Zygisk 模块：
原生注入器把模块 dex 塞进红果进程，再用 Pine 提供 ART Java hook，模块业务代码一行没改。

## 结构

```
hongguo-zygisk/
├── jni/                  原生 Zygisk 注入器（Zygisk API v5）
│   ├── main.cpp          preAppSpecialize 读文件 → postAppSpecialize 复制到应用 cache → 载入 dex
│   ├── zygisk.hpp        官方头文件
│   └── CMakeLists.txt
├── bridge/               桥接层（打成 bridge.dex）
│   ├── ZygiskBridge.java 原生入口，等 Application attach
│   ├── HostLauncher.java 合并 ClassLoader 载入 module.dex，反射驱动 MainHook 三个回调
│   ├── Params.java       libxposed 生命周期参数对象
│   └── ZygiskFramework.java  XposedInterface → Pine 的实现（hook / Chain / HookHandle）
├── module/               Magisk 模块文件（module.prop / customize.sh）
├── build.sh              一条命令出 zip
└── .github/workflows/build-zygisk.yml
```

## 用起来

1. 把这个目录整个放进你的仓库根目录，`.github/workflows/build-zygisk.yml` 也放到仓库根的 `.github/workflows/`。
2. push 或手动跑 `Build Zygisk module`，下载 `hongguo-zygisk` 制品。
3. 刷入 zip，重启。日志：`adb logcat -s HongguoZygisk`。

本地构建：

```sh
bash hongguo-zygisk/build.sh   # 需要 ANDROID_HOME（platform + build-tools + ndk）
```

## 只有 arm64

`module.prop` 与 `zygisk/` 只出 `arm64-v8a`。红果是 64 位包，够用。

## 三个必须知道的限制

- **hook 后端是 Pine**（`top.canyie.pine:core:0.3.0`），官方支持到 Android 15。Android 16/17 上
  要换成 LSPlant：只需替换 `ZygiskFramework.java` 里 `Pine.hook(...)` 那一处，其余代码不动。
- **hook 时机**：Zygisk 的 `postAppSpecialize` 里还没有 Application，所以 `ZygiskBridge`
  轮询到 Application attach 后才装 hook。Application 构造、`attachBaseContext` 内的调用可能漏。
- **不要和 LSPosed 版同时开**：两套 hook 叠加会出现重复改写，先关掉 LSPosed 里的红果作用域。
