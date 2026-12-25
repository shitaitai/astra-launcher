package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 11.6 · 补丁中心（新界面）。
 *
 * 补丁是只换文件的轻量更新：不用重装整包就能改启动器里的资源和脚本。
 * 这里显示当前挂的补丁、手动检查一次、以及一键回滚到上一版。
 */
public class PatchPclActivity extends PclPage {

    private TextView stateText, curText;
    private Button checkBtn;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("补丁中心", "只换文件 · 不重装整包");
        super.onCreate(b);
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        curText = PclUi.label(this, curLine(), 12, PclUi.TEXT, false);
        top.addView(curText);
        stateText = PclUi.label(this, "补丁会同时用签名和密钥校验，不对就不装。", 11, PclUi.MUTED, false);
        stateText.setPadding(0, dp(6), 0, 0);
        top.addView(stateText);
        addToBody(top);

        body.addView(section("说明"));
        body.addView(para("· 补丁只覆盖启动器自己的文件，不动整合包和存档。\n"
                + "· 装补丁后版本号不变，出问题先来这里回滚。\n"
                + "· 补丁服务器没配也能用：仓库和更新走同一条通道。", 11, PclUi.MUTED));

        body.addView(section("回滚"));
        entry("回滚上一版补丁", "把被覆盖的文件换回去", new Runnable() {
            public void run() { rollback(); }
        });

        checkBtn = primary("检查补丁");
        checkBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { check(); }
        });
        addToDock(checkBtn, 1f);
    }

    private String curLine() {
        String id;
        try { id = PatchStore.lastId(this); } catch (Throwable t) { id = ""; }
        if (id == null || id.length() == 0) return "当前：没挂补丁（用的是安装包本体）";
        String sum;
        try { sum = PatchStore.summary(this); } catch (Throwable t) { sum = ""; }
        return "当前补丁：" + id + (sum != null && sum.length() > 0 ? "\n" + sum : "");
    }

    private void check() {
        checkBtn.setEnabled(false);
        checkBtn.setText("检查中…");
        stateText.setText("正在问服务器…");
        PatchCenter.check(this, new PatchCenter.Cb() {
            public void onDone(final String msg, final boolean applied) {
                checkBtn.setEnabled(true);
                checkBtn.setText(applied ? "再检查一次" : "检查补丁");
                stateText.setText((applied ? "已装：" : "") + (msg == null ? "没拿到结果" : msg));
                curText.setText(curLine());
                if (applied) toast("补丁已装上，重进页面可看到生效");
            }
        });
    }

    private void rollback() {
        String id;
        try { id = PatchStore.lastId(this); } catch (Throwable t) { id = ""; }
        if (id == null || id.length() == 0) { toast("现在没有补丁，没得回滚"); return; }
        new AlertDialog.Builder(this)
                .setTitle("回滚补丁")
                .setMessage("把 " + id + " 覆盖过的文件还原成上一版。\n\n回滚后下次启动就是原样。")
                .setPositiveButton("回滚", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = false;
                        String err = null;
                        try { ok = PatchStore.rollback(PatchPclActivity.this); }
                        catch (Throwable t) { err = String.valueOf(t.getMessage()); }
                        curText.setText(curLine());
                        if (ok) toast("已回滚");
                        else toast("回滚失败" + (err != null ? ("：" + err) : "（没有可还原的备份）"));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
