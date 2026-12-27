#ifndef COMPONENTS_PERSONAL_CONTEXT_CORE_PERSONAL_CONTEXT_ELIGIBILITY_STATE_H_
#define COMPONENTS_PERSONAL_CONTEXT_CORE_PERSONAL_CONTEXT_ELIGIBILITY_STATE_H_

namespace personal_context {

// Tracks the global eligibility state of the feature for the current profile.
// Used by consuming features to determine both feature execution and UI
// entrypoint visibility.
enum class PersonalContextEligibilityState {
  kDisabledNotEligible = 0,  // Not eligible.
  // TODO(crbug.com/494149753): Set to 1 once
  // `kPersonalContextForceEnablementStateParam` is removed.
  kEligible = 2  // Eligible.
};

}

#endif
