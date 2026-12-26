package cn.zhimo.study;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.UUID;

/** 一切外部内容进画布：粘贴、相册图片、拖放、分享和电脑推送。 */
final class Imports {
    private final MainActivity a;
    float pendingPasteX, pendingPasteY;
    boolean hasPendingPaste;
    final ArrayList<Intent> held = new ArrayList<>();

    Imports(MainActivity a) { this.a = a; }

    void pasteIntoNode(Node n) {
        ClipPaste.Payload clip = ClipPaste.read(a);
        if (clip.isEmpty()) {
            a.toast("剪贴板为空，请先复制文字或图片");
            return;
        }
        float wx = n.x + n.w + 48, wy = n.y;
        if (clip.hasImages() && !clip.hasText()) {
            pasteImages(clip, wx, wy, n);
            return;
        }
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (clip.hasImages()) {
            String suffix = clip.imageCount() > 1 ? "（" + clip.imageCount() + " 张）" : "";
            labels.add("粘贴图片" + suffix + "（绑定此节点）");
            actions.add(() -> pasteImages(clip, wx, wy, n));
        }
        if (clip.hasText()) {
            labels.add("粘贴为文字批注（绑定此节点）");
            actions.add(() -> pasteText(clip, wx, wy, n));
            labels.add("粘贴为子节点");
            actions.add(() -> pasteTextAsNode(clip, wx, wy, n));
        }
        if (clip.hasImages() && clip.hasText()) {
            labels.add("图片和文字全部粘贴");
            actions.add(() -> {
                pasteImages(clip, wx, wy, n);
                pasteText(clip, wx, wy + 40, n);
            });
        }
        String heading = n.title.length() > 12 ? n.title.substring(0, 12) + "…" : n.title;
        a.dialogs.choose("粘贴到「" + heading + "」", labels.toArray(new String[0]), i -> actions.get(i).run());
    }

    void pasteImages(ClipPaste.Payload clip, float wx, float wy, Node owner) {
        int index = 0;
        for (byte[] bytes : clip.inlineImages) {
            float dx = index * 24f, dy = index * 24f;
            importImageBytes(bytes, wx + dx, wy + dy, owner);
            index++;
        }
        for (Uri uri : clip.imageUris) {
            float dx = index * 24f, dy = index * 24f;
            importClipUri(uri, wx + dx, wy + dy, owner);
            index++;
        }
    }

    void pasteText(ClipPaste.Payload clip, float wx, float wy, Node owner) {
        if (clip.text != null && !clip.text.isEmpty()) {
            a.board.insertTextAt(clip.text, wx, wy, owner);
        }
        int offset = (clip.text != null && !clip.text.isEmpty()) ? 1 : 0;
        for (Uri uri : clip.textUris) {
            importTextUri(uri, wx, wy + offset * 48f, owner, false);
            offset++;
        }
    }

    void pasteTextAsNode(ClipPaste.Payload clip, float wx, float wy, Node forcedParent) {
        if (clip.text != null && !clip.text.isEmpty()) {
            addPastedNode(clip.text, wx, wy, forcedParent);
            return;
        }
        if (!clip.textUris.isEmpty()) {
            importTextUri(clip.textUris.get(0), wx, wy, forcedParent, true);
        }
    }

    void addPastedNode(String raw, float wx, float wy, Node forcedParent) {
        String clean = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.isEmpty()) return;
        Node parent = forcedParent != null ? forcedParent : a.board.maps.nearest(wx, wy);
        Node child = new Node(clean);
        ArrayList<Node> list = parent == null ? a.board.doc.roots : parent.kids;
        boolean collapsed = parent != null && parent.collapsed;
        int at = list.size();
        if (parent == null) {
            child.rx = wx;
            child.ry = wy;
        }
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
    }

    void importImage(Uri uri) {
        importImageAt(uri, a.board.doc == null ? 0 : a.board.doc.cx, a.board.doc == null ? 0 : a.board.doc.cy, null);
    }

    void importImageAt(Uri uri, float wx, float wy, Node owner) {
        Doc target = a.board.doc;
        InputStream opened;
        try {
            opened = a.getContentResolver().openInputStream(uri);
        } catch (Throwable e) {
            a.toast("无法读取该图片");
            return;
        }
        if (opened == null) {
            a.toast("无法读取该图片");
            return;
        }
        a.pictures.decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = a.store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                try (InputStream in = opened;
                     FileOutputStream out = new FileOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    long total = 0;
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        total += n;
                        if (total > (64L << 20)) throw new IOException("图片过大");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
                int[] size = new int[2];
                Bitmap preview = a.pictures.decode(file, 1024, size);
                a.ui.post(() -> {
                    if (a.board.doc == target && !a.isDestroyed()) {
                        a.pictures.cache.put(name + "@1024", preview);
                        a.board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                    } else file.delete();
                });
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                a.ui.post(() -> a.toast("图片导入失败"));
            }
        });
    }

    boolean handleDrop(DragEvent event) {
        if (a.board == null || a.board.doc == null || a.isBlank() || event == null) return false;
        ClipData clip = event.getClipData();
        if (clip == null || clip.getItemCount() == 0) return false;
        float wx = a.board.screenToWorldX(event.getX());
        float wy = a.board.screenToWorldY(event.getY());
        DragAndDropPermissions perms = null;
        try {
            perms = a.requestDragAndDropPermissions(event);
            ClipPaste.Payload payload = new ClipPaste.Payload();
            ClipPaste.parseClip(a, clip, payload);
            if (payload.isEmpty()) return false;
            if (payload.hasImages()) pasteImages(payload, wx, wy, null);
            if (payload.hasText()) pasteText(payload, wx, payload.hasImages() ? wy + 40f : wy, null);
            return true;
        } finally {
            if (perms != null) {
                try { perms.release(); } catch (Throwable ignored) { }
            }
        }
    }

    void handleShareIntent(Intent intent) {
        if (intent == null || a.board == null || a.board.doc == null) return;
        if (a.updater != null && a.updater.handle(intent)) return;
        String action = intent.getAction();
        if (MainActivity.ACTION_USB_PASTE.equals(action) || Intent.ACTION_SEND.equals(action)
                || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            if (a.isBlank()) {
                // 先记下来，打开笔记后再插入
                held.add(new Intent(intent));
                intent.setAction(Intent.ACTION_MAIN);
                a.toast("先打开一个笔记，内容会插进去");
                return;
            }
            Pop.closeAll(a);
            a.library.hide();
        }
        if (MainActivity.ACTION_USB_PASTE.equals(action)) {
            String fileName = intent.getStringExtra("file");
            intent.setAction(Intent.ACTION_MAIN);
            importInboxFile(fileName);
            return;
        }
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        float wx = a.board.doc.cx, wy = a.board.doc.cy;
        boolean handled = false;
        if (Intent.ACTION_SEND.equals(action)) {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) {
                importClipUri(stream, wx, wy, null);
                handled = true;
            }
            CharSequence extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (extraText != null && extraText.toString().trim().length() > 0) {
                a.board.insertTextAt(extraText.toString(), wx, handled ? wy + 48f : wy, null);
                handled = true;
            }
        } else {
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) {
                int idx = 0;
                for (Uri u : streams) {
                    if (u == null) continue;
                    importClipUri(u, wx + idx * 28f, wy + idx * 28f, null);
                    idx++;
                    handled = true;
                }
            }
        }
        if (handled) intent.setAction(Intent.ACTION_MAIN);
    }

    void importInboxFile(String fileName) {
        if (fileName == null || !fileName.matches("[A-Za-z0-9._-]{1,80}")) {
            a.toast("电脑推送文件名无效");
            return;
        }
        File extCache = a.getExternalCacheDir();
        if (extCache == null) {
            a.toast("无法访问应用缓存目录");
            return;
        }
        File inbox = new File(extCache, "inbox");
        File src = new File(inbox, fileName);
        if (!src.isFile()) {
            a.toast("未找到推送的文件");
            return;
        }
        if (fileName.endsWith(Slides.SUFFIX)) {
            a.slides.open(src);
            return;
        }
        Doc target = a.board.doc;
        float wx = target.cx, wy = target.cy;
        boolean asText = fileName.toLowerCase(Locale.ROOT).endsWith(".txt");
        a.pictures.decoder.execute(() -> {
            try {
                if (!src.getCanonicalPath().startsWith(inbox.getCanonicalPath() + File.separator)) {
                    return;
                }
                if (asText) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    try (InputStream in = new FileInputStream(src)) {
                        byte[] buf = new byte[16384];
                        int total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > 262144) break;
                            bos.write(buf, 0, n);
                        }
                    } finally {
                        src.delete();
                    }
                    String text = ClipPaste.tryUtf8Text(bos.toByteArray());
                    a.ui.post(() -> {
                        if (a.board.doc != target || a.isDestroyed()) return;
                        if (text == null) a.toast("推送文字为空或无法识别");
                        else {
                            a.board.insertTextAt(text, wx, wy, null);
                            a.toast("已从电脑插入文字");
                        }
                    });
                    return;
                }
                String name = UUID.randomUUID().toString() + ".img";
                File folder = a.store.images(), dest = new File(folder, name);
                try {
                    folder.mkdirs();
                    try (InputStream in = new FileInputStream(src);
                         FileOutputStream out = new FileOutputStream(dest)) {
                        byte[] buf = new byte[65536];
                        long total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > (64L << 20)) throw new IOException("图片过大");
                            out.write(buf, 0, n);
                        }
                        out.getFD().sync();
                    } finally {
                        src.delete();
                    }
                    int[] size = new int[2];
                    Bitmap preview = a.pictures.decode(dest, 1024, size);
                    a.ui.post(() -> {
                        if (a.board.doc == target && !a.isDestroyed()) {
                            a.pictures.cache.put(name + "@1024", preview);
                            a.board.insertImageAt(name, size[0], size[1], wx, wy, null);
                            a.toast("已从电脑插入图片");
                        } else dest.delete();
                    });
                } catch (Exception | OutOfMemoryError e) {
                    dest.delete();
                    a.ui.post(() -> a.toast("电脑图片解码失败"));
                }
            } catch (Exception e) {
                src.delete();
                a.ui.post(() -> a.toast("读取电脑推送内容失败"));
            }
        });
    }

    InputStream openClipStream(Uri uri) {
        ContentResolver resolver = a.getContentResolver();
        LinkedHashSet<String> mimes = new LinkedHashSet<>();
        try {
            String[] streamTypes = resolver.getStreamTypes(uri, "image/*");
            if (streamTypes != null) for (String m : streamTypes) if (m != null && !m.isEmpty()) mimes.add(m);
        } catch (Throwable ignored) { }
        try {
            String direct = resolver.getType(uri);
            if (direct != null && !direct.isEmpty()) mimes.add(direct);
        } catch (Throwable ignored) { }
        mimes.add("image/*");
        mimes.add("*/*");
        for (String mime : mimes) {
            AssetFileDescriptor afd = null;
            try {
                afd = resolver.openTypedAssetFileDescriptor(uri, mime, null);
                if (afd != null) return afd.createInputStream();
            } catch (Throwable ignored) {
                if (afd != null) try { afd.close(); } catch (Throwable ignored2) { }
            }
        }
        try {
            InputStream in = resolver.openInputStream(uri);
            if (in != null) return in;
        } catch (Throwable ignored) { }
        try {
            ParcelFileDescriptor pfd = resolver.openFileDescriptor(uri, "r");
            if (pfd != null) return new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        } catch (Throwable ignored) { }
        return null;
    }

    void importClipUri(Uri uri, float wx, float wy, Node owner) {
        Doc target = a.board.doc;
        InputStream opened = openClipStream(uri);
        if (opened == null) {
            if ("com.xiaomi.continuity.universal.clipboard".equals(uri.getAuthority())) {
                a.toast("小米互联跨设备图片受系统白名单限制，请拖入画布或用「分享 → 枝墨笔记」插入");
            } else {
                a.toast("无法读取剪贴板内容");
            }
            return;
        }
        a.pictures.decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = a.store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                long total = 0;
                try (InputStream in = opened;
                     FileOutputStream out = new FileOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        total += n;
                        if (total > (64L << 20)) throw new IOException("内容过大");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
                try {
                    int[] size = new int[2];
                    Bitmap preview = a.pictures.decode(file, 1024, size);
                    a.ui.post(() -> {
                        if (a.board.doc == target && !a.isDestroyed()) {
                            a.pictures.cache.put(name + "@1024", preview);
                            a.board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                        } else file.delete();
                    });
                    return;
                } catch (Exception notImage) {
                    if (total > 0 && total <= 262144) {
                        byte[] raw = new byte[(int) total];
                        try (InputStream fis = new FileInputStream(file)) {
                            int off = 0;
                            while (off < raw.length) {
                                int r = fis.read(raw, off, raw.length - off);
                                if (r < 0) break;
                                off += r;
                            }
                        }
                        file.delete();
                        String asText = ClipPaste.tryUtf8Text(raw);
                        if (asText != null) {
                            a.ui.post(() -> {
                                if (a.board.doc == target && !a.isDestroyed()) a.board.insertTextAt(asText, wx, wy, owner);
                            });
                            return;
                        }
                    } else file.delete();
                    a.ui.post(() -> a.toast("不支持该剪贴板格式"));
                }
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                a.ui.post(() -> a.toast("粘贴失败"));
            }
        });
    }

    void importImageBytes(byte[] bytes, float wx, float wy, Node owner) {
        if (bytes == null || bytes.length == 0) return;
        Doc target = a.board.doc;
        a.pictures.decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = a.store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(bytes);
                    out.getFD().sync();
                }
                int[] size = new int[2];
                Bitmap preview = a.pictures.decode(file, 1024, size);
                a.ui.post(() -> {
                    if (a.board.doc == target && !a.isDestroyed()) {
                        a.pictures.cache.put(name + "@1024", preview);
                        a.board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                    } else file.delete();
                });
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                a.ui.post(() -> a.toast("图片粘贴失败"));
            }
        });
    }

    void importTextUri(Uri uri, float wx, float wy, Node owner, boolean asNode) {
        Doc target = a.board.doc;
        InputStream opened;
        try {
            opened = a.getContentResolver().openInputStream(uri);
        } catch (Throwable e) {
            a.toast("无法读取剪贴板文本");
            return;
        }
        if (opened == null) return;
        a.pictures.decoder.execute(() -> {
            try (InputStream in = opened; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > 262144) break;
                    bos.write(buf, 0, n);
                }
                String text = ClipPaste.tryUtf8Text(bos.toByteArray());
                if (text == null) {
                    a.ui.post(() -> a.toast("剪贴板文本无法识别"));
                    return;
                }
                a.ui.post(() -> {
                    if (a.board.doc != target || a.isDestroyed()) return;
                    if (asNode) addPastedNode(text, wx, wy, owner);
                    else a.board.insertTextAt(text, wx, wy, owner);
                });
            } catch (Exception e) {
                a.ui.post(() -> a.toast("粘贴文字失败"));
            }
        });
    }
}
