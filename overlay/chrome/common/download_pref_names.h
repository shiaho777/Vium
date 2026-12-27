#ifndef CHROME_COMMON_DOWNLOAD_PREF_NAMES_H_
#define CHROME_COMMON_DOWNLOAD_PREF_NAMES_H_

#include "build/build_config.h"

namespace prefs {

inline constexpr char kPromptForDownload[] = "download.prompt_for_download";
inline constexpr char kDownloadDefaultDirectory[] =
    "download.default_directory";
inline constexpr char kSaveFileDefaultDirectory[] =
    "savefile.default_directory";

#if BUILDFLAG(IS_ANDROID)
inline constexpr char kAutoOpenPdfEnabled[] = "download.auto_open_pdf_enabled";
inline constexpr char kPromptForDownloadAndroid[] =
    "download.prompt_for_download_android";
inline constexpr char kShowMissingSdCardErrorAndroid[] =
    "download.show_missing_sd_card_error_android";
#endif

}

#endif
