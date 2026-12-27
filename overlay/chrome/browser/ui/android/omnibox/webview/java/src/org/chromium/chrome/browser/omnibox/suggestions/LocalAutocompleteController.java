package org.chromium.chrome.browser.omnibox.suggestions;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniPtr;
import org.jni_zero.JniType;
import org.jni_zero.JniTypeToken;
import org.jni_zero.JniUniquePtr;
import org.jni_zero.NativeMethods;

import org.chromium.base.StrictModeContext;
import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.omnibox.MatchClassificationStyle;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.search_engines.TemplateUrlServiceFactory;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.components.metrics.OmniboxEventProtosIntDef.PageClassification;
import org.chromium.components.omnibox.AutocompleteInput;
import org.chromium.components.omnibox.AutocompleteMatch;
import org.chromium.components.omnibox.AutocompleteMatch.MatchClassification;
import org.chromium.components.omnibox.AutocompleteResult;
import org.chromium.components.omnibox.AutocompleteStopReason;
import org.chromium.components.omnibox.DocumentType;
import org.chromium.components.omnibox.OmniboxSuggestionKind;
import org.chromium.components.omnibox.OmniboxSuggestionType;
import org.chromium.components.omnibox.PageClassificationUtils;
import org.chromium.components.search_engines.StarterPackId;
import org.chromium.components.search_engines.TemplateUrl;
import org.chromium.content_public.browser.WebContents;
import org.chromium.omnibox.mojom.NavigationPredictor;
import org.chromium.ui.base.PageTransition;
import org.chromium.url.GURL;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

@NullMarked
@JNINamespace("vium")
public final class LocalAutocompleteController extends AutocompleteController
        implements Destroyable {
    private static final int MAX_BOOKMARK_MATCHES = 5;
    private static final int MAX_MATCHES = 10;

    @JniType("::vium::LocalAutocompleteRequests")
    interface NativeRequests extends JniTypeToken {}

    static final class Navigation {
        final GURL url;
        final String text;
        final boolean search;
        final String keyword;

        Navigation(GURL url, String text, boolean search, String keyword) {
            this.url = url;
            this.text = text;
            this.search = search;
            this.keyword = keyword;
        }
    }

    private final Profile mProfile;
    private final Supplier<List<Tab>> mOpenTabs;
    private final Supplier<@Nullable String> mSwitchTabLabel;
    private final Predicate<GURL> mPrefetch;
    private final JniUniquePtr<NativeRequests> mNativeRequests;
    private final Map<GURL, AutocompleteMatch> mMatches = new LinkedHashMap<>();
    private long mRequest;
    private boolean mWaitingForHistory;
    private boolean mWaitingForClipboard;
    private boolean mDestroyed;
    private @Nullable AutocompleteMatch mClipboardMatch;
    private String mBookmarkQuery = "";

    public LocalAutocompleteController(
            Profile profile, Supplier<List<Tab>> openTabs,
            Supplier<@Nullable String> switchTabLabel, Predicate<GURL> prefetch) {
        super(0);
        mProfile = profile;
        mOpenTabs = openTabs;
        mSwitchTabLabel = switchTabLabel;
        mPrefetch = prefetch;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            mNativeRequests =
                    LocalAutocompleteControllerJni.get()
                            .init(
                                    ProfileManager.requireLocalOriginalProfileDirectory(profile)
                                            .getAbsolutePath());
        }
    }

    @Override
    public void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        mMatches.clear();
        mClipboardMatch = null;
        mNativeRequests.destroy();
    }

    @Override
    public @Nullable AutocompleteMatch classify(String text) {
        if (mDestroyed) return null;
        return classify(text, PageClassification.OTHER, false);
    }

    @Override
    public void start(
            @Nullable WebContents webContents,
            AutocompleteInput input,
            int cursorPosition,
            boolean preventInlineAutocomplete) {
        if (mDestroyed || handleLocalSearchMode(input)) return;
        String text = input.getTextForAutocomplete().strip();
        if (text.isEmpty()) {
            startZeroSuggest(webContents, input);
            return;
        }

        beginQuery();
        var match = classify(text, input.getPageClassification(), input.allowExactKeywordMatch());
        if (match != null) mMatches.put(match.getUrl(), match);
        if (input.getSiteSearchData() != null) {
            publish(true);
            return;
        }
        String query = input.getUserText().strip();
        addOpenTabs(input, query);
        mBookmarkQuery = query;
        requestBookmarkMatches();
        queryHistory(query);
    }

    @Override
    public void startZeroSuggest(@Nullable WebContents webContents, AutocompleteInput input) {
        if (mDestroyed || handleLocalSearchMode(input)) return;
        beginQuery();
        GURL currentUrl = input.getPageUrl();
        if (isWebUrl(currentUrl)) {
            mMatches.put(
                    currentUrl,
                    createMatch(
                            OmniboxSuggestionType.URL_WHAT_YOU_TYPED,
                            PageTransition.TYPED,
                            currentUrl.getSpec(),
                            "",
                            currentUrl,
                            false,
                            false,
                            null));
        }
        int page = input.getPageClassification();
        addOpenTabs(input, "");
        mWaitingForClipboard = !mProfile.isOffTheRecord()
                && page != PageClassification.OTHER_ON_CCT
                && page != PageClassification.SEARCH_RESULT_PAGE_ON_CCT;
        long request = mRequest;
        queryHistory("");
        if (request != mRequest || mDestroyed || !mWaitingForClipboard) return;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            LocalAutocompleteControllerJni.get().queryClipboard(mNativeRequests, this, request);
        }
    }

    @Override
    public void stop(@AutocompleteStopReason int stopReason) {
        if (mDestroyed) return;
        cancelPendingQueries();
        if (stopReason == AutocompleteStopReason.CLOBBERED) {
            mMatches.clear();
            mClipboardMatch = null;
            publish(true);
        }
    }

    @Override
    public void resetSession() {
        if (!mDestroyed) beginQuery();
    }

    @Override
    boolean onNavigationLikely(
            @Nullable WebContents webContents,
            AutocompleteMatch match,
            int matchIndex,
            @NavigationPredictor.EnumType int navigationPredictor) {
        GURL url = match.getUrl();
        return !mDestroyed
                && match.isSearchSuggestion()
                && mMatches.get(url) == match
                && mPrefetch.test(url);
    }

    @Override
    public @Nullable TemplateUrl getTemplateUrlForText(String text) {
        if (mDestroyed) return null;
        String keyword;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            keyword = LocalAutocompleteControllerJni.get().getKeyword(mNativeRequests, text);
        }
        return keyword.isEmpty()
                ? null
                : TemplateUrlServiceFactory.getForProfile(mProfile).getTemplateUrlForKeyword(keyword);
    }

    private @Nullable AutocompleteMatch classify(
            String text, @PageClassification int pageClassification, boolean allowKeyword) {
        Navigation navigation;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            navigation =
                    LocalAutocompleteControllerJni.get()
                            .classify(mNativeRequests, text, pageClassification, allowKeyword);
        }
        if (navigation == null) return null;
        boolean search = navigation.search;
        return createMatch(
                search ? OmniboxSuggestionType.SEARCH_WHAT_YOU_TYPED
                        : OmniboxSuggestionType.URL_WHAT_YOU_TYPED,
                search ? PageTransition.GENERATED : PageTransition.TYPED,
                navigation.text,
                "",
                navigation.url,
                search,
                true,
                navigation.keyword.isEmpty() ? null : navigation.keyword);
    }

    private void beginQuery() {
        cancelPendingQueries();
        mMatches.clear();
        mClipboardMatch = null;
        mBookmarkQuery = "";
    }

    private boolean handleLocalSearchMode(AutocompleteInput input) {
        var site = input.getSiteSearchData();
        @StarterPackId int starterPackId = site == null ? StarterPackId.NONE : site.starterPackId;
        String text = input.getUserText().strip();
        if (PageClassificationUtils.isHubOrTabSearch(input.getPageClassification())
                || starterPackId == StarterPackId.TABS) {
            beginQuery();
            onSuggestionsReceived(AutocompleteResult.fromCache(tabMatches(text, null, null), null), true);
            return true;
        }
        if (starterPackId == StarterPackId.BOOKMARKS) {
            beginQuery();
            mBookmarkQuery = text;
            requestBookmarkMatches();
            publish(true);
            return true;
        }
        if (starterPackId == StarterPackId.HISTORY) {
            beginQuery();
            queryHistory(text);
            return true;
        }
        return false;
    }

    private void addOpenTabs(AutocompleteInput input, String text) {
        int page = input.getPageClassification();
        if (mProfile.isOffTheRecord() || page == PageClassification.OTHER_ON_CCT
                || page == PageClassification.SEARCH_RESULT_PAGE_ON_CCT
                || input.getSiteSearchData() != null) return;
        String label = mSwitchTabLabel.get();
        if (label == null) return;
        for (var match : tabMatches(text, input.getPageUrl(), label)) {
            mMatches.put(match.getUrl(), match);
        }
    }

    private List<AutocompleteMatch> tabMatches(
            String text, @Nullable GURL current, @Nullable String label) {
        var terms = text.toLowerCase(Locale.ROOT).split("\\s+");
        var suggestions = new ArrayList<AutocompleteMatch>();
        var seen = new HashSet<>(mMatches.keySet());
        if (current != null) seen.add(current);
        for (Tab tab : mOpenTabs.get()) {
            GURL url = tab.getUrl();
            if (!url.isValid()) continue;
            if (label != null && (!isWebUrl(url) || tab.isOffTheRecord()
                    || tab.getTabHasSensitiveContent() || seen.contains(url))) continue;
            String title = tab.getTitle();
            String searchableText = (title + " " + url.getSpec()).toLowerCase(Locale.ROOT);
            boolean matches = true;
            for (String term : terms) {
                if (!searchableText.contains(term)) {
                    matches = false;
                    break;
                }
            }
            if (!matches) continue;
            seen.add(url);
            String display = title.isEmpty() ? url.getSpec() : title;
            String description = title.isEmpty() ? "" : url.getSpec();
            if (label != null) {
                display = url.getSpec();
                description = title.isEmpty() ? label : label + " · " + title;
            }
            suggestions.add(
                    createMatch(
                            OmniboxSuggestionType.OPEN_TAB,
                            PageTransition.TYPED,
                            display,
                            description,
                            url,
                            false,
                            false,
                            null,
                            tab.getId()));
            if (suggestions.size() == (label == null ? MAX_MATCHES : 2)) break;
        }
        return suggestions;
    }

    private void cancelPendingQueries() {
        ++mRequest;
        mWaitingForClipboard = false;
        if (mWaitingForHistory) {
            mWaitingForHistory = false;
            LocalAutocompleteControllerJni.get().cancelHistory(mNativeRequests);
        }
    }

    private void queryHistory(String query) {
        if (mProfile.isOffTheRecord() && query.isEmpty()) {
            publish(true);
            return;
        }
        long request = mRequest;
        mWaitingForHistory = true;
        publish(false);
        if (request != mRequest || mDestroyed) return;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            LocalAutocompleteControllerJni.get()
                    .queryHistory(mNativeRequests, this, query, request, MAX_MATCHES);
        }
    }

    @CalledByNative
    private void onHistoryResults(
            long request,
            @JniType("std::vector<GURL>") List<GURL> urls,
            @JniType("std::vector<std::u16string>") List<String> titles) {
        if (mDestroyed || request != mRequest || !mWaitingForHistory) return;
        mWaitingForHistory = false;
        requestBookmarkMatches();
        for (int i = 0; i < urls.size() && mMatches.size() < MAX_MATCHES; i++) {
            GURL url = urls.get(i);
            if (!isWebUrl(url) || mMatches.containsKey(url)) continue;
            mMatches.put(
                    url,
                    createMatch(
                            OmniboxSuggestionType.HISTORY_URL,
                            PageTransition.TYPED,
                            url.getSpec(),
                            titles.get(i),
                            url,
                            false,
                            false,
                            null));
        }
        publish(!mWaitingForClipboard);
    }

    @CalledByNative
    private void onClipboardType(
            long request, boolean isUrl, @JniType("std::u16string") String description) {
        if (mDestroyed || request != mRequest || !mWaitingForClipboard) return;
        mWaitingForClipboard = false;
        if (!description.isEmpty()) {
            var match = createMatch(
                    isUrl ? OmniboxSuggestionType.CLIPBOARD_URL : OmniboxSuggestionType.CLIPBOARD_TEXT,
                    isUrl ? PageTransition.TYPED : PageTransition.GENERATED,
                    "",
                    description,
                    GURL.emptyGURL(),
                    !isUrl,
                    false,
                    null);
            match.setClipboardContentLoader(callback -> loadClipboard(match, callback, isUrl));
            mClipboardMatch = match;
        }
        publish(!mWaitingForHistory);
    }

    private void loadClipboard(AutocompleteMatch match, Runnable completion, boolean isUrl) {
        if (mDestroyed || mClipboardMatch != match) {
            completion.run();
            return;
        }
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            LocalAutocompleteControllerJni.get()
                    .loadClipboard(mNativeRequests, match, completion, isUrl);
        }
    }

    @CalledByNative
    private static void onClipboardContent(
            AutocompleteMatch match,
            Runnable completion,
            @JniType("GURL") GURL url,
            @JniType("std::u16string") String contents) {
        if (url.isValid()) match.updateClipboardContent(contents, url, null, null, null);
        completion.run();
    }

    private void requestBookmarkMatches() {
        if (mBookmarkQuery.isEmpty()) return;
        LocalAutocompleteControllerJni.get()
                .queryBookmarks(mNativeRequests, this, mBookmarkQuery, MAX_BOOKMARK_MATCHES);
    }

    @CalledByNative
    private void onBookmarkResults(
            @JniType("std::vector<GURL>") List<GURL> urls,
            @JniType("std::vector<std::u16string>") List<String> titles) {
        for (int i = 0; i < urls.size(); i++) {
            GURL url = urls.get(i);
            if (!isWebUrl(url) || mMatches.containsKey(url)) continue;
            String title = titles.get(i);
            mMatches.put(
                    url,
                    createMatch(
                            OmniboxSuggestionType.BOOKMARK_TITLE,
                            PageTransition.AUTO_BOOKMARK,
                            title.isEmpty() ? url.getSpec() : title,
                            title.isEmpty() ? "" : url.getSpec(),
                            url,
                            false,
                            false,
                            null));
        }
    }

    private void publish(boolean isFinal) {
        var matches = new ArrayList<AutocompleteMatch>(MAX_MATCHES);
        for (var match : mMatches.values()) {
            if (matches.size() == MAX_MATCHES) break;
            matches.add(match);
        }
        var clipboard = mClipboardMatch;
        if (clipboard != null) {
            if (matches.size() == MAX_MATCHES) matches.remove(matches.size() - 1);
            matches.add(Math.min(1, matches.size()), clipboard);
        }
        onSuggestionsReceived(AutocompleteResult.fromCache(matches, null), isFinal);
    }

    private static boolean isWebUrl(GURL url) {
        return url.isValid() && UrlUtilities.isHttpOrHttps(url);
    }

    private static AutocompleteMatch createMatch(
            @OmniboxSuggestionType int type,
            int transition,
            String text,
            String description,
            GURL url,
            boolean search,
            boolean defaultMatch,
            @Nullable String keyword) {
        return createMatch(type, transition, text, description, url, search, defaultMatch, keyword, 0);
    }

    private static AutocompleteMatch createMatch(
            @OmniboxSuggestionType int type,
            int transition,
            String text,
            String description,
            GURL url,
            boolean search,
            boolean defaultMatch,
            @Nullable String keyword,
            int tabId) {
        boolean tabMatch = type == OmniboxSuggestionType.OPEN_TAB;
        int style = search || tabMatch || type == OmniboxSuggestionType.BOOKMARK_TITLE
                ? MatchClassificationStyle.NONE : MatchClassificationStyle.URL;
        return new AutocompleteMatch(
                type,
                Set.of(),
                search,
                search ? OmniboxSuggestionKind.SEARCH : OmniboxSuggestionKind.NAVIGATION,
                0,
                transition,
                text,
                List.of(new MatchClassification(0, style)),
                description,
                List.of(new MatchClassification(0, MatchClassificationStyle.NONE)),
                search ? text : url.getSpec(),
                url,
                GURL.emptyGURL(),
                null,
                false,
                StarterPackId.NONE,
                null,
                null,
                AutocompleteMatch.INVALID_GROUP,
                false,
                null,
                tabMatch,
                tabId,
                null,
                null,
                defaultMatch,
                "",
                "",
                null,
                keyword,
                null,
                DocumentType.NONE,
                false,
                "",
                "");
    }

    @CalledByNative
    private static Navigation createNavigation(
            @JniType("GURL") GURL url,
            @JniType("std::u16string") String text,
            boolean search,
            @JniType("std::u16string") String keyword) {
        return new Navigation(url, text, search, keyword);
    }

    @NativeMethods
    interface Natives {
        JniUniquePtr<NativeRequests> init(@JniType("std::string") String directory);

        @Nullable Navigation classify(
                JniPtr<NativeRequests> self,
                @JniType("std::u16string") String text,
                @PageClassification
                @JniType("metrics::OmniboxEventProto::PageClassification") int pageClassification,
                boolean allowKeyword);

        @JniType("std::u16string")
        String getKeyword(JniPtr<NativeRequests> self, @JniType("std::u16string") String text);

        void cancelHistory(JniPtr<NativeRequests> self);

        void queryClipboard(
                JniPtr<NativeRequests> self, LocalAutocompleteController caller, long request);

        void loadClipboard(
                JniPtr<NativeRequests> self,
                AutocompleteMatch match,
                Runnable completion,
                boolean preferUrl);

        void queryBookmarks(
                JniPtr<NativeRequests> self,
                LocalAutocompleteController caller,
                @JniType("std::u16string") String query,
                int maxMatches);

        void queryHistory(
                JniPtr<NativeRequests> self,
                LocalAutocompleteController caller,
                @JniType("std::u16string") String text,
                long request,
                int maxMatches);
    }
}
