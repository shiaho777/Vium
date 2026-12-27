package org.chromium.chrome.browser.tab;

import android.graphics.Bitmap;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content_public.browser.WebContents;

@NullMarked
final class TabFaviconRenderer implements TabFavicon.Renderer {
    private long mNativePtr;

    static TabFaviconRenderer create(Tab tab, int navigationTransitionFaviconSize) {
        return new TabFaviconRenderer(
                TabFaviconRendererJni.get().init(tab, navigationTransitionFaviconSize));
    }

    private TabFaviconRenderer(long nativePtr) {
        mNativePtr = nativePtr;
    }

    @Override
    public long getNativePtr() {
        return mNativePtr;
    }

    @Override
    public void destroy() {
        if (mNativePtr == 0) return;
        TabFaviconRendererJni.get().onDestroyed(mNativePtr);
        mNativePtr = 0;
    }

    @Override
    public void setWebContents(WebContents webContents) {
        if (mNativePtr != 0) TabFaviconRendererJni.get().setWebContents(mNativePtr, webContents);
    }

    @Override
    public void resetWebContents() {
        if (mNativePtr != 0) TabFaviconRendererJni.get().resetWebContents(mNativePtr);
    }

    @Override
    public @Nullable Bitmap getFavicon() {
        return mNativePtr == 0 ? null : TabFaviconRendererJni.get().getFavicon(mNativePtr);
    }

    @NativeMethods
    interface Natives {
        long init(@JniType("TabAndroid*") Tab tab, int navigationTransitionFaviconSize);

        void onDestroyed(long nativeTabFavicon);

        void setWebContents(
                long nativeTabFavicon, @JniType("content::WebContents*") WebContents webContents);

        void resetWebContents(long nativeTabFavicon);

        @Nullable Bitmap getFavicon(long nativeTabFavicon);
    }
}
