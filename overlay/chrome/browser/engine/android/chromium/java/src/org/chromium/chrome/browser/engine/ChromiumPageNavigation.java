package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.content_public.browser.NavigationHandle;

@NullMarked
public record ChromiumPageNavigation(NavigationHandle handle) implements PageNavigation {}
