package org.chromium.chrome.browser.engine.webview;

import android.graphics.Rect;
import android.webkit.WebView;

import org.chromium.build.annotations.NullMarked;
import org.chromium.components.find_in_page.FindNotificationDetails;
import org.chromium.components.find_in_page.FindSession;

import java.util.function.Consumer;

@NullMarked
final class WebViewFindSession implements FindSession {
    private final WebView mView;
    private final Consumer<FindNotificationDetails> mObserver;
    private String mPreviousFindText;
    private String mQuery = "";
    private boolean mSelectPreviousAfterCounting;
    private boolean mDestroyed;

    WebViewFindSession(
            WebView view, String previousText, Consumer<FindNotificationDetails> observer) {
        mView = view;
        mObserver = observer;
        mPreviousFindText = previousText;
        mView.setFindListener(this::onFindResult);
    }

    @Override
    public void startFinding(String searchText, boolean forward) {
        if (mDestroyed) return;
        if (searchText.isEmpty()) {
            stopFinding(true);
            return;
        }
        mPreviousFindText = mQuery;
        if (searchText.equals(mQuery)) {
            mSelectPreviousAfterCounting = false;
            mView.findNext(forward);
            return;
        }
        mQuery = searchText;
        mSelectPreviousAfterCounting = !forward;
        mView.findAllAsync(searchText);
    }

    private void onFindResult(int ordinal, int count, boolean doneCounting) {
        if (mDestroyed || mQuery.isEmpty()) return;
        if (mSelectPreviousAfterCounting) {
            if (!doneCounting) return;
            mSelectPreviousAfterCounting = false;
            if (count > 1) {
                mView.findNext(false);
                return;
            }
        }
        mObserver.accept(
                new FindNotificationDetails(
                        count, new Rect(), count == 0 || ordinal < 0 ? -1 : ordinal + 1, doneCounting));
    }

    @Override
    public void stopFinding(boolean clearSelection) {
        if (mDestroyed) return;
        if (clearSelection) {
            mPreviousFindText = "";
        } else if (!mQuery.isEmpty()) {
            mPreviousFindText = mQuery;
        }
        mQuery = "";
        mSelectPreviousAfterCounting = false;
        mView.clearMatches();
    }

    @Override
    public String getPreviousFindText() {
        return mPreviousFindText;
    }

    @Override
    public void destroy() {
        if (mDestroyed) return;
        mView.setFindListener(null);
        if (!mQuery.isEmpty()) stopFinding(false);
        abandon();
    }

    void abandon() {
        mDestroyed = true;
    }
}
