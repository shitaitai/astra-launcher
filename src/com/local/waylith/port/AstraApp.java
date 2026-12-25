package com.local.waylith.port;

import android.app.Application;

/**
 * 启动器 Application：先把合并进来的工坊下载器宿主化（建目录、起客户端），
 * 这样它的 DownloadForegroundService 被系统单独拉起来时也能正常 startForeground，
 * 不会再出现 ForegroundServiceDidNotStartInTime 崩掉。
 * 顺手在后台扫一遍「下载器已经下完的 zip → 装进 game/Mods 并启用排序」。
 */
public class AstraApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            WsdlHost.init(this);
        } catch (Throwable ignore) {
        }
        try {
            WsIntake.sweepAsync(this, null);
        } catch (Throwable ignore) {
        }
    }
}
