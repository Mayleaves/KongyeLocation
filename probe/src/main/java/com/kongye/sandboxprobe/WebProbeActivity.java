package com.kongye.sandboxprobe;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.*;
import android.webkit.*;
import android.widget.*;
import java.net.*;
import java.util.concurrent.*;

/** Uses a public homepage only; never receives login URLs, cookies or verification codes. */
public final class WebProbeActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private WebView web;
    private String nativeResult = "检查中", webResult = "加载中", settingsResult="";
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(24,80,24,24);
        status = new TextView(this); status.setTextSize(15); root.addView(status,new LinearLayout.LayoutParams(-1,-2));
        Button close = new Button(this); close.setText("返回定位测试"); close.setOnClickListener(v -> finish()); root.addView(close);
        Button retry = new Button(this); retry.setText("按普通联网模式重试"); root.addView(retry);
        retry.setOnClickListener(v -> {
            try {
                web.getSettings().setBlockNetworkLoads(false);
                web.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                settingsResult="block="+web.getSettings().getBlockNetworkLoads()+", cache="+web.getSettings().getCacheMode();
                webResult="重新加载"; web.loadUrl("https://work.weixin.qq.com/"); show();
            }catch(RuntimeException e){webResult=e.getClass().getSimpleName();show();}
        });
        try {
            web = new WebView(this); root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
            settingsResult="block="+web.getSettings().getBlockNetworkLoads()+", cache="+web.getSettings().getCacheMode()
                    +", selfInternet="+checkSelfPermission(android.Manifest.permission.INTERNET)
                    +", pkgInternet="+getPackageManager().checkPermission(android.Manifest.permission.INTERNET,getPackageName());
            web.setWebViewClient(new WebViewClient() {
                @Override public void onPageStarted(WebView view,String url,Bitmap icon) { webResult="已开始加载"; show(); }
                @Override public void onPageFinished(WebView view,String url) {
                    if(!webResult.startsWith("错误"))webResult="加载完成，进度="+view.getProgress(); show();
                }
                @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error) {
                    if(request.isForMainFrame()) { webResult="错误 "+error.getErrorCode()+": "+error.getDescription(); show(); }
                }
                @Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse response) {
                    if(request.isForMainFrame()) { webResult="错误 HTTP "+response.getStatusCode(); show(); }
                }
                @Override public void onReceivedSslError(WebView view,SslErrorHandler callback,SslError error) {
                    callback.cancel(); webResult="错误 TLS "+error.getPrimaryError(); show();
                }
            });
            web.loadUrl("https://work.weixin.qq.com/");
        } catch(Throwable e) { webResult="错误 "+e.getClass().getSimpleName(); }
        setContentView(root); show();
        worker.execute(() -> {
            HttpURLConnection connection=null;
            try {
                InetAddress[] addresses=InetAddress.getAllByName("work.weixin.qq.com");
                connection=(HttpURLConnection)new URL("https://work.weixin.qq.com/").openConnection();
                connection.setConnectTimeout(8000);connection.setReadTimeout(8000);
                nativeResult="DNS="+addresses.length+" 个地址；HTTPS="+connection.getResponseCode();
            } catch(Exception e) { nativeResult="错误 "+e.getClass().getSimpleName(); }
            finally { if(connection!=null)connection.disconnect(); }
            runOnUiThread(this::show);
        });
        handler.postDelayed(() -> { show(); },15000);
    }
    private void show() {
        if(isFinishing()||status==null)return;
        String value="网页兼容性测试\n公开网址：work.weixin.qq.com\n原生连接："+nativeResult+"\nWebView："+webResult+"\n设置："+settingsResult;
        status.setText(value); android.util.Log.i("KongyeWebProbe",value);
    }
    @Override protected void onDestroy() { handler.removeCallbacksAndMessages(null);worker.shutdownNow();if(web!=null){web.stopLoading();web.destroy();}super.onDestroy(); }
}
