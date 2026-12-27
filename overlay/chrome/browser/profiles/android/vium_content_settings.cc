#include <cstdint>
#include <initializer_list>
#include <limits>
#include <string>
#include <vector>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/scoped_refptr.h"
#include "base/time/time.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/content_settings/core/browser/content_settings_uma_util.h"
#include "components/content_settings/core/browser/content_settings_observer.h"
#include "components/content_settings/core/browser/host_content_settings_map.h"
#include "components/content_settings/core/common/content_settings.h"
#include "components/content_settings/core/common/content_settings_pattern.h"
#include "components/content_settings/core/common/content_settings_types.h"
#include "url/gurl.h"

#include "chrome/android/local_profile_preferences_jni/WebViewContentSettingsBindings_jni.h"

namespace vium {
namespace {

HostContentSettingsMap& GetMap(int64_t handle) {
  return *reinterpret_cast<HostContentSettingsMap*>(handle);
}

bool IsSupportedSetting(int32_t value) {
  return value == CONTENT_SETTING_DEFAULT || value == CONTENT_SETTING_ALLOW ||
         value == CONTENT_SETTING_BLOCK;
}

class SettingsObservation final : public content_settings::Observer {
 public:
  SettingsObservation(HostContentSettingsMap& map,
                      const jni_zero::JavaRef<jobject>& observer)
      : map_(&map), observer_(observer) {
    map_->AddObserver(this);
  }

  ~SettingsObservation() override { map_->RemoveObserver(this); }

  void OnContentSettingChanged(const ContentSettingsPattern& primary,
                               const ContentSettingsPattern& secondary,
                               ContentSettingsTypeSet types) override {
    Java_WebViewContentSettingsBindings_notifyContentSettingChanged(
        jni_zero::AttachCurrentThread(), observer_, primary.ToString(),
        secondary.ToString(), static_cast<int32_t>(types.GetTypeOrDefault()));
  }

 private:
  scoped_refptr<HostContentSettingsMap> map_;
  jni_zero::ScopedJavaGlobalRef<jobject> observer_;
};

bool IsThirdPartyRule(const ContentSettingsPattern& primary,
                      const ContentSettingsPattern& secondary) {
  const auto wildcard = ContentSettingsPattern::Wildcard();
  return primary == wildcard && secondary.IsValid() && secondary != wildcard;
}

}

static int64_t JNI_WebViewContentSettingsBindings_Create(
    const std::string& profile_path,
    bool off_the_record) {
  auto map = base::MakeRefCounted<HostContentSettingsMap>(
      &GetLocalProfilePreferences(base::FilePath(profile_path)), off_the_record,
      true, false, false);
  return reinterpret_cast<intptr_t>(map.release());
}

static void JNI_WebViewContentSettingsBindings_Destroy(int64_t handle) {
  auto& map = GetMap(handle);
  map.ShutdownOnUIThread();
  map.Release();
}

static int64_t JNI_WebViewContentSettingsBindings_CreateObserver(
    int64_t handle,
    const jni_zero::JavaRef<jobject>& observer) {
  return reinterpret_cast<intptr_t>(new SettingsObservation(GetMap(handle), observer));
}

static void JNI_WebViewContentSettingsBindings_DestroyObserver(int64_t handle) {
  delete reinterpret_cast<SettingsObservation*>(handle);
}

static std::vector<int32_t> JNI_WebViewContentSettingsBindings_GetThirdPartyCookieRule(
    int64_t handle, const std::string& url) {
  const GURL first_party(url);
  content_settings::SettingInfo info;
  const auto value = GetMap(handle).GetContentSetting(
      GURL(), first_party, ContentSettingsType::COOKIES, &info);
  if (!first_party.SchemeIsHTTPOrHTTPS() ||
      !IsThirdPartyRule(info.primary_pattern, info.secondary_pattern)) {
    return {CONTENT_SETTING_DEFAULT, static_cast<int32_t>(content_settings::SettingSource::kNone)};
  }
  return {value, static_cast<int32_t>(info.source)};
}

static void JNI_WebViewContentSettingsBindings_SetThirdPartyCookieRule(
    int64_t handle, const std::string& url, int32_t value) {
  const GURL first_party(url);
  if (!first_party.SchemeIsHTTPOrHTTPS() || !IsSupportedSetting(value)) return;
  auto& map = GetMap(handle);
  content_settings::SettingInfo info;
  map.GetContentSetting(GURL(), first_party, ContentSettingsType::COOKIES, &info);
  auto primary = ContentSettingsPattern::Wildcard();
  auto secondary = ContentSettingsPattern::FromURLToSchemefulSitePattern(first_party);
  if (value == CONTENT_SETTING_DEFAULT && IsThirdPartyRule(info.primary_pattern, info.secondary_pattern)) {
    secondary = info.secondary_pattern;
  }
  if (!secondary.IsValid() || secondary == primary) return;
  map.SetContentSettingCustomScope(primary, secondary, ContentSettingsType::COOKIES,
                                   static_cast<ContentSetting>(value));
}

static void JNI_WebViewContentSettingsBindings_GetExceptions(
    JNIEnv* env,
    int64_t handle,
    ContentSettingsType type,
    const jni_zero::JavaRef<jobject>& exceptions) {
  const auto wildcard = ContentSettingsPattern::Wildcard();
  for (const auto& entry : GetMap(handle).GetSettingsForOneType(type)) {
    if (entry.primary_pattern == wildcard && entry.secondary_pattern == wildcard) {
      continue;
    }
    if (type == ContentSettingsType::COOKIES &&
        !IsThirdPartyRule(entry.primary_pattern, entry.secondary_pattern)) {
      continue;
    }
    Java_WebViewContentSettingsBindings_addException(
        env, exceptions, static_cast<int32_t>(type),
        entry.primary_pattern.ToString(), entry.secondary_pattern.ToString(),
        entry.GetContentSetting(), static_cast<int32_t>(entry.source));
  }
}

static int32_t JNI_WebViewContentSettingsBindings_GetException(
    int64_t handle,
    ContentSettingsType type,
    const std::string& requesting,
    const std::string& embedding) {
  content_settings::SettingInfo info;
  const auto value = GetMap(handle).GetContentSetting(
      GURL(requesting), GURL(embedding), type, &info);
  const auto wildcard = ContentSettingsPattern::Wildcard();
  if (type == ContentSettingsType::COOKIES &&
      !IsThirdPartyRule(info.primary_pattern, info.secondary_pattern)) {
    return CONTENT_SETTING_DEFAULT;
  }
  return info.primary_pattern == wildcard && info.secondary_pattern == wildcard
             ? CONTENT_SETTING_DEFAULT
             : value;
}

static void JNI_WebViewContentSettingsBindings_SetException(
    int64_t handle,
    ContentSettingsType type,
    const std::string& requesting,
    const std::string& embedding,
    int32_t value,
    bool custom_scope) {
  if (!IsSupportedSetting(value)) {
    return;
  }
  const auto setting = static_cast<ContentSetting>(value);
  auto& map = GetMap(handle);
  if (!custom_scope) {
    if (type == ContentSettingsType::COOKIES) return;
    const GURL origin(requesting);
    if (origin.is_valid()) {
      map.SetContentSettingDefaultScope(origin, GURL(embedding), type,
                                       setting);
    }
    return;
  }
  const auto primary = ContentSettingsPattern::FromString(requesting);
  const auto secondary = ContentSettingsPattern::FromString(embedding);
  if (type == ContentSettingsType::COOKIES && !IsThirdPartyRule(primary, secondary)) return;
  if (primary.IsValid() && secondary.IsValid()) {
    map.SetContentSettingCustomScope(primary, secondary, type, setting);
  }
}

static int32_t JNI_WebViewContentSettingsBindings_GetDefaultSetting(
    int64_t handle, ContentSettingsType type) {
  return GetMap(handle).GetDefaultContentSetting(type, nullptr);
}

static int32_t JNI_WebViewContentSettingsBindings_GetDefaultSettingSource(
    int64_t handle,
    ContentSettingsType type) {
  content_settings::ProviderType provider = content_settings::ProviderType::kNone;
  GetMap(handle).GetDefaultContentSetting(type, &provider);
  return static_cast<int32_t>(content_settings::GetSettingSourceFromProviderType(provider));
}

static void JNI_WebViewContentSettingsBindings_SetDefaultSetting(
    int64_t handle, ContentSettingsType type, int32_t value) {
  if (IsSupportedSetting(value)) {
    GetMap(handle).SetDefaultContentSetting(type,
                                           static_cast<ContentSetting>(value));
  }
}

static void JNI_WebViewContentSettingsBindings_ClearExceptions(
    int64_t handle,
    int64_t begin_inclusive,
    int64_t end_exclusive) {
  const auto begin = begin_inclusive == std::numeric_limits<int64_t>::min()
                         ? base::Time()
                         : base::Time::FromMillisecondsSinceUnixEpoch(begin_inclusive);
  const auto end = end_exclusive == std::numeric_limits<int64_t>::max()
                       ? base::Time::Max()
                       : base::Time::FromMillisecondsSinceUnixEpoch(end_exclusive);
  for (auto type : {ContentSettingsType::REQUEST_DESKTOP_SITE,
                    ContentSettingsType::AUTO_DARK_WEB_CONTENT,
                    ContentSettingsType::JAVASCRIPT,
                    ContentSettingsType::POPUPS,
                    ContentSettingsType::COOKIES}) {
    GetMap(handle).ClearSettingsForOneTypeWithPredicate(
        type, begin, end,
        base::BindRepeating([](const ContentSettingsPattern& primary,
                               const ContentSettingsPattern& secondary) {
          const auto wildcard = ContentSettingsPattern::Wildcard();
          return primary != wildcard || secondary != wildcard;
        }));
  }
}

static bool JNI_WebViewContentSettingsBindings_IsPatternValid(
    const std::string& pattern) {
  return ContentSettingsPattern::FromString(pattern).IsValid();
}

static bool JNI_WebViewContentSettingsBindings_UrlMatchesPattern(
    const std::string& url,
    const std::string& pattern) {
  const auto content_pattern = ContentSettingsPattern::FromString(pattern);
  return content_pattern.IsValid() && content_pattern.Matches(GURL(url));
}

static int32_t JNI_WebViewContentSettingsBindings_GetSettingSource(int32_t provider) {
  return static_cast<int32_t>(content_settings::GetSettingSourceFromProviderType(
      static_cast<content_settings::ProviderType>(provider)));
}

static void JNI_WebViewContentSettingsBindings_RecordContentSettingsHistogram(
    const std::string& histogram,
    ContentSettingsType type) {
  content_settings_uma_util::RecordContentSettingsHistogram(histogram, type);
}

static std::string JNI_WebViewContentSettingsBindings_ConvertPattern(
    const std::string& pattern,
    bool include_subdomains) {
  const auto original = ContentSettingsPattern::FromString(pattern);
  if (!original.IsValid()) {
    return pattern;
  }
  if (include_subdomains) {
    const auto wildcard = ContentSettingsPattern::ToDomainWildcardPattern(original);
    if (wildcard.IsValid()) {
      return wildcard.ToString();
    }
  }
  return ContentSettingsPattern::ToHostOnlyPattern(original).ToString();
}

}

DEFINE_JNI(WebViewContentSettingsBindings)
