package vium.engine;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;

public final class ServoCleanup extends BroadcastReceiver {
    static void schedule(Context context,String suffix) {
        Intent request = new Intent(context,ServoCleanup.class)
                .putExtra("directory",suffix).putExtra("pid",Process.myPid());
        context.sendBroadcast(request);
    }

    @Override public void onReceive(Context context,Intent intent) {
        String suffix = intent.getStringExtra("directory");
        int pid = intent.getIntExtra("pid",-1);
        if (pid <= 0 || pid == Process.myPid() || suffix == null
                || !suffix.matches("vium-private-page[0-5]-[0-9a-f-]{36}")) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                long deadline = SystemClock.elapsedRealtime() + 6000;
                while (SystemClock.elapsedRealtime() < deadline) {
                    try {
                        Os.kill(pid,0);
                    } catch (ErrnoException error) {
                        if (error.errno == OsConstants.ESRCH) {
                            ServoWorkspace.erase(new File(context.getCacheDir(),suffix));
                            ServoWorkspace.erase(new File(context.getDataDir(),"app_webview_" + suffix));
                            ServoWorkspace.erase(new File(context.getCacheDir(),"WebView_" + suffix));
                        }
                        return;
                    }
                    SystemClock.sleep(80);
                }
            } finally {
                pending.finish();
            }
        },"ServoPrivateCleanup").start();
    }
}
