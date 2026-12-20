package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.widget.TextView;

/** Exercises actual guest service creation, binding tokens, rebind, unbind and stop. */
public final class ServiceProbeActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView text;
    private Intent service;
    private boolean bound, finished;
    private int connections;
    private IBinder remote;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name,IBinder binder) {
            remote=binder; connections++;
            handler.postDelayed(() -> check(),400);
        }
        @Override public void onServiceDisconnected(ComponentName name) { fail("Unexpected disconnection"); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); text=new TextView(this); text.setTextSize(18); text.setPadding(30,140,30,30);
        text.setText("服务生命周期回归检查…"); setContentView(text);
        service=new Intent(this,LifecycleProbeService.class);
        try { startService(service); bind(); } catch(RuntimeException error) { fail(error.toString()); }
        handler.postDelayed(() -> { if(!finished) fail("Timeout waiting for service callback"); },12000);
    }
    private void bind() {
        bound=bindService(service,connection,BIND_AUTO_CREATE);
        if(!bound) fail("bindService returned false");
    }
    private int[] snapshot() throws RemoteException {
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            if(!remote.transact(1,data,reply,0)) throw new RemoteException("Probe transaction rejected");
            reply.readException(); int[] result=new int[5]; for(int i=0;i<5;i++)result[i]=reply.readInt(); return result;
        } finally { data.recycle();reply.recycle(); }
    }
    private void check() {
        if(finished)return;
        try {
            int[] state=snapshot();
            if(state[0]!=1||state[1]!=1) { fail("start/bind callbacks mismatch");return; }
            if(connections==1) {
                unbindService(connection);bound=false;handler.postDelayed(this::bind,400);
            } else {
                if(state[2]!=1||state[3]!=1) {fail("unbind/rebind callbacks mismatch");return;}
                unbindService(connection);bound=false;stopService(service);
                handler.postDelayed(() -> {
                    try {
                        int[] stopped=snapshot();
                        if(stopped[2]!=2||stopped[4]!=1) {fail("stop/destroy callbacks mismatch " + java.util.Arrays.toString(stopped));return;}
                        finished=true;text.setText("PASS\nstart / bind / unbind / rebind / stop / destroy\n真实跨进程服务回调全部通过");
                        android.util.Log.i("KongyeServiceProbe","PASS start/bind/unbind/rebind/stop/destroy");
                    } catch(Exception error) {fail(error.toString());}
                },600);
            }
        } catch(Exception error) {fail(error.toString());}
    }
    private void fail(String reason) {finished=true;text.setText("FAIL: "+reason);android.util.Log.e("KongyeServiceProbe",reason);}
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if(bound)try{unbindService(connection);}catch(RuntimeException ignored){}
        if(service!=null)stopService(service);super.onDestroy();
    }
}
