package org.chromium.chrome.browser.engine;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@JNINamespace("vium")
@ServiceImpl(ReaderPageAssets.class)
public final class ViumReaderAssets implements ReaderPageAssets {

    @Override
    public int getDistillabilityHeuristics() {
        return ViumReaderAssetsJni.get().getDistillabilityHeuristics();
    }

    @Override
    public String getDistillabilityScript() {
        return ViumReaderAssetsJni.get().getDistillabilityScript();
    }

    @Override
    public int classifyPage(
            String url, boolean openGraph, int elements, int links, int forms,
            double score, double sqrtScore, double linearScore) {
        return ViumReaderAssetsJni.get().classifyPage(
                url, openGraph, elements, links, forms, score, sqrtScore, linearScore);
    }

    @Override
    public String getExtractionScript() {
        return ViumReaderAssetsJni.get().getExtractionScript();
    }

    @Override
    public String getViewerShell(int theme, int fontFamily) {
        return ViumReaderAssetsJni.get().getViewerShell(theme, fontFamily);
    }

    @Override
    public String getArticleScript(
            String sourceUrl, String title, String content, String direction, float fontScale) {
        return ViumReaderAssetsJni.get()
                .getArticleScript(sourceUrl, title, content, direction, fontScale);
    }

    @Override
    public String getAppearanceScript(
            int theme, int fontFamily, float fontScale, boolean linksEnabled) {
        return ViumReaderAssetsJni.get()
                .getAppearanceScript(theme, fontFamily, fontScale, linksEnabled);
    }

    @NativeMethods
    interface Natives {
        int getDistillabilityHeuristics();

        @JniType("std::string")
        String getDistillabilityScript();

        int classifyPage(
                @JniType("std::string") String url,
                boolean openGraph,
                int elements,
                int links,
                int forms,
                double score,
                double sqrtScore,
                double linearScore);

        @JniType("std::string")
        String getExtractionScript();

        @JniType("std::string")
        String getViewerShell(int theme, int fontFamily);

        @JniType("std::string")
        String getArticleScript(
                @JniType("std::string") String sourceUrl,
                @JniType("std::string") String title,
                @JniType("std::string") String content,
                @JniType("std::string") String direction,
                float fontScale);

        @JniType("std::string")
        String getAppearanceScript(int theme, int fontFamily, float fontScale, boolean linksEnabled);
    }
}
