package vium.engine;

public abstract class ServoService extends EngineService {
    public static final class Page0 extends ServoService {}
    public static final class Page1 extends ServoService {}
    public static final class Page2 extends ServoService {}
    public static final class Page3 extends ServoService {}
    public static final class Page4 extends ServoService {}
    public static final class Page5 extends ServoService {}

    private static volatile boolean destroyed;
    private static volatile boolean stopped;

    @Override protected boolean canAttachPage() {
        return !destroyed && !ServoWorkspace.inUse();
    }

    static void finished() {
        stopped = true;
        if (destroyed) android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override public void onDestroy() {
        super.onDestroy();
        destroyed = true;
        if (stopped) android.os.Process.killProcess(android.os.Process.myPid());
        else new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> android.os.Process.killProcess(android.os.Process.myPid()),4000);
    }
}
