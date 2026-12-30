package vium.engine;

import android.os.Handler;
import android.util.Size;
import android.view.Surface;
import java.util.function.Consumer;

final class ServoNative {
    static { System.loadLibrary("viumservo"); }
    static native int readMedia(int id,long position,byte[] bytes,int start,int length);
    static native void sample(int id,int width,int height,byte[] data);
    private static native String run(int op,int id,float x,float y,float scale,Surface surface,String value);
    private final Handler ui = new Handler(android.os.Looper.getMainLooper());
    private final Consumer<String> events;
    private final java.util.concurrent.atomic.AtomicBoolean queued = new java.util.concurrent.atomic.AtomicBoolean();

    ServoNative(Consumer<String> events) {
        this.events = events;
    }
    private void send(int op,int id,float x,float y,float scale,Surface surface,String text) {
        String result = run(op,id,x,y,scale,surface,text);
        if (result != null) ui.post(() -> events.accept(result));
    }
    void open(Surface surface,Size size,float scale,String options) {
        send(0,0,size.getWidth(),size.getHeight(),scale,surface,options);
    }
    void frame(Handler render) {
        if (queued.compareAndSet(false,true)) render.post(() -> {
            try {command(1,0,null);}
            finally {queued.set(false);}
        });
    }
    void command(int op,int id,String text) {send(op,id,0,0,0,null,text);}
    void resize(Size size) {send(7,0,size.getWidth(),size.getHeight(),0,null,null);}
    void pausePainting() {command(8,0,null);}
    void resumePainting(Surface surface,Size size) {send(9,0,size.getWidth(),size.getHeight(),0,surface,null);}
    void touch(int type,float x,float y,int id) {send(type,id,x,y,0,null,null);}
    void key(boolean down,int key,int code) {
        command(down ? 14 : 15,key,code>0 && Character.isValidCodePoint(code) ? new String(Character.toChars(code)) : "");
    }
}
