package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.TextView;
import java.io.*;
import java.util.Arrays;

/** Creates and deletes only its own tiny PNG, testing the actual framework scan callback. */
public final class SavedMediaProbeActivity extends Activity {
    private File source;
    private Uri published;
    private TextView text;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);text=new TextView(this);text.setText("正在检查自建图片保存…");setContentView(text);
        if(state!=null)return;
        new Thread(()->{
            try {
                File dir=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"KongyeSelfTest");
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create self-test folder");
                source=new File(dir,"kongye-selftest-"+System.currentTimeMillis()+".png");
                Bitmap bitmap=Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888);bitmap.eraseColor(0xff2a7aaf);
                try(OutputStream output=new FileOutputStream(source)){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("PNG write failed");}finally{bitmap.recycle();}
                MediaScannerConnection.scanFile(this,new String[]{source.getAbsolutePath()},new String[]{"image/png"},(path,uri)->{
                    published=uri;
                    try {
                        if(uri==null||!"media".equals(uri.getAuthority()))throw new IOException("No public media URI");
                        try(Cursor cursor=getContentResolver().query(uri,new String[]{"_id","is_pending"},null,null,null)){
                            if(cursor==null||!cursor.moveToFirst()||cursor.getInt(1)!=0)throw new IOException("Not visible in media index");
                        }
                        byte[] expected;
                        try(InputStream in=new FileInputStream(source)){expected=read(in);}
                        try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null||!Arrays.equals(expected,read(in)))throw new IOException("Public image bytes differ");}
                        MediaScannerConnection.scanFile(this,new String[]{source.getAbsolutePath()},null,(again,second)->{
                            if(!uri.equals(second)){fail("Duplicate scan URI changed");return;}
                            Log.i("KongyeSavedMediaProbe","PASS scan callback / visible MediaStore / identical PNG / duplicate scan");
                            runOnUiThread(()->text.setText("PASS 自建图片：公开相册索引、回读字节、重复扫描全部通过"));cleanup();
                        });
                    } catch(Exception error){fail(error.getClass().getSimpleName());}
                });
            }catch(Exception error){fail(error.getClass().getSimpleName());}
        },"SavedMediaSelfTest").start();
    }
    private static byte[] read(InputStream in)throws IOException{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}
    private void fail(String reason){Log.e("KongyeSavedMediaProbe","FAIL "+reason);runOnUiThread(()->text.setText("FAIL "+reason));cleanup();}
    private void cleanup(){if(published!=null)try{getContentResolver().delete(published,null,null);}catch(RuntimeException ignored){}if(source!=null)source.delete();}
}
