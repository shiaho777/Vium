package org.chromium.chrome.browser.contextmenu;

import android.app.Dialog;

import org.chromium.base.metrics.RecordHistogram;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageLinkContextMenu;
import org.chromium.chrome.browser.settings.LocalBrowserFeatures;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabHidingType;
import org.chromium.chrome.browser.tab.TabNavigation;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.components.embedder_support.contextmenu.ContextMenuParams;
import org.chromium.components.embedder_support.contextmenu.ContextMenuPopulator;
import org.chromium.components.embedder_support.contextmenu.ContextMenuPopulatorFactory;
import org.chromium.components.embedder_support.contextmenu.ContextMenuUtils;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.ui.mojom.MenuSourceType;
import org.chromium.url.GURL;

@NullMarked
public final class LinkContextMenu implements TabObserver {
    private final ContextMenuCoordinator mMenu;
    private @Nullable Dialog mShortcuts;
    private boolean mFullMenu;

    private LinkContextMenu(ContextMenuCoordinator menu) {
        mMenu = menu;
    }

    public static void show(
            Tab tab, PageLinkContextMenu link, ContextMenuPopulatorFactory factory) {
        if (!factory.isEnabled() || !isCurrent(tab, link)) {
            factory.onDestroy();
            return;
        }
        var window = tab.getWindowAndroid();
        var activity = window == null ? null : window.getActivity().get();
        if (window == null
                || window.getWindow() == null
                || activity == null
                || activity.isFinishing()
                || activity.isDestroyed()) {
            factory.onDestroy();
            return;
        }
        var target = new GURL(link.linkUrl());
        if (GURL.isEmptyOrInvalid(target) || !UrlUtilities.isHttpOrHttps(target)) {
            factory.onDestroy();
            return;
        }

        var params =
                ContextMenuParams.forLink(
                        tab.getUrl(), target, link.linkText(), link.xDp(), link.yDp(),
                        MenuSourceType.TOUCH);
        var populator = factory.createContextMenuPopulator(activity, params, null);
        var items = populator.buildContextMenu();
        if (items.isEmpty() || !isCurrent(tab, link)) {
            release(populator, params, factory);
            return;
        }

        var menu = new ContextMenuCoordinator(activity, 0, null, populator.hasCustomItems());
        var observer = new LinkContextMenu(menu);
        tab.addObserver(observer);
        Runnable close = () -> {
            tab.removeObserver(observer);
            release(populator, params, factory);
        };
        Runnable original = () -> menu.displayLinkMenu(
                window,
                link.view(),
                tab.getProfile(),
                tab.getTitle(),
                params,
                items,
                id -> {
                    if (isCurrent(tab, link)) populator.onItemSelected(id);
                },
                () -> {
                    RecordHistogram.recordBooleanHistogram("ContextMenu.Shown", true);
                    RecordHistogram.recordBooleanHistogram(
                            "ContextMenu.Shown." + ContextMenuUtils.getContextMenuTypeForHistogram(params),
                            true);
                },
                close);
        var features = LocalBrowserFeatures.get();
        var shortcuts = features == null ? null : features.createLinkMenu(
                activity, tab, target, items, id -> {
                    if (!isCurrent(tab, link)) return;
                    if (id == 0) observer.mFullMenu = true;
                    else populator.onItemSelected(id);
                });
        if (shortcuts == null) {
            original.run();
            return;
        }
        observer.mShortcuts = shortcuts;
        shortcuts.setOnDismissListener(dialog -> {
            observer.mShortcuts = null;
            if (observer.mFullMenu && isCurrent(tab, link)) original.run();
            else close.run();
        });
        shortcuts.show();
    }

    private void dismiss() {
        if (mShortcuts != null) mShortcuts.dismiss();
        else mMenu.dismiss();
    }

    private static boolean isCurrent(Tab tab, PageLinkContextMenu link) {
        return !tab.isDestroyed()
                && !tab.isClosing()
                && tab.isUserInteractable()
                && tab.getPageSession().getSurface() == link.view()
                && link.view().isAttachedToWindow()
                && tab.getUrl().getSpec().equals(link.pageUrl());
    }

    private static void release(
            ContextMenuPopulator populator, ContextMenuParams params, ContextMenuPopulatorFactory factory) {
        populator.onMenuClosed();
        params.destroy();
        factory.onDestroy();
    }

    @Override
    public void onHidden(Tab tab, @TabHidingType int type) {
        dismiss();
    }

    @Override
    public void onClosingStateChanged(Tab tab, boolean closing) {
        if (closing) dismiss();
    }

    @Override
    public void onDestroyed(Tab tab) {
        dismiss();
    }

    @Override
    public void onContentChanged(Tab tab) {
        dismiss();
    }

    @Override
    public void onPrimaryNavigationStarted(Tab tab, TabNavigation navigation) {
        dismiss();
    }

    @Override
    public void onActivityAttachmentChanged(Tab tab, @Nullable WindowAndroid window) {
        dismiss();
    }
}
