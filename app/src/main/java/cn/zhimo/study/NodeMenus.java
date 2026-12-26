package cn.zhimo.study;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.graphics.Color;
import android.graphics.RectF;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** 节点、画布空白处和文字批注的长按菜单，以及导图的结构编辑。 */
final class NodeMenus {
    private final MainActivity a;

    NodeMenus(MainActivity a) { this.a = a; }

    interface NodeAction { void run(Node node); }

    void pickNode(String heading, boolean lessons, Set<Node> excluded, NodeAction action) {
        LinearLayout box = a.dialogs.column();
        EditText query = new EditText(a);
        query.setSingleLine();
        query.setHint(lessons ? "输入标题或讲次数字" : "输入节点标题");
        ListView list = new ListView(a);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(a, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        box.addView(query);
        box.addView(list, new LinearLayout.LayoutParams(-1, a.dp(360)));
        ArrayList<Object> results = new ArrayList<>();
        ArrayList<Node> all = a.board.doc.all();
        TreeMap<Integer,String> episodes = new TreeMap<>();
        for (Node n : all) if (n.episode > 0) episodes.put(n.episode,n.title);
        Runnable filter = () -> {
            String q = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            results.clear();
            adapter.setNotifyOnChange(false);
            adapter.clear();
            if (lessons) for (int p : episodes.keySet()) {
                if (q.length() == 0 || q.equals(String.valueOf(p)) || q.equals("第" + p + "讲") || q.equals("p" + p) || q.equals("p0" + p) || episodes.get(p).toLowerCase(Locale.ROOT).contains(q)) {
                    results.add(p);
                    adapter.add("P" + (p<10?"0":"") + p + "    " + episodes.get(p));
                }
            }
            for (Node n : all) {
                if (results.size() >= 300) break;
                if (excluded != null && excluded.contains(n)) continue;
                if (n.title.toLowerCase(Locale.ROOT).contains(q)) {
                    results.add(n);
                    adapter.add(n.parent == null ? n.title : n.title + "  ‹ " + n.parent.title);
                }
            }
            adapter.notifyDataSetChanged();
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        filter.run();
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(heading).setView(box)
                .setNegativeButton("关闭", null).show();
        list.setOnItemClickListener((parent, view, i, id) -> {
            dialog.dismiss();
            Object o = results.get(i);
            if (o instanceof Node) action.run((Node) o);
            else a.board.showLesson((Integer) o);
        });
    }

    void reveal(Node n) {
        for (Node p = n.parent; p != null; p = p.parent) p.collapsed = false;
        a.board.refresh();
        a.board.focus(n);
    }

    void nodeMenu(Node n) {
        if (n.slides()) { slidesMenu(n); return; }
        ArrayList<Node> siblings = n.parent == null ? a.board.doc.roots : n.parent.kids;
        int at = siblings.indexOf(n);
        boolean hasOffset = n.parent != null && (Math.abs(n.ry) > 0.5f || Math.abs(n.rx) > 0.5f);
        ArrayList<String> items = new ArrayList<>(Arrays.asList(
                "编辑标题", "添加子节点", "添加同级节点", "粘贴到此节点",
                "上下调节位置（联动/单移）", "上移顺序", "下移顺序", "移动到其他节点",
                n.collapsed ? "展开" : "折叠",
                a.board.pinned == n ? "解除手动锁定" : "锁定：新笔迹归属此节点",
                "将选区绑定到此节点"));
        if (hasOffset) items.add("恢复此节点默认位置");
        items.add("删除节点");
        a.dialogs.choose(n.title, items.toArray(new String[0]), i -> {
            if (i == 0) a.dialogs.input("编辑标题", n.title, s -> {
                String old = n.title;
                a.board.edit(() -> n.title = s, () -> n.title = old);
            });
            else if (i == 1) addNode(n, n.kids.size());
            else if (i == 2) addNode(n.parent, at + 1);
            else if (i == 3) a.imports.pasteIntoNode(n);
            else if (i == 4) a.toolbar.setAdjustMode(true);
            else if (i == 5 || i == 6) {
                int to = at + (i == 5 ? -1 : 1);
                if (to < 0 || to >= siblings.size()) a.toast("已经到头了");
                else {
                    Runnable swap = () -> Collections.swap(siblings, at, to);
                    a.board.edit(swap, swap);
                }
            } else if (i == 7) moveNode(n);
            else if (i == 8) {
                boolean old = n.collapsed;
                a.board.edit(() -> n.collapsed = !old, () -> n.collapsed = old, n);
            } else if (i == 9) {
                a.board.pinned = a.board.pinned == n ? null : n;
                a.toolbar.status();
            } else if (i == 10) {
                if (a.board.selected.isEmpty()) a.toast("请先框选内容");
                else a.board.bindSelected(n);
            } else if (hasOffset && i == 11) {
                a.board.resetNodeOffset(n);
            } else a.dialogs.confirm("删除节点", "将删除该节点、全部下级及其笔迹和图片，可撤销。", () -> deleteNode(n));
        });
    }

    private void slidesMenu(Node n) {
        ArrayList<String> labels = new ArrayList<>(Arrays.asList(n.collapsed ? "展开课件" : "收起课件", "编辑标题",
                a.board.pinned == n ? "解除手动锁定" : "锁定：新笔迹归属这份课件"));
        ArrayList<Runnable> actions = new ArrayList<>(Arrays.asList(() -> {
            boolean old = n.collapsed;
            a.board.edit(() -> n.collapsed = !old, () -> n.collapsed = old, n);
        }, () -> a.dialogs.input("编辑标题", n.title, s -> {
            String old = n.title;
            a.board.edit(() -> n.title = s, () -> n.title = old);
        }), () -> {
            a.board.pinned = a.board.pinned == n ? null : n;
            a.toolbar.status();
        }));
        if (Math.abs(n.ry) > .5f || Math.abs(n.rx) > .5f) {
            labels.add("恢复默认位置");
            actions.add(() -> a.board.resetNodeOffset(n));
        }
        labels.add("删除这份课件");
        actions.add(() -> a.dialogs.confirm("删除课件", "将删除这一讲的课件图片，以及写在课件上的批注，可撤销。", () -> deleteNode(n)));
        a.dialogs.choose(n.title, labels.toArray(new String[0]), i -> actions.get(i).run());
    }

    void canvasMenu(float wx, float wy) {
        ClipPaste.Payload clip = ClipPaste.read(a);
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (clip.hasImages()) {
            String suffix = clip.imageCount() > 1 ? "（" + clip.imageCount() + " 张）" : "";
            labels.add("粘贴图片" + suffix);
            actions.add(() -> a.imports.pasteImages(clip, wx, wy, null));
        }
        if (clip.hasText()) {
            labels.add("粘贴文字 · " + clip.textPreview());
            actions.add(() -> a.imports.pasteText(clip, wx, wy, null));
            labels.add("粘贴为导图节点");
            actions.add(() -> a.imports.pasteTextAsNode(clip, wx, wy, null));
        }
        if (clip.hasImages() && clip.hasText()) {
            labels.add("全部粘贴（图片 + 文字）");
            actions.add(() -> {
                a.imports.pasteImages(clip, wx, wy, null);
                a.imports.pasteText(clip, wx, wy + 40, null);
            });
        }
        labels.add("新建文字批注");
        actions.add(() -> a.dialogs.inputMultiline("新建文字批注", "", s -> a.board.insertTextAt(s, wx, wy, null)));
        labels.add("从相册插入图片");
        actions.add(() -> {
            a.imports.pendingPasteX = wx;
            a.imports.pendingPasteY = wy;
            a.imports.hasPendingPaste = true;
            a.pickFile(MainActivity.PICK_IMAGE, "image/*");
        });
        a.dialogs.choose(clip.isEmpty() ? "画布（剪贴板为空）" : "粘贴到此处",
                labels.toArray(new String[0]), i -> actions.get(i).run());
    }

    void textItemMenu(Item it) {
        String preview = it.text == null ? "" : it.text.replace('\n', ' ').trim();
        if (preview.length() > 16) preview = preview.substring(0, 16) + "…";
        String[] labels = {"编辑文字", "修改文字颜色", "复制文字到剪贴板", "选中 / 调整大小与绑定", "在此处粘贴", "删除文字批注"};
        a.dialogs.choose(preview.isEmpty() ? "文字批注" : preview, labels, i -> {
            if (i == 0) a.dialogs.inputMultiline("编辑文字", it.text == null ? "" : it.text, s -> a.board.editTextItem(it, s));
            else if (i == 1) a.dialogs.choose("选择文字颜色", new String[]{"深墨黑", "重点蓝", "醒目红", "自定义颜色"}, c -> {
                if (c == 0) a.board.recolorItem(it, MainActivity.INK);
                else if (c == 1) a.board.recolorItem(it, MainActivity.BLUE);
                else if (c == 2) a.board.recolorItem(it, a.toolbar.swatches[0]);
                else colorDialogForItem(it);
            });
            else if (i == 2) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("枝墨文字", it.text == null ? "" : it.text));
                    a.toast("已复制文字");
                }
            } else if (i == 3) a.board.selectOne(it);
            else if (i == 4) {
                RectF r = it.world();
                canvasMenu(r.right + 28, r.centerY());
            } else a.board.deleteOne(it);
        });
    }

    void colorDialogForItem(Item it) {
        ColorPicker.HsvView picker = a.colors.new HsvView(a, it.color);
        LinearLayout box = a.dialogs.column();
        box.addView(picker, new LinearLayout.LayoutParams(-1, a.dp(260)));
        new AlertDialog.Builder(a).setTitle("选择文字颜色").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("使用", (d, w) -> a.board.recolorItem(it, Color.HSVToColor(picker.hsv))).show();
    }

    void addNode(Node parent, int index) {
        a.dialogs.input("新节点标题", "新节点", s -> {
            Node child = new Node(s);
            ArrayList<Node> list = parent == null ? a.board.doc.roots : parent.kids;
            boolean collapsed = parent != null && parent.collapsed;
            int at = Math.min(index, list.size());
            a.board.edit(() -> {
                child.parent = parent;
                if (parent != null) parent.collapsed = false;
                list.add(at, child);
            }, () -> {
                list.remove(child);
                if (parent != null) parent.collapsed = collapsed;
                if (a.board.pinned == child) a.board.pinned = null;
            });
            a.board.focus(child);
        });
    }

    void collect(Node n, Set<Node> out) {
        out.add(n);
        for (Node k : n.kids) collect(k, out);
    }

    void moveNode(Node n) {
        HashSet<Node> excluded = new HashSet<>();
        collect(n, excluded);
        pickNode("移动到（作为其子节点）", false, excluded, target -> {
            Node old = n.parent;
            ArrayList<Node> from = old == null ? a.board.doc.roots : old.kids;
            int at = from.indexOf(n);
            boolean collapsed = target.collapsed;
            a.board.settleNow();
            float rx = n.rx, ry = n.ry;
            a.board.edit(() -> {
                // 根节点的 rx/ry 是画布坐标，挂到别的节点下后不能当作手动间距
                if (old == null) { n.rx = 0f; n.ry = 0f; }
                from.remove(n);
                target.collapsed = false;
                target.kids.add(n);
                n.parent = target;
            }, () -> {
                target.kids.remove(n);
                target.collapsed = collapsed;
                from.add(at, n);
                n.parent = old;
                n.rx = rx;
                n.ry = ry;
            });
            a.board.focus(n);
        });
    }

    void deleteNode(Node n) {
        Doc d = a.board.doc;
        ArrayList<Node> list = n.parent == null ? d.roots : n.parent.kids;
        int at = list.indexOf(n);
        if (at < 0) return;
        HashSet<Node> gone = new HashSet<>();
        collect(n, gone);
        ArrayList<Item> before = new ArrayList<>(d.items), after = new ArrayList<>();
        for (Item it : before) if (it.owner == null || !gone.contains(it.owner)) after.add(it);
        if (gone.contains(a.board.pinned)) a.board.pinned = null;
        a.board.clearSelection();
        a.board.edit(() -> {
            list.remove(n);
            d.items.clear();
            d.items.addAll(after);
        }, () -> {
            list.add(at, n);
            d.items.clear();
            d.items.addAll(before);
        });
    }

    void selectionMenu() {
        if (a.board.selected == null || a.board.selected.isEmpty()) {
            a.toast("请先用“框选”选择内容");
            return;
        }
        a.dialogs.choose("已选 " + a.board.selected.size() + " 项",
                new String[]{"绑定节点 · 拖到目标","复制","解绑","删除","取消选择"}, a.board.menu::action);
    }
}
