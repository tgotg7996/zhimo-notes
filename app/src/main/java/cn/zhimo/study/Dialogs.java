package cn.zhimo.study;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;

/** 通用的选择、输入、确认对话框和使用帮助。 */
final class Dialogs {
    private final MainActivity a;

    Dialogs(MainActivity a) { this.a = a; }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(24), a.dp(12), a.dp(24), a.dp(4));
        return box;
    }

    interface IndexAction { void run(int index); }

    void choose(String heading, String[] labels, IndexAction action) {
        new AlertDialog.Builder(a).setTitle(heading)
                .setItems(labels, (d, i) -> action.run(i)).show();
    }

    void inputMultiline(String heading, String initial, MainActivity.TextAction action) {
        EditText edit = new EditText(a);
        edit.setText(initial);
        edit.setMinLines(3);
        edit.setMaxLines(10);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        if (initial != null && initial.length() > 0) edit.setSelection(initial.length());
        LinearLayout box = column();
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(a).setTitle(heading).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String s = edit.getText().toString().trim();
                    if (s.length() > 0) action.run(s);
                    else a.toast("内容不能为空");
                }).show();
    }

    void input(String heading, String initial, MainActivity.TextAction action) {
        EditText edit = new EditText(a);
        edit.setText(initial);
        edit.setSelectAllOnFocus(true);
        LinearLayout box = column();
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(a).setTitle(heading).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String s = edit.getText().toString().trim();
                    if (s.length() > 0) action.run(s);
                    else a.toast("内容不能为空");
                }).show();
    }

    void confirm(String heading, String message, Runnable action) {
        new AlertDialog.Builder(a).setTitle(heading).setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> action.run()).show();
    }

    void help() {
        new AlertDialog.Builder(a).setTitle("使用帮助").setMessage(
                "书写：手写笔直接书写；开启“手指书写”后可单指作画，双指缩放平移。\n\n"
                + "笔刷：点工具栏「粗细 / 压感」入口（或再点一次当前笔刷/橡皮）可打开实时预览面板，调整钢笔、铅笔、马克笔和橡皮的粗细，以及钢笔按压力度敏感度；点橡皮后可直接切像素擦或整笔擦。\n\n"
                + "节点排布：开启「自动避让」后，节点下挂较大手写内容/图片时会自动给后续节点让位（停笔约 1.5 秒后；只有二维真实碰到相邻内容才让位；手动留出的空位会先被用掉）；点顶部「调节点」可上下拖动节点微调间距（支持「联动后方」整组顺移或「仅移此节点」），关联的手写批注会同步跟随并自动保存记忆。\n\n"
                + "点「笔按键」设置两个手写笔快捷键，可短按实体键测试或点击工具栏同编号按钮。\n\n"
                + "手指点分支展开或折叠，长按节点可修改、增删、粘贴、调序、移动和锁定；手指长按画布空白处可直接粘贴剪贴板中的文字或图片，长按文字批注可编辑、改色或复制。也支持从分屏/相册直接拖入图片或文字，或通过系统「分享 → 枝墨笔记」快速插入。\n\n"
                + "归属：笔迹会自动跟随附近节点；锁定节点后，新笔迹固定归属该节点。\n\n"
                + "拖出矩形框选，拖框内移动，拖蓝色角点缩放。从浮条的「绑定节点」拖到目标，变绿后松手。也可先点绑定，再点目标。批注位置不变。\n\n"
                + "课件：点左上角标题选「放入课件包」，各讲课件会排在笔记右边。点「课件」标题可单独收起，长按有更多操作。\n\n"
                + "文件：点「文件」进入文件夹和笔记封面，底部＋新建；长按可多选或拖进文件夹；删除先进回收站。点左上角标题可重命名、移动、导出备份或并排合并。笔记自动保存在本机，请定期导出备份，卸载应用会删除本机数据。")
                .setPositiveButton("知道了", null).show();
    }
}
