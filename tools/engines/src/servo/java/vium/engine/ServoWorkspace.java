package vium.engine;

import android.app.Application;
import android.content.Context;
import android.system.Os;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

final class ServoWorkspace {
    private final File temporary;
    private final File data;
    private final String suffix;
    private final boolean incognito;
    private static volatile boolean claimed;

    static boolean inUse() { return claimed; }
    private java.io.RandomAccessFile guard;
    private java.nio.channels.FileLock lease;

    ServoWorkspace(Context context,EngineService.Slot slot) {
        if (claimed) throw new IllegalStateException("Servo process already initialized");
        claimed = true;
        String process = Application.getProcessName();
        String name = process.substring(process.lastIndexOf(':') + 1);
        if (!name.matches("page[0-5]")) throw new SecurityException();
        incognito = slot.privateMode;
        String prefix = "vium-private-" + name + "-";
        removeStale(context.getCacheDir(),prefix);
        removeStale(context.getDataDir(),"app_webview_" + prefix);
        removeStale(context.getCacheDir(),"WebView_" + prefix);
        String nonce = prefix + UUID.randomUUID();
        suffix = incognito ? nonce : "media-" + process.replace(':','-');
        if (incognito) {
            temporary = new File(context.getCacheDir(),nonce);
            if (!temporary.mkdir()) throw new IllegalStateException("Private temporary storage unavailable");
            try {
                Os.setenv("TMPDIR",temporary.getAbsolutePath(),true);
            } catch (android.system.ErrnoException error) {
                erase(temporary);
                throw new IllegalStateException(error);
            }
            data = temporary;
            slot.scratch = temporary;
        } else {
            try {
                guard = ServoData.guard(context);
                lease = guard.getChannel().tryLock(0,Long.MAX_VALUE,true);
                if (lease == null) throw new IOException();
            } catch (IOException error) {
                close();
                throw new IllegalStateException("Servo storage is busy",error);
            }
            temporary = null;
            data = context.getDir("servo",Context.MODE_PRIVATE);
        }
    }

    String profile() { return data.getAbsolutePath(); }
    String mediaSuffix() { return suffix; }
    boolean incognito() { return incognito; }

    private static void removeStale(File root,String prefix) {
        File[] files = root.listFiles((dir,name) -> name.startsWith(prefix)
                && name.substring(prefix.length()).matches("[0-9a-f-]{36}"));
        if (files != null) for (File file : files) erase(file);
    }

    static boolean erase(File file) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return false;
            for (File child : children) if (!erase(child)) return false;
        }
        try {
            Files.deleteIfExists(file.toPath());
            return true;
        } catch (IOException failure) {
            return false;
        }
    }

    void close() {
        if (temporary != null) erase(temporary);
        try {
            if (lease != null) lease.release();
        } catch (IOException ignored) {}
        try {
            if (guard != null) guard.close();
        } catch (IOException ignored) {}
    }
}
