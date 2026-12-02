package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import java.util.ArrayList;

/** Native-only sender; never addresses contacts or creates a real message. */
public final class ShareSenderActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this); text.setText("正在分享自建测试文件…"); setContentView(text);
        if (state != null) return;
        String mode = getIntent().getStringExtra("mode");
        Uri first = Uri.parse("content://com.kongye.sandboxprobe.shareprobe/1");
        Uri second = Uri.parse("content://com.kongye.sandboxprobe.shareprobe/2");
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain");
        share.setClassName("com.kongye.sandbox", "io.virtualapp.sys.ShareBridgeActivity");
        if ("text".equals(mode)) share.putExtra(Intent.EXTRA_TEXT, "空叶分享文字自检");
        else {
            ClipData clip = ClipData.newRawUri("自建测试文件", first);
            if ("multiple".equals(mode)) {
                share.setAction(Intent.ACTION_SEND_MULTIPLE);
                ArrayList<Uri> items = new ArrayList<>(); items.add(first); items.add(second);
                share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, items);
                clip.addItem(new ClipData.Item(second));
            } else if ("view".equals(mode)) {
                share.setAction(Intent.ACTION_VIEW); share.setDataAndType(first, "text/plain");
            } else if (!"clip".equals(mode)) share.putExtra(Intent.EXTRA_STREAM, first);
            share.setClipData(clip); share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(share);
    }
}
