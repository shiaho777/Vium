package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Decision;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

@NullMarked
public record PagePermissionSettings(String origin, Map<Kind, Decision> decisions) {
    public record Rule(String origin, String topLevelOrigin) {}

    public record RevocationPolicy(
            BooleanSupplier enabled,
            Set<Kind> kinds,
            long unusedMillis,
            long reviewLifetimeMillis,
            long visitPrecisionMillis) {
        public RevocationPolicy {
            kinds = Set.copyOf(kinds);
        }
    }

    public record RevokedPermission(
            String origin, Set<Kind> kinds, long expirationMillis, long lifetimeMillis) {
        public RevokedPermission {
            kinds = Set.copyOf(kinds);
        }
    }

    public interface Store {
        List<Rule> getRules(Kind kind);

        @Nullable Decision getDecision(String origin, String topLevelOrigin, Kind kind);

        void setDecision(String origin, String topLevelOrigin, Kind kind, @Nullable Decision value);

        boolean isEnabled(Kind kind);

        void setEnabled(Kind kind, boolean enabled);

        @Nullable Decision getDefaultDecision(Kind kind);

        void setDefaultDecision(Kind kind, @Nullable Decision decision);

        void resetDefaultDecision(Kind kind);

        void configureRevocation(RevocationPolicy policy);

        List<RevokedPermission> getRevokedPermissions();

        void regrantRevokedPermissions(String origin);

        void undoRegrantRevokedPermissions(RevokedPermission permission);

        void clearRevokedPermissions();

        void restoreRevokedPermissions(List<RevokedPermission> permissions);

        default boolean isSoundPatternSupported(String pattern) {
            return false;
        }
    }

    public PagePermissionSettings {
        decisions = Collections.unmodifiableMap(new LinkedHashMap<>(decisions));
    }
}
