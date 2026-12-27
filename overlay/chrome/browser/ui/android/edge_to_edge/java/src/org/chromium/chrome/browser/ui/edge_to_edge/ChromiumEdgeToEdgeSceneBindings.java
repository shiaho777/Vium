package org.chromium.chrome.browser.ui.edge_to_edge;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(EdgeToEdgeSceneBindings.class)
public final class ChromiumEdgeToEdgeSceneBindings implements EdgeToEdgeSceneBindings {
    @Override
    public EdgeToEdgeBottomChinSceneLayer.Natives bottomChin() {
        return EdgeToEdgeBottomChinSceneLayerJni.get();
    }

    @Override
    public EdgeToEdgeTopScalpSceneLayer.Natives topScalp() {
        return EdgeToEdgeTopScalpSceneLayerJni.get();
    }
}
