package org.chromium.chrome.browser.ui.edge_to_edge;

import static org.chromium.build.NullUtil.assertNonNull;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface EdgeToEdgeSceneBindings {
    class Holder {
        private static final @Nullable EdgeToEdgeSceneBindings INSTANCE =
                ServiceLoaderUtil.maybeCreate(EdgeToEdgeSceneBindings.class);
    }

    static EdgeToEdgeSceneBindings get() {
        return assertNonNull(Holder.INSTANCE);
    }

    EdgeToEdgeBottomChinSceneLayer.Natives bottomChin();

    EdgeToEdgeTopScalpSceneLayer.Natives topScalp();
}
