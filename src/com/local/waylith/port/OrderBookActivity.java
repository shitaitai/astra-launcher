package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/**
 * 11.0 · 排序管理。
 *
 * 规则一句话：**游戏内排序 > 整合包排序**。
 *  · 玩家在游戏里拖动 / 开关模组，下次进启动器自动被认作当前排序，并刷新「默认排序」；
 *  · 想留几套常用方案，就「另存当前排序」并重命名，随时一键套回去；
 *  · 整合包重新导入不会覆盖玩家已改过的排序。
 */
public class OrderBookActivity extends Activity {

    private LinearLayout list;
    private TextView head;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = PclUi.column(this);
        root.setBackgroundColor(PclUi.BG);
        root.setPadding(PclUi.dp(this, 16), PclUi.dp(this, 14), PclUi.dp(this, 16), PclUi.dp(this, 16));

        TextView title = PclUi.label(this, "排序管理", 20, PclUi.TEXT, true);
        root.addView(title);

        head = PclUi.label(this, "", 11, PclUi.MUTED, false);
        head.setPadding(0, PclUi.dp(this, 6), 0, PclUi.dp(this, 12));
        root.addView(head);

        ScrollView sc = new ScrollView(this);
        list = PclUi.column(this);
        sc.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button save = PclUi.button(this, "另存当前排序为…", true);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveAsDialog(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 50));
        lp.topMargin = PclUi.dp(this, 10);
        root.addView(save, lp);

        setContentView(root);
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
    }

    private File ext() {
        File e = getExternalFilesDir(null);
        return e != null ? e : getFilesDir();
    }

    private void rebuild() {
        if (list == null) return;
        list.removeAllViews();
        File e = ext();
        int active = AstraSelfCheck.orderCount(e);
        head.setText("当前生效 " + active + " 条 · 共 " + OrderBook.count(e)
                + " 份方案\n游戏内改过的排序会自动成为当前排序（优先级高于整合包）");

        List<String> names = OrderBook.list(this);
        if (names.isEmpty()) {
            TextView empty = PclUi.label(this, "还没有方案。先在游戏里排好模组，再回来点「另存当前排序」。",
                    12, PclUi.MUTED, false);
            empty.setPadding(PclUi.dp(this, 4), PclUi.dp(this, 16), 0, 0);
            list.addView(empty);
            return;
        }
        for (int i = 0; i < names.size(); i++) {
            final String name = names.get(i);
            LinearLayout row = PclUi.row(this);
            row.setBackground(PclUi.card(this));
            row.setPadding(PclUi.dp(this, 14), PclUi.dp(this, 13),
                    PclUi.dp(this, 14), PclUi.dp(this, 13));

            LinearLayout col = PclUi.column(this);
            LinearLayout nameRow = PclUi.row(this);
            nameRow.addView(PclUi.label(this, name, 15, PclUi.TEXT, true));
            if (OrderBook.isDefault(this, name)) {
                TextView chip = PclUi.label(this, "默认", 10, PclUi.BLUE, true);
                chip.setPadding(PclUi.dp(this, 7), PclUi.dp(this, 2),
                        PclUi.dp(this, 7), PclUi.dp(this, 2));
                chip.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 7, this));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.leftMargin = PclUi.dp(this, 8);
                nameRow.addView(chip, clp);
            }
            col.addView(nameRow);

            File f = new File(OrderBook.dir(this), OrderBook.safe(name) + ".xml");
            int n = OrderSync.ids(f).size();
            TextView meta = PclUi.label(this, n + " 条启用 · 点一下套用，长按改名/删除", 11, PclUi.MUTED, false);
            meta.setPadding(0, PclUi.dp(this, 3), 0, 0);
            col.addView(meta);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { apply(name); }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    longPress(name);
                    return true;
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = PclUi.dp(this, 8);
            list.addView(row, lp);
        }
    }

    private void apply(final String name) {
        new AlertDialog.Builder(this)
                .setTitle("套用「" + name + "」")
                .setMessage("会用这套排序覆盖游戏当前的模组顺序，下次启动生效。")
                .setPositiveButton("套用", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (OrderBook.apply(OrderBookActivity.this, name)) {
                            toast("已套用 " + name);
                            rebuild();
                        } else {
                            toast("套用失败");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void longPress(final String name) {
        final String[] items = {"重命名…", "设为默认排序", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) renameDialog(name);
                        else if (w == 1) {
                            OrderBook.defaultName(OrderBookActivity.this, name);
                            toast("「" + name + "」现在是默认排序");
                            rebuild();
                        } else {
                            confirmDelete(name);
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void renameDialog(final String name) {
        final EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT);
        in.setText(name);
        in.setSelection(name.length());
        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(in)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String to = in.getText().toString().trim();
                        if (to.length() == 0) return;
                        if (OrderBook.rename(OrderBookActivity.this, name, to)) {
                            toast("已重命名为 " + to);
                            rebuild();
                        } else {
                            toast("重命名失败");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final String name) {
        new AlertDialog.Builder(this)
                .setTitle("删除「" + name + "」")
                .setMessage("只是删掉这份方案，游戏里正在用的排序不受影响。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        OrderBook.delete(OrderBookActivity.this, name);
                        rebuild();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveAsDialog() {
        final EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT);
        in.setText("方案 " + (OrderBook.count(ext()) + 1));
        new AlertDialog.Builder(this)
                .setTitle("另存当前排序")
                .setMessage("把游戏里现在的模组顺序存成一份方案。")
                .setView(in)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String n = OrderBook.saveAs(OrderBookActivity.this,
                                in.getText().toString().trim());
                        if (n == null) {
                            toast("读不到 ModsConfig，先让游戏跑一次");
                        } else {
                            toast("已保存「" + n + "」");
                            rebuild();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        try {
            android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) {}
    }
}
