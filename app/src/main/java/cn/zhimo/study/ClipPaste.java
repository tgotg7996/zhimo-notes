package cn.zhimo.study;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.text.Html;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads plain text, HTML, image/text content URIs, and inline data:image payloads from the system clipboard.
final class ClipPaste {
    private static final int MAX_INLINE_IMAGE_BYTES = 16 << 20;
    private static final Pattern HTML_IMG_SRC = Pattern.compile(
            "<img[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    static final class Payload {
        final ArrayList<Uri> imageUris = new ArrayList<>();
        final ArrayList<byte[]> inlineImages = new ArrayList<>();
        final ArrayList<Uri> textUris = new ArrayList<>();
        String text = "";

        int imageCount() { return imageUris.size() + inlineImages.size(); }
        boolean hasImages() { return imageCount() > 0; }
        boolean hasText() { return (text != null && text.length() > 0) || !textUris.isEmpty(); }
        boolean isEmpty() { return !hasImages() && !hasText(); }

        String textPreview() {
            if (text == null || text.isEmpty()) return "文本文件";
            String single = text.replace('\n', ' ').replaceAll("\\s+", " ").trim();
            return single.length() > 16 ? single.substring(0, 16) + "…" : single;
        }
    }

    static Payload read(Context context) {
        Payload out = new Payload();
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return out;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return out;
            parseClip(context, clip, out);
        } catch (Throwable ignored) {
            // Clipboard may be restricted or empty; return whatever was collected safely.
        }
        return out;
    }

    static void parseClip(Context context, ClipData clip, Payload out) {
        ClipDescription desc = clip.getDescription();
        ContentResolver resolver = context.getContentResolver();
        LinkedHashSet<Uri> imgSet = new LinkedHashSet<>();
        LinkedHashSet<Uri> txtSet = new LinkedHashSet<>();
        StringBuilder textBuf = new StringBuilder();
        boolean descImage = hasMimePrefix(desc, "image/");

        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            if (item == null) continue;

            Uri uri = item.getUri();
            boolean uriHandledAsMedia = false;
            if (uri != null) {
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                if ("content".equals(scheme) || "file".equals(scheme)) {
                    String mime = safeType(resolver, uri);
                    if ((mime != null && mime.startsWith("image/"))
                            || looksLikeImagePath(uri)
                            || (mime == null && descImage)) {
                        imgSet.add(uri);
                        uriHandledAsMedia = true;
                    } else if (mime != null && mime.startsWith("text/")) {
                        txtSet.add(uri);
                        uriHandledAsMedia = true;
                    } else if ("content".equals(scheme)) {
                        // Unknown content:// provider: probe bytes on paste (image first, then UTF-8 text).
                        imgSet.add(uri);
                        uriHandledAsMedia = true;
                    } else {
                        appendText(textBuf, uri.toString());
                    }
                } else if ("data".equals(scheme)) {
                    byte[] decoded = decodeDataImage(uri.toString());
                    if (decoded != null) {
                        out.inlineImages.add(decoded);
                        uriHandledAsMedia = true;
                    }
                } else {
                    appendText(textBuf, uri.toString());
                }
            }

            String html = item.getHtmlText();
            if (html != null && !html.isEmpty()) {
                Matcher m = HTML_IMG_SRC.matcher(html);
                while (m.find()) {
                    String src = m.group(1);
                    if (src == null) continue;
                    String trimmed = src.trim();
                    if (trimmed.startsWith("data:image/")) {
                        byte[] decoded = decodeDataImage(trimmed);
                        if (decoded != null) out.inlineImages.add(decoded);
                    } else if (trimmed.startsWith("content://")) {
                        try { imgSet.add(Uri.parse(trimmed)); } catch (Exception ignored) { }
                    }
                }
            }

            CharSequence raw = item.getText();
            String s = raw == null ? "" : raw.toString().trim();
            if (s.startsWith("data:image/") && s.contains(";base64,")) {
                byte[] decoded = decodeDataImage(s);
                if (decoded != null) {
                    out.inlineImages.add(decoded);
                    continue;
                }
            }
            if (!s.isEmpty()) {
                appendText(textBuf, s);
            } else if (html != null && !html.trim().isEmpty()) {
                String plain = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
                        .toString().replace('\uFFFC', ' ').trim();
                if (!plain.isEmpty()) appendText(textBuf, plain);
            } else if (!uriHandledAsMedia) {
                try {
                    CharSequence coerced = item.coerceToText(context);
                    if (coerced != null) {
                        String c = coerced.toString().trim();
                        if (!c.isEmpty() && !c.startsWith("content://")) appendText(textBuf, c);
                    }
                } catch (Throwable ignored) { }
            }
        }

        out.imageUris.addAll(imgSet);
        out.textUris.addAll(txtSet);
        out.text = textBuf.toString().trim();
    }

    private static void appendText(StringBuilder sb, String piece) {
        if (piece == null || piece.isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(piece);
    }

    private static String safeType(ContentResolver resolver, Uri uri) {
        try { return resolver.getType(uri); } catch (Throwable t) { return null; }
    }

    private static boolean hasMimePrefix(ClipDescription desc, String prefix) {
        if (desc == null) return false;
        for (int i = 0; i < desc.getMimeTypeCount(); i++) {
            String m = desc.getMimeType(i);
            if (m != null && m.toLowerCase(Locale.ROOT).startsWith(prefix)) return true;
        }
        return false;
    }

    private static boolean looksLikeImagePath(Uri uri) {
        String s = uri.getLastPathSegment();
        if (s == null) s = uri.toString();
        String low = s.toLowerCase(Locale.ROOT);
        int q = low.indexOf('?');
        if (q >= 0) low = low.substring(0, q);
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                || low.endsWith(".webp") || low.endsWith(".gif") || low.endsWith(".bmp")
                || low.endsWith(".heic") || low.endsWith(".heif") || low.endsWith(".avif");
    }

    static byte[] decodeDataImage(String dataUri) {
        if (dataUri == null) return null;
        int comma = dataUri.indexOf(',');
        if (comma < 0) return null;
        String header = dataUri.substring(0, comma).toLowerCase(Locale.ROOT);
        if (!header.startsWith("data:image/") || !header.contains(";base64")) return null;
        String b64 = dataUri.substring(comma + 1).trim();
        if (b64.isEmpty() || b64.length() > (MAX_INLINE_IMAGE_BYTES * 4L / 3L)) return null;
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            return bytes != null && bytes.length > 0 && bytes.length <= MAX_INLINE_IMAGE_BYTES ? bytes : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String tryUtf8Text(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 262144) return null;
        for (byte b : bytes) if (b == 0) return null;
        String s = new String(bytes, StandardCharsets.UTF_8);
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        int bad = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\uFFFD') bad++;
        if (bad > Math.max(2, s.length() / 20)) return null;
        String clean = s.trim();
        return clean.isEmpty() ? null : clean;
    }
}
