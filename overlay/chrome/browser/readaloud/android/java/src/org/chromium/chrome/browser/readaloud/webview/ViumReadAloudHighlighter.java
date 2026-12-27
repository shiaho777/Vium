package org.chromium.chrome.browser.readaloud.webview;

import org.json.JSONObject;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.modules.readaloud.Playback;
import org.chromium.chrome.modules.readaloud.PlaybackListener.PhraseTiming;
import org.chromium.chrome.modules.readaloud.contentjs.Highlighter;

import java.util.UUID;

@NullMarked
final class ViumReadAloudHighlighter implements Highlighter {
    private @Nullable Tab mTab;
    private @Nullable String mKey;
    private @Nullable String mUrl;
    private @Nullable PhraseTiming mPending;
    private boolean mReady;
    private int mLength;

    @Override
    public void initializeJs(Tab tab, Playback.Metadata metadata, Config config) {
        if (mTab != null) dispose(mTab);
        String url = tab.getPageSession().getLastCommittedPageUrl();
        if (url == null || !url.equals(metadata.canonicalUrl())) return;
        String key = "viumReadAloud" + UUID.randomUUID().toString().replace("-", "");
        mTab = tab;
        mUrl = url;
        mKey = key;
        mLength = metadata.fullText().length();
        mReady = false;
        String css = "::highlight(" + key + "){background-color:" + config.getHighlightBackgroundColorHex()
                + ";color:" + config.getHighlightForegroundColorHex() + ";}";
        tab.getPageSession().evaluatePageScript(url, """
                (()=>{
                  if(!globalThis.CSS?.highlights||!globalThis.Highlight) return false;
                  const article=(%s)();
                  if(!article||article.text!==%s)return false;
                  const key=%s,style=document.createElement('style');
                  style.textContent=%s;
                  document.head.appendChild(style);
                  globalThis[key]={spans:article.spans,style};
                  return true;
                })()
                """.formatted(ViumReadAloudDocument.COLLECT, JSONObject.quote(metadata.fullText()),
                    JSONObject.quote(key), JSONObject.quote(css)), response -> {
                if (!key.equals(mKey) || mTab != tab) return;
                mReady = "true".equals(response);
                if (mReady && mPending != null) {
                    PhraseTiming pending = mPending;
                    mPending = null;
                    highlightText(tab, pending);
                }
            });
    }

    @Override
    public boolean isInitialized(Tab tab) { return tab == mTab && mReady; }

    @Override
    public void highlightText(Tab tab, PhraseTiming phrase) {
        String key = mKey;
        String url = mUrl;
        if (tab != mTab || key == null || url == null || tab.isHidden()) return;
        if (!mReady) { mPending = phrase; return; }
        int start = phrase.absoluteStartIndex();
        int end = phrase.absoluteEndIndex();
        if (start < 0 || end <= start || end > mLength) return;
        tab.getPageSession().evaluatePageScript(url, """
                (()=>{
                  const key=%s, state=globalThis[key];
                  if(!state)return false;
                  const start=%d,end=%d;
                  const first=state.spans.find(e=>e.end>start&&e.start<end);
                  const last=state.spans.findLast(e=>e.end>start&&e.start<end);
                  if(!first||!last||!first.node.isConnected||!last.node.isConnected)return false;
                  const r=document.createRange();
                  r.setStart(first.node,first.nodeStart+Math.max(0,start-first.start));
                  r.setEnd(last.node,last.nodeStart+Math.min(last.end-last.start,end-last.start));
                  CSS.highlights.set(key,new Highlight(r));
                  const rect=r.getBoundingClientRect();
                  if(rect.top<0||rect.bottom>innerHeight) window.scrollBy({top:rect.top-innerHeight/2,behavior:'smooth'});
                  return true;
                })()
                """.formatted(JSONObject.quote(key), start, end), ignored -> {});
    }

    @Override
    public void clearHighlights(Tab tab) {
        String key = mKey;
        String url = mUrl;
        mPending = null;
        if (tab != mTab || key == null || url == null) return;
        tab.getPageSession().evaluatePageScript(url,
                "(()=>{globalThis.CSS?.highlights?.delete(" + JSONObject.quote(key) + ");return true})()", ignored -> {});
    }

    @Override
    public void handleTabReloaded(Tab tab) { if (tab == mTab) dispose(tab); }

    private void dispose(Tab tab) {
        String key = mKey;
        String url = mUrl;
        mPending = null;
        mKey = null;
        mUrl = null;
        mTab = null;
        mReady = false;
        if (key == null || url == null || tab.isDestroyed()) return;
        tab.getPageSession().evaluatePageScript(url, """
                (()=>{
                  const key=%s, state=globalThis[key];
                  if(state){state.style.remove();delete globalThis[key];}
                  globalThis.CSS?.highlights?.delete(key);
                  return true;
                })()
                """.formatted(JSONObject.quote(key)), ignored -> {});
    }
}
