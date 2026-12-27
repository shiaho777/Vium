package org.chromium.chrome.browser.engine.testing;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

public final class FileChooserTestActivity extends Activity {
    private FrameLayout mHost;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        mHost = new FrameLayout(this);
        setContentView(mHost);
    }

    void attach(View view) {
        mHost.removeAllViews();
        if (view != null) mHost.addView(view);
    }
}
