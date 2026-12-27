#ifndef CHROME_COMMON_READALOUD_PREF_NAMES_H_
#define CHROME_COMMON_READALOUD_PREF_NAMES_H_

namespace prefs {

// Dictionary mapping language to Read Aloud voice. Keys are language names like
// "en" and values are voice ID strings.
inline constexpr char kReadAloudVoiceSettings[] = "readaloud.voices";

// Double indicating Read Aloud playback speed. Default is 1.0, double speed
// is 2.0, etc.
inline constexpr char kReadAloudSpeed[] = "readaloud.speed";

// Integer indicating Read Aloud playback mode (enum). Default is 0
// (UNSPECIFIED).
inline constexpr char kReadAloudPlaybackMode[] = "readaloud.playback_mode";

// Boolean that specifies whether Read Aloud highlights words on the page during
// playback and scrolls the page to match the playback position.
inline constexpr char kReadAloudHighlightingEnabled[] =
    "readaloud.highlighting_enabled";

// Boolean that specifies whether the user has opted into sharing page content
// and URLs with Google for Read Aloud audio playback.
inline constexpr char kReadAloudOptedIn[] = "readaloud.opted_in";

// Boolean that specifies whether the ListenToThisPageEnabled policy is true or
// not.
inline constexpr char kListenToThisPageEnabled[] =
    "readaloud.listen_to_this_page_enabled";

// Dictionary storing details about past synthetic trials. Key is (feature name,
// synthetic trial suffix) and value is a field trial name. sessions.
inline constexpr char kReadAloudSyntheticTrials[] =
    "readaloud.synthetic_trials";

}  // namespace prefs

#endif
