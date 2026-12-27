package org.chromium.chrome.browser.share;

import android.graphics.Bitmap;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(BitmapDownloadRequest.Backend.class)
public final class ChromiumBitmapDownload implements BitmapDownloadRequest.Backend {
    @Override
    public void downloadBitmap(Profile profile, String fileName, Bitmap bitmap) {
        BitmapDownloadRequestJni.get().downloadBitmap(profile, fileName, bitmap);
    }
}
