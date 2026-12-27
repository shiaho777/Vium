package org.chromium.chrome.browser.translate;

import org.jni_zero.CalledByNative;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.language.settings.LanguageItem;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
public final class TranslateProfileBridge {
    private TranslateProfileBridge() {}

    @CalledByNative
    private static void addNewLanguageItemToList(
            List<LanguageItem> list,
            @JniType("std::string") String code,
            @JniType("std::string") String displayName,
            @JniType("std::string") String nativeDisplayName,
            boolean supportTranslate) {
        list.add(new LanguageItem(code, displayName, nativeDisplayName, supportTranslate));
    }

    @NativeMethods
    public interface Natives {
        @JniType("std::string")
        String getTargetLanguage(Profile profile);

        void setDefaultTargetLanguage(
                Profile profile,
                @JniType("std::string") @Nullable String targetLanguage);

        void resetAcceptLanguages(
                Profile profile, @JniType("std::string") String defaultLocale);

        void getChromeAcceptLanguages(
                Profile profile, List<LanguageItem> list);

        @JniType("std::vector<std::string>")
        List<String> getUserAcceptLanguages(Profile profile);

        @JniType("std::vector<std::string>")
        List<String> getAlwaysTranslateLanguages(Profile profile);

        @JniType("std::vector<std::string>")
        List<String> getNeverTranslateLanguages(Profile profile);

        void setLanguageAlwaysTranslateState(
                Profile profile,
                @JniType("std::string") @Nullable String language,
                boolean alwaysTranslate);

        void updateUserAcceptLanguages(
                Profile profile,
                @JniType("std::string") @Nullable String language,
                boolean add);

        void moveAcceptLanguage(
                Profile profile,
                @JniType("std::string") String language,
                int offset);

        void setLanguageOrder(
                Profile profile,
                @JniType("std::vector<std::string>") String[] codes);

        boolean isBlockedLanguage(
                Profile profile, @JniType("std::string") String language);

        void setLanguageBlockedState(
                Profile profile,
                @JniType("std::string") @Nullable String language,
                boolean blocked);

        boolean getAppLanguagePromptShown(Profile profile);

        void setAppLanguagePromptShown(Profile profile);
    }
}
