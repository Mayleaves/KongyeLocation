package io.virtualapp.sys;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Retains the incoming activity grant until readable host-owned copies are ready. */
final class IncomingShare {
    final String action;
    final String mime;
    final List<Uri> sources;
    final CharSequence text, subject, title;
    final String html;
    private final List<File> staged = new ArrayList<>();

    IncomingShare(Context context, Intent incoming) throws IOException {
        String inputAction = incoming.getAction();
        if (!Intent.ACTION_SEND.equals(inputAction) && !Intent.ACTION_SEND_MULTIPLE.equals(inputAction)
                && !Intent.ACTION_VIEW.equals(inputAction)) throw new IOException("不支持的分享方式");
        LinkedHashSet<Uri> items = new LinkedHashSet<>();
        if (Intent.ACTION_VIEW.equals(inputAction)) add(items, incoming.getData());
        else {
            if (Intent.ACTION_SEND_MULTIPLE.equals(inputAction)) {
                ArrayList<Uri> streams = incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (streams != null) for (Uri uri : streams) add(items, uri);
            } else add(items, incoming.getParcelableExtra(Intent.EXTRA_STREAM));
            ClipData clip = incoming.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) add(items, clip.getItemAt(i).getUri());
        }
        if (items.size() > 100) throw new IOException("一次最多选择 100 个文件");
        sources = new ArrayList<>(items);
        action = Intent.ACTION_SEND.equals(inputAction) && sources.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : inputAction;
        text = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT);
        subject = incoming.getCharSequenceExtra(Intent.EXTRA_SUBJECT);
        title = incoming.getCharSequenceExtra(Intent.EXTRA_TITLE);
        html = incoming.getStringExtra(Intent.EXTRA_HTML_TEXT);
        if (sources.isEmpty() && TextUtils.isEmpty(text)) throw new IOException("没有收到可打开的文件或文字");
        String type = incoming.getType();
        if (TextUtils.isEmpty(type) && !sources.isEmpty()) type = context.getContentResolver().getType(sources.get(0));
        mime = TextUtils.isEmpty(type) ? (sources.isEmpty() ? "text/plain" : "application/octet-stream") : type;
    }
    private static void add(LinkedHashSet<Uri> items, Uri uri) throws IOException {
        if (uri == null) return;
        if (!"content".equalsIgnoreCase(uri.getScheme()) && !"file".equalsIgnoreCase(uri.getScheme()))
            throw new IOException("请选择本地文件或文件提供程序中的文件");
        items.add(uri);
    }
    Intent queryIntent(String targetAction) {
        Intent intent = new Intent(targetAction).setType(mime);
        if (Intent.ACTION_VIEW.equals(targetAction) && !sources.isEmpty()) intent.setDataAndType(sources.get(0), mime);
        return intent;
    }
    Intent prepare(Context context, String targetAction, AtomicBoolean cancelled) throws IOException {
        ArrayList<Uri> copies = new ArrayList<>();
        File root = IncomingFileProvider.root(context);
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法准备分享文件");
        prune(root);
        long budget = Math.max(0, root.getUsableSpace() - 64L * 1024 * 1024);
        long copied = 0;
        for (Uri source : sources) {
            if (cancelled.get()) throw new CancellationException();
            String name = displayName(context, source);
            String type = context.getContentResolver().getType(source);
            if (TextUtils.isEmpty(type)) type = mime;
            String token = UUID.randomUUID().toString();
            File dir = new File(root, token), metadata = new File(root, token + ".mime");
            if (!dir.mkdir()) throw new IOException("无法准备分享文件");
            staged.add(dir); staged.add(metadata);
            File output = new File(dir, name);
            try (InputStream in = open(context, source); FileOutputStream out = new FileOutputStream(output)) {
                if (in == null) throw new IOException("无法读取分享文件，请从来源应用重新分享");
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (cancelled.get()) throw new CancellationException();
                    copied += count;
                    if (copied > budget) throw new IOException("手机存储空间不足，无法准备分享文件");
                    out.write(buffer, 0, count);
                }
            }
            Files.write(metadata.toPath(), type.getBytes(StandardCharsets.UTF_8));
            copies.add(IncomingFileProvider.uri(context, token, name));
        }
        Intent result = queryIntent(targetAction);
        result.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (text != null) result.putExtra(Intent.EXTRA_TEXT, text);
        if (subject != null) result.putExtra(Intent.EXTRA_SUBJECT, subject);
        if (title != null) result.putExtra(Intent.EXTRA_TITLE, title);
        if (html != null) result.putExtra(Intent.EXTRA_HTML_TEXT, html);
        if (!copies.isEmpty()) {
            ClipData clip = new ClipData("分享文件", new String[]{mime}, new ClipData.Item(copies.get(0)));
            for (int i = 1; i < copies.size(); i++) clip.addItem(new ClipData.Item(copies.get(i)));
            result.setClipData(clip);
            if (Intent.ACTION_VIEW.equals(targetAction)) result.setDataAndType(copies.get(0), mime);
            else if (Intent.ACTION_SEND_MULTIPLE.equals(targetAction)) result.putParcelableArrayListExtra(Intent.EXTRA_STREAM, copies);
            else result.putExtra(Intent.EXTRA_STREAM, copies.get(0));
        }
        return result;
    }
    private InputStream open(Context context, Uri uri) throws IOException {
        if ("content".equalsIgnoreCase(uri.getScheme())) return context.getContentResolver().openInputStream(uri);
        File file = new File(uri.getPath()).getCanonicalFile();
        String external = Environment.getExternalStorageDirectory().getCanonicalPath() + File.separator;
        if (!file.getPath().startsWith(external)) throw new IOException("请通过系统文件选择器分享该文件");
        return new FileInputStream(file);
    }
    private String displayName(Context context, Uri uri) {
        String name = null;
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (RuntimeException ignored) { }
        if (TextUtils.isEmpty(name)) name = uri.getLastPathSegment();
        if (TextUtils.isEmpty(name)) name = "分享文件";
        name = name.replaceAll("[\\\\/\\p{Cntrl}:*?\"<>|]", "_");
        if (name.equals(".") || name.equals("..")) name = "分享文件";
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && name.length() - dot < 16 ? name.substring(dot) : "";
        String stem = extension.isEmpty() ? name : name.substring(0, dot);
        while ((stem + extension).getBytes(StandardCharsets.UTF_8).length > 200)
            stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
        name = stem + extension;
        if (!name.contains(".")) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.toLowerCase(Locale.ROOT));
            if (!TextUtils.isEmpty(ext)) name += "." + ext;
        }
        return name;
    }
    String previewTitle(Context context) {
        if (!sources.isEmpty()) {
            String first = displayName(context, sources.get(0));
            return sources.size() == 1 ? first : first + " 等 " + sources.size() + " 个文件";
        }
        if (!TextUtils.isEmpty(subject)) return subject.toString().trim();
        if (!TextUtils.isEmpty(title)) return title.toString().trim();
        if (!TextUtils.isEmpty(text)) {
            String line = text.toString().trim().replace('\n', ' ');
            return line.length() > 48 ? line.substring(0, 48) + "…" : line;
        }
        return "分享内容";
    }
    String previewBadge() {
        if (!sources.isEmpty()) {
            return sources.size() + " 个文件";
        }
        String content = text == null ? "" : text.toString().trim();
        if (content.startsWith("http://") || content.startsWith("https://")) return "链接";
        return "文字";
    }
    void discard() { for (File file : staged) remove(file); staged.clear(); }
    private static void prune(File root) {
        File[] entries = root.listFiles();
        if (entries == null) return;
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        for (File entry : entries) if (entry.lastModified() < cutoff
                && entry.getName().matches("[0-9a-f-]{36}(\\.mime)?")) remove(entry);
    }
    private static void remove(File file) {
        File[] children = file.isDirectory() ? file.listFiles() : null;
        if (children != null) for (File child : children) if (child.isFile()) child.delete();
        file.delete();
    }
}
