package com.lody.virtual.client.hook.proxies.input;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.os.IInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.hook.base.BinderInvocationProxy;
import com.lody.virtual.client.hook.base.Inject;

import mirror.com.android.internal.view.inputmethod.InputMethodManager;

/**
 * @author Lody
 */
@Inject(MethodProxies.class)
@TargetApi(Build.VERSION_CODES.JELLY_BEAN)

public class InputMethodManagerStub extends BinderInvocationProxy {

	public InputMethodManagerStub() {
		super(currentService(), Context.INPUT_METHOD_SERVICE);
	}

    private static IInterface currentService() {
        try {
            Class<?> invoker = Class.forName("android.view.inputmethod.IInputMethodManagerGlobalInvoker");
            Method get = invoker.getDeclaredMethod("getService"); get.setAccessible(true);
            return (IInterface) get.invoke(null);
        } catch (ReflectiveOperationException ignored) {
            return InputMethodManager.mService.get(VirtualCore.get().getContext().getSystemService(Context.INPUT_METHOD_SERVICE));
        }
    }

	@Override
	public void inject() throws Throwable {
		Object inputMethodManager = getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
		InputMethodManager.mService.set(inputMethodManager, getInvocationStub().getProxyInterface());
        try {
            Field cache = Class.forName("android.view.inputmethod.IInputMethodManagerGlobalInvoker").getDeclaredField("sServiceCache");
            cache.setAccessible(true); cache.set(null, getInvocationStub().getProxyInterface());
        } catch (ClassNotFoundException | NoSuchFieldException ignored) { }
		getInvocationStub().replaceService(Context.INPUT_METHOD_SERVICE);
	}


	@Override
	public boolean isEnvBad() {
		return currentService() != getInvocationStub().getProxyInterface();
	}

}
