package com.local.waylith.port;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 合并进来的「创意工坊下载器」（top.apricityx.workshop）宿主适配层。
 *
 * 它原来是独立 App，靠自己的 WorkshopApplication.onCreate 建目录、起客户端。
 * 并进我们包以后，只有 Activity 主动 init 过一次才能用；冷启动走 Service 时会空跑。
 * 所以统一收到这里：Application 起来就先 init 一次，Activity/Service 都能直接用。
 */
final class WsdlHost {

    static final String PKG = "top.apricityx.workshop";
    static final String ACT = PKG + ".MainActivity";
    static final String ACT_DOWNLOAD = PKG + ".action.DOWNLOAD";
    static final String ACT_OPEN_CENTER = PKG + ".action.OPEN_DOWNLOAD_CENTER";

    private static volatile boolean inited = false;
    private static volatile String lastError = "";

    static synchronized boolean init(Context ctx) {
        if (inited) return true;
        Context app = ctx.getApplicationContext();
        try {
            Class<?> c = Class.forName(PKG + ".WorkshopApplication");
            Object obj = c.getDeclaredConstructor().newInstance();
            java.lang.reflect.Method attach = android.content.ContextWrapper.class
                    .getDeclaredMethod("attachBaseContext", Context.class);
            attach.setAccessible(true);
            attach.invoke(obj, app);
            c.getMethod("onCreate").invoke(obj);
            inited = true;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            Log.w("AstraWsdl", "wsdl init fail: " + t);
        }
        return inited;
    }

    /** 打开它的主界面（游戏库/模组库）。 */
    static void open(Context c) {
        init(c);
        Intent i = new Intent();
        i.setClassName(c.getPackageName(), ACT);
        if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /**
     * 把工坊条目直接甩给它下：它 onCreate 里解析 appId / publishedFileId / autoStart。
     * 注意它只认「冷启动」这一条路径（没有 onNewIntent 处理），所以这里用 NEW_TASK + CLEAR_TOP
     * 之外还得保证进程里没有它的界面在前台；传参失败时退化成 open()，用户在界面里手点。
     */
    static void download(Context c, String appId, String fileId) {
        init(c);
        try {
            Intent i = new Intent(ACT_DOWNLOAD);
            i.setClassName(c.getPackageName(), ACT);
            i.putExtra("appId", appId);
            i.putExtra("publishedFileId", fileId);
            i.putExtra("autoStart", true);
            if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(i);
        } catch (Throwable t) {
            Log.w("AstraWsdl", "download intent fail: " + t);
            open(c);
        }
    }
}
