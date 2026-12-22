package io.virtualapp.delegate;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;

import com.lody.virtual.client.hook.delegate.ComponentDelegate;
import com.lody.virtual.helper.utils.Reflect;

import java.io.File;


public class MyComponentDelegate implements ComponentDelegate {

    @Override
    public void beforeApplicationCreate(Application application) {
        WeComStorage.install(application);
        io.virtualapp.dev.GuestFilePaths.install(application);
        com.lody.virtual.client.hook.LocationServiceBinding.repair(application);
    }

    @Override
    public void afterApplicationCreate(Application application) {
        com.lody.virtual.client.hook.LocationServiceBinding.repair(application);
    }

    @Override
    public void beforeActivityCreate(Activity activity) {
        com.lody.virtual.client.hook.LocationServiceBinding.repair(activity);
    }

    @Override
    public void beforeActivityResume(Activity activity) {

    }

    @Override
    public void beforeActivityPause(Activity activity) {
        io.virtualapp.MeetingWindow.onPause(activity);
    }

    @Override
    public void beforeActivityDestroy(Activity activity) {

    }

    @Override
    public void afterActivityCreate(Activity activity) {
        io.virtualapp.ui.TaskAppearance.apply(activity);
        com.lody.virtual.client.hook.secondary.BaiduLocationAdapter.repairActivityLocationClients(activity);
    }

    @Override
    public void afterActivityResume(Activity activity) {
        com.lody.virtual.client.stub.CameraPermissionActivity.onGuestResume(activity);
        io.virtualapp.MeetingWindow.onResume(activity);
        io.virtualapp.ui.TaskAppearance.apply(activity);
        com.lody.virtual.client.hook.secondary.BaiduLocationAdapter.repairActivityLocationClients(activity);
        io.virtualapp.location.XiqueLocationDiagnostics.resumed(activity);
    }

    @Override
    public void afterActivityPause(Activity activity) {
        io.virtualapp.location.XiqueLocationDiagnostics.paused(activity);
    }

    @Override
    public void afterActivityDestroy(Activity activity) {
        io.virtualapp.location.XiqueLocationDiagnostics.stop(activity);
    }

    @Override
    public void onSendBroadcast(Intent intent) {

    }
}
