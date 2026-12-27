package org.chromium.chrome.browser.native_page;

import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup.LayoutParams;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.chromium.base.Log;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.download.items.OfflineArchiveProvider;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.engine.OfflineArchiveView;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.ui.native_page.BasicNativePage;
import org.chromium.chrome.browser.ui.native_page.NativePageHost;
import org.chromium.content_public.browser.LoadUrlParams;

@NullMarked
final class OfflineArchivePage extends BasicNativePage {
    private static final String TAG = "OfflineArchivePage";

    private final FrameLayout mContainer;
    private final PageSession mSession;
    private final String mProfileName;
    private @Nullable OfflineArchiveView mArchive;
    private int mLoadId;

    OfflineArchivePage(NativePageHost host, PageSession session, String profileName) {
        super(host);
        mSession = session;
        mProfileName = profileName;
        mContainer = new FrameLayout(host.getContext());
        mContainer.setBackgroundColor(getBackgroundColor());
        initWithView(mContainer);
    }

    @Override
    public String getTitle() {
        return mContainer.getContext().getString(R.string.offline_pages_viewing_offline_page);
    }

    @Override
    public String getHost() {
        return "offline-archive";
    }

    @Override
    public void updateForUrl(String url) {
        super.updateForUrl(url);
        reload();
    }

    @Override
    public void reload() {
        clearArchive();
        var uri = Uri.parse(getUrl());
        int loadId = ++mLoadId;
        var application = mContainer.getContext().getApplicationContext();
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    var details = PageArchiveStore.readArchive(application, uri, mProfileName);
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (loadId != mLoadId) return;
                                if (details != null) openArchive(uri);
                                else showLoadFailure();
                            });
                });
    }

    private void openArchive(Uri uri) {
        try {
            var archive =
                    mSession.createOfflineArchiveView(
                            mContainer.getContext(),
                            OfflineArchiveProvider.getPlaybackUri(mContainer.getContext(), uri),
                            this::openLink,
                            this::showLoadFailure);
            if (archive == null) {
                showLoadFailure();
                return;
            }
            mArchive = archive;
            mContainer.addView(
                    archive.getView(), LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            archive.reload();
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not open offline archive", failure);
            showLoadFailure();
        }
    }

    private void openLink(String url) {
        var params = new LoadUrlParams(url);
        params.setHasUserGesture(true);
        mHost.loadUrl(params, false);
    }

    private void showLoadFailure() {
        clearArchive();
        var message = new TextView(mContainer.getContext());
        message.setGravity(Gravity.CENTER);
        message.setText(R.string.download_failed_reason_file_system_error);
        mContainer.addView(message, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
    }

    private void clearArchive() {
        mContainer.removeAllViews();
        if (mArchive == null) return;
        mArchive.close();
        mArchive = null;
    }

    @Override
    public void destroy() {
        ++mLoadId;
        clearArchive();
        super.destroy();
    }
}
