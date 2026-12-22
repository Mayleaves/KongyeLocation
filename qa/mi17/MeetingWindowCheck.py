"""Run from the project root after :app:assembleRelease with the Android build JDK."""
from pathlib import Path
import os
import subprocess

root = Path('lib/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes')
javap = str(Path(os.environ['JAVA_HOME']) / 'bin' / 'javap.exe')
record = 'Landroid/app/ActivityThread$ActivityClientRecord;'
cfg = 'Landroid/content/res/Configuration;'
info = 'Landroid/window/ActivityWindowInfo;'
binder = 'Landroid/os/IBinder;'
relaunch = binder + 'Ljava/util/List;Ljava/util/List;ILandroid/util/MergedConfiguration;Z'
methods = {
    'handleActivityConfigurationChanged': [
        '(' + binder + cfg + 'I)V',
        '(' + record + cfg + 'I)V',
        '(' + record + cfg + 'I' + info + ')V',
        '(' + record + ')V',
    ],
    'updatePendingActivityConfiguration': [
        '(' + binder + cfg + ')V',
        '(' + binder + cfg + info + 'I)V',
    ],
    'handlePictureInPictureStateChanged': [
        '(' + record + 'Landroid/app/PictureInPictureUiState;)V',
    ],
    'prepareRelaunchActivity': [
        '(' + relaunch + suffix + ')' + record for suffix in ('', info, info + 'I')
    ],
}
out = subprocess.check_output([javap, '-p', '-s', '-c', '-classpath', str(root),
                               'android.app.TransactionHandlerProxy'], text=True, errors='replace')
sections = out.split('  public ')
for name, signatures in methods.items():
    for descriptor in signatures:
        matches = [s for s in sections if ' ' + name + '(' in s.splitlines()[0]
                   and 'descriptor: ' + descriptor in s]
        if len(matches) != 1 or matches[0].count('android/app/ClientTransactionHandler.' + name + ':' + descriptor) != 1:
            raise AssertionError(name + descriptor)
print('PASS: 10 exact activity, PiP and relaunch callback signatures and forwards')
