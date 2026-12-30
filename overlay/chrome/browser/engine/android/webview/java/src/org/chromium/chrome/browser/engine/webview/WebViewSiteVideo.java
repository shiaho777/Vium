package org.chromium.chrome.browser.engine.webview;

import org.chromium.base.ContextUtils;
import org.chromium.base.FileUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.chrome.browser.engine.PageSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class WebViewSiteVideo {
    private static String sScript;

    private WebViewSiteVideo() {}

    static boolean refreshPlayer(String url) {
        return url != null && (url.startsWith("https://www.dailymotion.com/video/")
                || url.startsWith("https://www.dailymotion.com/embed/video/"));
    }

    static void attach(PageSession session, String url) {
        if (url == null || !url.startsWith("https://m.bilibili.com/")) return;
        if (sScript != null) {
            session.evaluatePageScript(url, sScript, ignored -> {});
            return;
        }
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            var assets = ContextUtils.getApplicationContext().getAssets();
            try (var stream = assets.open("viumpage/mobile-video.js")) {
                String script = new String(FileUtils.readStream(stream), StandardCharsets.UTF_8);
                PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                    sScript = script;
                    session.evaluatePageScript(url, script, ignored -> {});
                });
            } catch (IOException ignored) {
            }
        });
    }
}
