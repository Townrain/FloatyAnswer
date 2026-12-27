package com.hwb.aianswerer.capture.shizuku;

import android.os.SharedMemory;

interface IShizukuCaptureService {
    // Shizuku 官方约定的 UserService 销毁事务码，用于解绑时干净退出远端 shell 进程
    void destroy() = 16777114;

    // 专用静默截屏：运行 /system/bin/screencap -p 并通过 SharedMemory 零拷贝返回 PNG（突破 Binder 1MB 限制）
    SharedMemory captureScreenPng() = 1;

    // 专用读屏：通过 UiAutomation（不压制系统无障碍服务）提取目标窗口文本与主体区题图信号
    // cropRight <= cropLeft 或 cropBottom <= cropTop 时表示整屏模式
    String dumpScreenNodesJson(
        String excludedPackage,
        int cropLeft,
        int cropTop,
        int cropRight,
        int cropBottom
    ) = 2;
}
