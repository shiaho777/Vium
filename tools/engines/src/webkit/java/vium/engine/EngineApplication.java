package vium.engine;

import org.wpewebkit.WPEApplication;
import android.system.Os;

public final class EngineApplication extends WPEApplication {
    @Override public void onCreate() {
        super.onCreate();
        if (!getPackageName().equals("vium.engine.webkit")) return;
        try {
            if (processKind == ProcessKind.NETWORK) {
                String roots = AndroidRoots.export(this);
                if (!roots.isEmpty()) Os.setenv("SSL_CERT_FILE",roots,true);
            }
            Os.setenv("WEBKIT_SKIA_ENABLE_CPU_RENDERING","1",true);
            Os.setenv("WEBKIT_SKIA_CPU_PAINTING_THREADS","2",true);
        } catch (android.system.ErrnoException error) {
            android.util.Log.w("ViumEngine","Cannot configure WebKit rendering",error);
        }
    }
}
