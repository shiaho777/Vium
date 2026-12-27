#ifndef COMPONENTS_OPTIMIZATION_GUIDE_CORE_FEATURE_REGISTRY_AUTOFILL_POLICY_PREFS_H_
#define COMPONENTS_OPTIMIZATION_GUIDE_CORE_FEATURE_REGISTRY_AUTOFILL_POLICY_PREFS_H_

namespace optimization_guide::prefs {

inline constexpr char kGeminiSettings[] = "browser.gemini_settings";

inline constexpr char kAutofillPredictionImprovementsEnterprisePolicyAllowed[] =
    "optimization_guide.model_execution.autofill_prediction_improvements_"
    "enterprise_policy_allowed";

inline constexpr char kFindAndFillWithGeminiSettings[] =
    "autofill.personal_context.find_and_fill_with_gemini_settings";

}

#endif
