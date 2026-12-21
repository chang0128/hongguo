// 红果综合模块 · Zygisk 注入器
//
// 流程：
//   preAppSpecialize  以 root 权限打开模块目录下的 dex / so（此时仍在 zygote 上下文）
//   postAppSpecialize 已降权为应用 uid，把文件复制到应用自己的 cache 目录，
//                     然后用 DexClassLoader 载入 bridge.dex，调用 ZygiskBridge.install()

#include <android/log.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>

#include <string>
#include <vector>

#include "zygisk.hpp"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "HongguoZygisk", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "HongguoZygisk", __VA_ARGS__)

namespace {

constexpr const char *kModuleDir = "/data/adb/modules/hongguo_zygisk";
constexpr const char *kBridgeClass = "xyz.kejiyu.hongguo.zygisk.ZygiskBridge";
constexpr const char *kTargets[] = {"com.phoenix.read", "com.phoenix.read.oversea.gp"};

bool is_target(const std::string &proc) {
    for (const char *t : kTargets) {
        std::string base(t);
        if (proc == base) return true;
        if (proc.size() > base.size() && proc.compare(0, base.size(), base) == 0 &&
            proc[base.size()] == ':') {
            return true;
        }
    }
    return false;
}

std::vector<char> read_all(int fd) {
    std::vector<char> out;
    if (fd < 0) return out;
    char buf[65536];
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) out.insert(out.end(), buf, buf + n);
    return out;
}

bool write_all(const std::string &path, const std::vector<char> &data) {
    int fd = open(path.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0700);
    if (fd < 0) return false;
    size_t off = 0;
    while (off < data.size()) {
        ssize_t n = write(fd, data.data() + off, data.size() - off);
        if (n <= 0) {
            close(fd);
            return false;
        }
        off += static_cast<size_t>(n);
    }
    close(fd);
    return true;
}

}  // namespace

class HongguoZygisk : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api *api, JNIEnv *env) override {
        api_ = api;
        env_ = env;
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs *args) override {
        target_ = false;
        if (args->nice_name == nullptr) return;

        const char *raw = env_->GetStringUTFChars(args->nice_name, nullptr);
        if (raw == nullptr) return;
        std::string proc(raw);
        env_->ReleaseStringUTFChars(args->nice_name, raw);
        if (!is_target(proc)) return;

        target_ = true;
        process_ = proc;

        if (args->app_data_dir != nullptr) {
            const char *dir = env_->GetStringUTFChars(args->app_data_dir, nullptr);
            if (dir != nullptr) {
                data_dir_ = dir;
                env_->ReleaseStringUTFChars(args->app_data_dir, dir);
            }
        }

        std::string base(kModuleDir);
        bridge_fd_ = open((base + "/bridge.dex").c_str(), O_RDONLY | O_CLOEXEC);
        dexkit_fd_ = open((base + "/libdexkit.so").c_str(), O_RDONLY | O_CLOEXEC);
        pine_fd_ = open((base + "/libpine.so").c_str(), O_RDONLY | O_CLOEXEC);

        // module*.dex 可能有多个分片，全部预先打开
        for (int i = 0; i < 8; ++i) {
            std::string name = base + "/module" + (i == 0 ? "" : std::to_string(i + 1)) + ".dex";
            int fd = open(name.c_str(), O_RDONLY | O_CLOEXEC);
            if (fd < 0) break;
            dex_fds_.push_back(fd);
        }

        if (bridge_fd_ < 0 || dex_fds_.empty()) {
            LOGE("模块文件缺失 | bridge.dex=%d | dex 数量=%zu", bridge_fd_, dex_fds_.size());
            target_ = false;
        }
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs *) override {
        if (!target_) return;
        if (data_dir_.empty()) {
            LOGE("拿不到 app_data_dir，放弃注入");
            return;
        }

        std::string work = data_dir_ + "/cache/hongguo-zygisk";
        mkdir(work.c_str(), 0700);
        if (access(work.c_str(), W_OK) != 0) {
            LOGE("工作目录不可写: %s", work.c_str());
            return;
        }

        std::string bridge_path = work + "/bridge.dex";
        if (!write_all(bridge_path, read_all(bridge_fd_))) {
            LOGE("写入 bridge.dex 失败");
            return;
        }

        for (size_t i = 0; i < dex_fds_.size(); ++i) {
            std::string name = work + "/module" + (i == 0 ? "" : std::to_string(i + 1)) + ".dex";
            if (!write_all(name, read_all(dex_fds_[i]))) {
                LOGE("写入 %s 失败", name.c_str());
                return;
            }
        }

        std::string dexkit_path = work + "/libdexkit.so";
        std::string pine_path = work + "/libpine.so";
        if (!write_all(dexkit_path, read_all(dexkit_fd_))) {
            LOGE("写入 libdexkit.so 失败");
            return;
        }
        if (!write_all(pine_path, read_all(pine_fd_))) {
            LOGE("写入 libpine.so 失败");
            return;
        }

        launch(work, bridge_path, dexkit_path, pine_path);
    }

private:
    void launch(const std::string &work, const std::string &bridge_path,
                const std::string &dexkit_path, const std::string &pine_path) {
        jclass cls_loader = env_->FindClass("java/lang/ClassLoader");
        if (cls_loader == nullptr) return;
        jmethodID get_sys = env_->GetStaticMethodID(
                cls_loader, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
        jobject sys_loader = env_->CallStaticObjectMethod(cls_loader, get_sys);

        jclass cls_dex = env_->FindClass("dalvik/system/DexClassLoader");
        if (cls_dex == nullptr) return;
        jmethodID ctor = env_->GetMethodID(
                cls_dex, "<init>",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/ClassLoader;)V");
        jobject loader = env_->NewObject(cls_dex, ctor, to_jstring(bridge_path),
                                        to_jstring(work), nullptr, sys_loader);
        if (loader == nullptr || env_->ExceptionCheck()) {
            LOGE("创建 DexClassLoader 失败");
            return;
        }

        jmethodID load_class = env_->GetMethodID(cls_loader, "loadClass",
                                                 "(Ljava/lang/String;)Ljava/lang/Class;");
        jobject bridge = env_->CallObjectMethod(loader, load_class, to_jstring(kBridgeClass));
        if (bridge == nullptr || env_->ExceptionCheck()) {
            LOGE("载入 %s 失败", kBridgeClass);
            return;
        }

        jmethodID install = env_->GetStaticMethodID(
                static_cast<jclass>(bridge), "install",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
        if (install == nullptr) return;

        env_->CallStaticVoidMethod(static_cast<jclass>(bridge), install, to_jstring(work),
                                   to_jstring(bridge_path), to_jstring(dexkit_path),
                                   to_jstring(pine_path), to_jstring(process_));
        if (env_->ExceptionCheck()) {
            LOGE("ZygiskBridge.install 抛出异常");
            env_->ExceptionDescribe();
            env_->ExceptionClear();
        }
        LOGI("注入已提交 | process=%s | work=%s", process_.c_str(), work.c_str());
    }

    jstring to_jstring(const std::string &value) {
        return env_->NewStringUTF(value.c_str());
    }

    zygisk::Api *api_ = nullptr;
    JNIEnv *env_ = nullptr;
    bool target_ = false;
    std::string process_;
    std::string data_dir_;
    int bridge_fd_ = -1;
    int dexkit_fd_ = -1;
    int pine_fd_ = -1;
    std::vector<int> dex_fds_;
};

REGISTER_ZYGISK_MODULE(HongguoZygisk)
