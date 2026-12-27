package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface ReaderPageAssets {
    int DISTILLABLE = 1;
    int LONG_ARTICLE = 2;

    int getDistillabilityHeuristics();

    String getDistillabilityScript();

    int classifyPage(
            String url, boolean openGraph, int elements, int links, int forms,
            double score, double sqrtScore, double linearScore);

    String getExtractionScript();

    String getViewerShell(int theme, int fontFamily);

    String getArticleScript(
            String sourceUrl, String title, String content, String direction, float fontScale);

    String getAppearanceScript(int theme, int fontFamily, float fontScale, boolean linksEnabled);
}
