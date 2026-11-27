package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.*;
import android.view.WindowManager;
import android.widget.TextView;
import java.lang.reflect.*;

/** Dispatches real framework window transactions without using the camera or attendance page. */
public final class WindowProbeActivity extends Activity {
    private TextView result;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        result = new TextView(this); result.setTextSize(18); result.setPadding(35,130,35,40);
        result.setText("窗口事务回归测试\n正在检查……"); setContentView(result);
        result.post(this::runCheck);
    }
    private void runCheck() {
        if (Build.VERSION.SDK_INT < 34) { result.setText("此检查需要 Android 14 及以上"); return; }
        try {
            Class<?> threadType = Class.forName("android.app.ActivityThread");
            Object thread = threadType.getMethod("currentActivityThread").invoke(null);
            Field executorField = threadType.getDeclaredField("mTransactionExecutor"); executorField.setAccessible(true);
            Object executor = executorField.get(thread);
            Field handlerField = executor.getClass().getDeclaredField("mTransactionHandler"); handlerField.setAccessible(true);
            Object transactionHandler = handlerField.get(executor);
            if (!transactionHandler.getClass().getName().equals("android.app.TransactionHandlerProxy"))
                throw new IllegalStateException("未运行在沙盒事务代理中");

            // Creating a context does not add an overlay or require drawing over other apps.
            Context windowContext = createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            IBinder token = (IBinder) Context.class.getMethod("getWindowContextToken").invoke(windowContext);
            if (token == null) throw new IllegalStateException("窗口上下文未返回 token");
            Configuration original = new Configuration(windowContext.getResources().getConfiguration());
            Configuration changed = new Configuration(original); changed.fontScale += 0.01f;
            try {
                dispatch(transactionHandler, token, changed);
                if (Math.abs(windowContext.getResources().getConfiguration().fontScale - changed.fontScale) > 0.001f)
                    throw new IllegalStateException("窗口配置未传递至系统上下文");
            } finally { dispatch(transactionHandler, token, original); }
            String pass = "PASS\n系统 WindowContextInfoChangeItem 已通过沙盒代理执行。\n临时窗口上下文配置已更新并恢复。";
            result.setText(pass); android.util.Log.i("KongyeWindowProbe", pass);
        } catch (Throwable failure) {
            while (failure instanceof InvocationTargetException && failure.getCause() != null) failure = failure.getCause();
            String message = "FAIL: " + failure.getClass().getSimpleName() + ": " + failure.getMessage();
            result.setText(message); android.util.Log.e("KongyeWindowProbe", message, failure);
        }
    }
    private void dispatch(Object handler, IBinder token, Configuration config) throws Exception {
        Class<?> infoType = Class.forName("android.window.WindowContextInfo");
        Parcelable info = (Parcelable) infoType.getConstructor(Configuration.class, int.class)
            .newInstance(config, getDisplay().getDisplayId());
        Class<?> itemType = Class.forName("android.app.servertransaction.WindowContextInfoChangeItem");
        Parcelable.Creator<?> creator = (Parcelable.Creator<?>) itemType.getField("CREATOR").get(null);
        Parcel parcel = Parcel.obtain();
        try {
            parcel.writeStrongBinder(token); parcel.writeTypedObject(info, 0); parcel.setDataPosition(0);
            Object item = creator.createFromParcel(parcel);
            Class<?> pendingType = Class.forName("android.app.servertransaction.PendingTransactionActions");
            itemType.getMethod("execute", Class.forName("android.app.ClientTransactionHandler"), pendingType)
                .invoke(item, handler, pendingType.getConstructor().newInstance());
        } finally { parcel.recycle(); }
    }
}
