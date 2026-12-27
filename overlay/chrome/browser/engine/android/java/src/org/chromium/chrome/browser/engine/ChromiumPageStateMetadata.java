package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

@NullMarked
public record ChromiumPageStateMetadata(String url, String title, boolean offTheRecord) {
    private static final int VERSION = 2;
    private static final int ALIGNMENT = Integer.BYTES;
    private static final int MAX_METADATA_FIELD_BYTES = 1 << 16;

    public static @Nullable ChromiumPageStateMetadata read(SavedPageState state) {
        if (state.format() != SavedPageStateCodec.CHROMIUM_FORMAT || state.version() != VERSION) {
            return null;
        }
        try {
            ByteBuffer input = payload(state.buffer());
            boolean offTheRecord = (input.getInt() & 0xff) != 0;
            int count = input.getInt();
            int currentIndex = input.getInt();
            if (currentIndex < 0
                    || currentIndex >= count
                    || currentIndex >= input.remaining() / (2 * Integer.BYTES)) {
                return null;
            }
            for (int i = 0; i < currentIndex; ++i) {
                int length = input.getInt();
                input.position(input.position() + alignedLength(input, length));
            }
            ByteBuffer navigation = payload(readField(input, input.getInt()));
            navigation.getInt();
            int urlLength = navigation.getInt();
            int titleLimit = MAX_METADATA_FIELD_BYTES / Character.BYTES;
            if (urlLength > MAX_METADATA_FIELD_BYTES) return null;
            String url = StandardCharsets.UTF_8.decode(readField(navigation, urlLength)).toString();
            int titleLength = navigation.getInt();
            if (titleLength < 0 || titleLength > titleLimit) return null;
            String title =
                    StandardCharsets.UTF_16LE
                            .decode(readField(navigation, titleLength * Character.BYTES))
                            .toString();
            return new ChromiumPageStateMetadata(url, title, offTheRecord);
        } catch (BufferUnderflowException | IllegalArgumentException malformed) {
            return null;
        }
    }

    private static ByteBuffer payload(ByteBuffer bytes) {
        ByteBuffer input = bytes.slice().order(ByteOrder.LITTLE_ENDIAN);
        int size = input.getInt();
        int headerSize = input.limit() - size;
        if (size < 0 || headerSize < Integer.BYTES || headerSize % ALIGNMENT != 0) {
            throw new IllegalArgumentException("Invalid Chromium pickle header");
        }
        input.position(headerSize);
        return input.slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int alignedLength(ByteBuffer input, int length) {
        long aligned = ((long) length + ALIGNMENT - 1) & -ALIGNMENT;
        if (length < 0 || aligned > input.remaining()) {
            throw new IllegalArgumentException("Invalid Chromium pickle field length");
        }
        return (int) aligned;
    }

    private static ByteBuffer readField(ByteBuffer input, int length) {
        int aligned = alignedLength(input, length);
        ByteBuffer field = input.slice();
        field.limit(length);
        input.position(input.position() + aligned);
        return field;
    }
}
