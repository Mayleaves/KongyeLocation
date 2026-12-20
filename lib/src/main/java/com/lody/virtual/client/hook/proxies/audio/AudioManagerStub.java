package com.lody.virtual.client.hook.proxies.audio;

import android.content.Context;

import com.lody.virtual.client.hook.base.BinderInvocationProxy;
import com.lody.virtual.client.hook.base.ReplaceLastPkgMethodProxy;
import com.lody.virtual.client.hook.base.StaticMethodProxy;

import java.lang.reflect.Method;

import mirror.android.media.IAudioService;

/**
 * @author Lody
 *
 * @see android.media.AudioManager
 */

public class AudioManagerStub extends BinderInvocationProxy {
	public AudioManagerStub() {
		super(IAudioService.Stub.asInterface, Context.AUDIO_SERVICE);
	}

	@Override
	protected void onBindMethods() {
		super.onBindMethods();
		addMethodProxy(new ReplaceLastPkgMethodProxy("adjustVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("adjustLocalOrRemoteStreamVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("adjustSuggestedStreamVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("adjustStreamVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("adjustMasterVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setStreamVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setMasterVolume"));
		addMethodProxy(new AudioPackageProxy("setMicrophoneMute", 1));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setRingerModeExternal"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setRingerModeInternal"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setMode"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("avrcpSupportsAbsoluteVolume"));
		addMethodProxy(new AudioPackageProxy("abandonAudioFocus", 3));
		addMethodProxy(new AudioPackageProxy("requestAudioFocus", 5));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setWiredDeviceConnectionState"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setSpeakerphoneOn"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("setBluetoothScoOn"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("stopBluetoothSco"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("startBluetoothSco"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("disableSafeMediaVolume"));
		addMethodProxy(new ReplaceLastPkgMethodProxy("registerRemoteControlClient"));
		// unregisterAudioFocusClient takes only a client ID. Forward it unchanged.
	}

	// IAudioService can receive a client ID before the package and an attribution tag
	// after it. Older overloads without a package must keep their original arguments.
	private static final class AudioPackageProxy extends StaticMethodProxy {
		private final int packageIndex;

		AudioPackageProxy(String name, int packageIndex) {
			super(name);
			this.packageIndex = packageIndex;
		}

		@Override
		public boolean beforeCall(Object who, Method method, Object... args) {
			if (args != null && packageIndex < args.length && args[packageIndex] instanceof String) {
				String pkg = (String) args[packageIndex];
				String host = getHostPkg();
				if (host != null && !host.isEmpty() && !host.equals(pkg) && pkg.equals(getAppPkg())) {
					args[packageIndex] = host;
				}
			}
			return super.beforeCall(who, method, args);
		}
	}
}
