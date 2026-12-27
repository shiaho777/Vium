package org.chromium.chrome.browser.thumbnail.generator;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.util.Size;

import androidx.annotation.RequiresApi;

import org.chromium.base.ContextUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

@NullMarked
final class PlatformThumbnailGenerator {
    private static final int MAX_LONG_SIDE_PIXELS = 2048;

    private PlatformThumbnailGenerator() {}

    static @Nullable Bitmap decode(@Nullable String path, @Nullable String mime, int size) {
        if (path == null || path.isEmpty() || size <= 0 || Build.VERSION.SDK_INT < 28) return null;
        Uri uri = Uri.parse(path);
        String scheme = uri.getScheme();
        if (scheme == null) {
            uri = Uri.fromFile(new File(path));
        } else if (!ContentResolver.SCHEME_FILE.equals(scheme)
                && !ContentResolver.SCHEME_CONTENT.equals(scheme)) {
            return null;
        }
        try {
            if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("video/")) {
                return videoThumbnail(uri, size);
            }
            return imageThumbnail(uri, size);
        } catch (IOException | IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
            return null;
        }
    }

    @RequiresApi(28)
    private static Bitmap imageThumbnail(Uri uri, int maxSmallSide) throws IOException {
        var resolver = ContextUtils.getApplicationContext().getContentResolver();
        var source = ImageDecoder.createSource(resolver, uri);
        return ImageDecoder.decodeBitmap(source, (decoder, info, unused) -> {
            Size dimensions = sizeForThumbnail(info.getSize(), maxSmallSide);
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetSize(dimensions.getWidth(), dimensions.getHeight());
        });
    }

    @RequiresApi(28)
    private static @Nullable Bitmap videoThumbnail(Uri uri, int maxSmallSide) throws IOException {
        var retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(ContextUtils.getApplicationContext(), uri);
            String width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (width == null || height == null) return null;
            int videoWidth = Integer.parseInt(width);
            int videoHeight = Integer.parseInt(height);
            if (videoWidth <= 0 || videoHeight <= 0) return null;
            Size dimensions = sizeForThumbnail(new Size(videoWidth, videoHeight), maxSmallSide);
            return retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    dimensions.getWidth(), dimensions.getHeight());
        } finally {
            retriever.release();
        }
    }

    private static Size sizeForThumbnail(Size original, int maxSmallSide) {
        int width = original.getWidth();
        int height = original.getHeight();
        double scale = Math.min(1.0, Math.min(
                (double) maxSmallSide / Math.min(width, height),
                (double) MAX_LONG_SIDE_PIXELS / Math.max(width, height)));
        return new Size(Math.max(1, (int) Math.floor(width * scale)),
                Math.max(1, (int) Math.floor(height * scale)));
    }
}
