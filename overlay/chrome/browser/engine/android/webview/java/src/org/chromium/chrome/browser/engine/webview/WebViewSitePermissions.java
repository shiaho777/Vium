package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Decision;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;
import org.chromium.chrome.browser.engine.PagePermissionSettings;
import org.chromium.chrome.browser.engine.PagePermissionSettings.RevocationPolicy;
import org.chromium.chrome.browser.engine.PagePermissionSettings.RevokedPermission;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

@NullMarked
public final class WebViewSitePermissions implements PagePermissionSettings.Store {
    private static final String LEGACY_DEFAULT_KEY_PREFIX = "default:";
    private static final String DEFAULT_DECISION_KEY_PREFIX = "default-decision:";
    private static final long UNKNOWN_MODIFICATION_TIME = Long.MIN_VALUE;
    private static final String REVOKED_KEY_PREFIX = "revoked-unused:";
    private static final long WINDOWS_EPOCH_OFFSET_MILLIS = 11644473600000L;
    private static final long MAX_SCAN_INTERVAL_MILLIS = 60 * 60 * 1000;

    private record Rule(
            Decision decision, long modifiedAtMillis, long lastVisitedMillis, boolean bypassed) {
        String serialize() {
            return decision.name() + ":" + modifiedAtMillis + ":" + lastVisitedMillis + ":" + bypassed;
        }
    }

    private final @Nullable String mProfileName;
    private final @Nullable SharedPreferences mPreferences;
    private final @Nullable WebViewSitePermissions mRegularPermissions;
    private final Map<String, Rule> mMemory = new HashMap<>();
    private final Map<Kind, @Nullable Decision> mDefaultOverrides = new EnumMap<>(Kind.class);
    private final IdentityHashMap<Object, Map<String, Long>> mOneTimeGrants = new IdentityHashMap<>();
    private final List<Runnable> mSoundObservers = new ArrayList<>();
    private @Nullable RevocationPolicy mRevocationPolicy;
    private long mNextRevocationScanMillis;
    private boolean mRevocationWasEnabled;

    public static WebViewSitePermissions inMemory(@Nullable String profileName) {
        return inMemory(profileName, null);
    }

    static WebViewSitePermissions inMemory(
            @Nullable String profileName, @Nullable WebViewSitePermissions regularPermissions) {
        return new WebViewSitePermissions(profileName, null, regularPermissions);
    }

    public static WebViewSitePermissions persistent(Context context, @Nullable String profileName) {
        String name =
                profileName == null
                        ? "default"
                        : "named_"
                                + Base64.encodeToString(
                                        profileName.getBytes(StandardCharsets.UTF_8),
                                        Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        SharedPreferences preferences =
                context.getApplicationContext()
                        .getSharedPreferences("vium_web_permissions_" + name, Context.MODE_PRIVATE);
        return new WebViewSitePermissions(profileName, preferences, null);
    }

    private WebViewSitePermissions(
            @Nullable String profileName,
            @Nullable SharedPreferences preferences,
            @Nullable WebViewSitePermissions regularPermissions) {
        mProfileName = profileName;
        mPreferences = preferences;
        mRegularPermissions = regularPermissions;
    }

    @Nullable String getProfileName() {
        return mProfileName;
    }

    void clearInMemory() {
        mMemory.clear();
        mDefaultOverrides.clear();
        mOneTimeGrants.clear();
        notifySoundObservers();
    }

    void addSoundObserver(Runnable observer) {
        mSoundObservers.add(observer);
        if (mRegularPermissions != null) mRegularPermissions.addSoundObserver(observer);
    }

    void removeSoundObserver(Runnable observer) {
        mSoundObservers.remove(observer);
        if (mRegularPermissions != null) mRegularPermissions.removeSoundObserver(observer);
    }

    private void notifySoundObservers() {
        for (var observer : new ArrayList<>(mSoundObservers)) observer.run();
    }

    @Nullable Decision get(String topLevel, String origin, Kind kind) {
        String key = key(topLevel, origin, kind);
        Rule rule =
                mPreferences == null
                        ? mMemory.get(key)
                        : readRule(mPreferences.getString(key, null));
        return rule == null ? null : rule.decision();
    }

    @Override
    public List<PagePermissionSettings.Rule> getRules(Kind kind) {
        var rules = new ArrayList<PagePermissionSettings.Rule>();
        String suffix = " " + kind.name();
        forEachStoredRule(
                (key, rule) -> {
                    if (!key.endsWith(suffix)) return;
                    int topLevelEnd = key.indexOf(' ');
                    int originEnd = key.length() - suffix.length();
                    if (topLevelEnd <= 0 || topLevelEnd + 1 >= originEnd) return;
                    rules.add(
                            new PagePermissionSettings.Rule(
                                    key.substring(topLevelEnd + 1, originEnd),
                                    key.substring(0, topLevelEnd)));
                });
        return rules;
    }

    @Override
    public @Nullable Decision getDecision(String origin, String topLevelOrigin, Kind kind) {
        String topLevel = settingsOrigin(topLevelOrigin, kind);
        String requesting = settingsOrigin(origin, kind);
        if (topLevel == null || requesting == null) return null;
        return kind == Kind.SOUND
                ? getSoundRule(topLevel, requesting, true)
                : get(topLevel, requesting, kind);
    }

    @Override
    public void setDecision(
            String origin, String topLevelOrigin, Kind kind, @Nullable Decision decision) {
        String topLevel = settingsOrigin(topLevelOrigin, kind);
        String requesting = settingsOrigin(origin, kind);
        if (topLevel == null || requesting == null) {
            throw new IllegalArgumentException("Invalid origin for " + kind);
        }
        if (decision != null && decision != Decision.ALLOW && decision != Decision.BLOCK) {
            throw new IllegalArgumentException("A stored site permission must be allow or block");
        }
        String key = key(topLevel, requesting, kind);
        for (var grants : mOneTimeGrants.values()) grants.remove(key);
        mOneTimeGrants.values().removeIf(Map::isEmpty);
        if (decision != null) {
            put(topLevel, requesting, Set.of(kind), decision);
        } else if (mPreferences != null) {
            mPreferences.edit().remove(key).remove(revokedKey(requesting)).apply();
        } else {
            mMemory.remove(key);
        }
        if (kind == Kind.SOUND) notifySoundObservers();
    }

    @Override
    public boolean isEnabled(Kind kind) {
        return getDefaultDecision(kind) != Decision.BLOCK;
    }

    @Override
    public @Nullable Decision getDefaultDecision(Kind kind) {
        if (mPreferences != null) {
            String value = mPreferences.getString(DEFAULT_DECISION_KEY_PREFIX + kind.name(), null);
            if (value == null) {
                return mPreferences.getBoolean(LEGACY_DEFAULT_KEY_PREFIX + kind.name(), true)
                        ? initialDefault(kind) : Decision.BLOCK;
            }
            return switch (value) {
                case "ALLOW" -> initialDefault(kind);
                case "BLOCK" -> Decision.BLOCK;
                default -> null;
            };
        }
        if (mDefaultOverrides.containsKey(kind)) return mDefaultOverrides.get(kind);
        return mRegularPermissions == null
                ? initialDefault(kind) : mRegularPermissions.getDefaultDecision(kind);
    }

    private static @Nullable Decision initialDefault(Kind kind) {
        return kind == Kind.PROTECTED_MEDIA_IDENTIFIER || kind == Kind.SOUND ? Decision.ALLOW : null;
    }

    @Override
    public void setEnabled(Kind kind, boolean enabled) {
        @Nullable Decision enabledDefault = kind == Kind.SOUND ? Decision.ALLOW : null;
        setDefaultDecision(kind, enabled ? enabledDefault : Decision.BLOCK);
    }

    @Override
    public void setDefaultDecision(Kind kind, @Nullable Decision decision) {
        if (decision != null && decision != Decision.BLOCK
                && (decision != Decision.ALLOW || initialDefault(kind) != Decision.ALLOW)) {
            throw new IllegalArgumentException("Invalid default for " + kind);
        }
        if (mPreferences != null) {
            mPreferences.edit()
                    .putString(DEFAULT_DECISION_KEY_PREFIX + kind.name(),
                            decision == null ? "ASK" : decision.name())
                    .remove(LEGACY_DEFAULT_KEY_PREFIX + kind.name())
                    .apply();
        } else {
            mDefaultOverrides.put(kind, decision);
        }
        if (decision == Decision.BLOCK) discardOneTimeGrants(kind);
        if (kind == Kind.SOUND) notifySoundObservers();
    }

    @Override
    public void resetDefaultDecision(Kind kind) {
        if (mPreferences != null) {
            mPreferences.edit()
                    .remove(DEFAULT_DECISION_KEY_PREFIX + kind.name())
                    .remove(LEGACY_DEFAULT_KEY_PREFIX + kind.name())
                    .apply();
        } else {
            mDefaultOverrides.remove(kind);
        }
        if (!isEnabled(kind)) discardOneTimeGrants(kind);
        if (kind == Kind.SOUND) notifySoundObservers();
    }

    private void discardOneTimeGrants(Kind kind) {
        String suffix = " " + kind.name();
        for (var grants : mOneTimeGrants.values()) {
            grants.keySet().removeIf(key -> key.endsWith(suffix));
        }
        mOneTimeGrants.values().removeIf(Map::isEmpty);
    }

    boolean isBlocked(String topLevel, String origin, Kind kind) {
        Decision decision = get(topLevel, origin, kind);
        return decision == Decision.BLOCK || (decision == null && !isEnabled(kind));
    }

    boolean isSoundBlocked(String url) {
        Decision decision = getDecision(url, url, Kind.SOUND);
        return decision == Decision.BLOCK || (decision == null && !isEnabled(Kind.SOUND));
    }

    @Override
    public boolean isSoundPatternSupported(String pattern) {
        return settingsOrigin(pattern, Kind.SOUND) != null;
    }

    void setSoundMuted(String url, boolean muted, boolean offTheRecord) {
        String origin = WebViewPermissionRequests.httpOrigin(url, true);
        if (origin == null) return;
        Decision desired = muted ? Decision.BLOCK : Decision.ALLOW;
        Decision inherited = getSoundRule(origin, origin, false);
        if (inherited == null) inherited = isEnabled(Kind.SOUND) ? Decision.ALLOW : Decision.BLOCK;
        setDecision(origin, origin, Kind.SOUND, !offTheRecord && desired == inherited ? null : desired);
    }

    private static @Nullable String settingsOrigin(String value, Kind kind) {
        if (kind != Kind.SOUND) return WebViewPermissionRequests.secureOrigin(value);
        if ("*".equals(value)) return value;
        String origin = WebViewPermissionRequests.httpOrigin(value, true);
        if (origin != null) return origin;
        boolean subdomains = value.startsWith("[*.]");
        String domain = subdomains ? value.substring(4) : value;
        String normalized = WebViewPermissionRequests.httpOrigin("https://" + domain, false);
        if (normalized == null) return null;
        String host = Uri.parse(normalized).getHost();
        if (host == null || !host.equalsIgnoreCase(domain)) return null;
        return subdomains ? "[*.]" + host : host;
    }

    private @Nullable Decision getSoundRule(
            String topLevel, String requesting, boolean includeExactRule) {
        Decision decision = includeExactRule ? get(topLevel, requesting, Kind.SOUND) : null;
        if (decision != null || !topLevel.equals(requesting) || !requesting.contains("://")) {
            return decision;
        }
        String host = Uri.parse(requesting).getHost();
        if (host == null) return null;
        decision = get(host, host, Kind.SOUND);
        if (decision != null) return decision;
        while (!host.isEmpty()) {
            String pattern = "[*.]" + host;
            decision = get(pattern, pattern, Kind.SOUND);
            if (decision != null) return decision;
            int dot = host.indexOf('.');
            if (dot < 0) break;
            host = host.substring(dot + 1);
        }
        return get("*", "*", Kind.SOUND);
    }

    void put(String topLevel, String origin, Set<Kind> kinds, Decision decision) {
        if (decision != Decision.ALLOW && decision != Decision.BLOCK) return;
        long now = System.currentTimeMillis();
        long visited = decision == Decision.ALLOW && topLevel.equals(origin)
                ? coarseVisitTime(now) : UNKNOWN_MODIFICATION_TIME;
        var rule = new Rule(decision, now, visited, false);
        var editor = mPreferences == null ? null : mPreferences.edit().remove(revokedKey(origin));
        for (Kind kind : kinds) {
            String key = key(topLevel, origin, kind);
            if (editor == null) mMemory.put(key, rule);
            else editor.putString(key, rule.serialize());
        }
        if (editor != null) editor.apply();
    }

    private static @Nullable Rule readRule(@Nullable String saved) {
        if (saved == null) return null;
        String[] parts = saved.split(":", -1);
        Decision decision = switch (parts[0]) {
            case "ALLOW" -> Decision.ALLOW;
            case "BLOCK" -> Decision.BLOCK;
            default -> null;
        };
        if (decision == null) return null;
        long modified = UNKNOWN_MODIFICATION_TIME;
        long visited = UNKNOWN_MODIFICATION_TIME;
        boolean bypassed = false;
        try {
            if (parts.length >= 2) modified = Long.parseLong(parts[1]);
            if (parts.length >= 3) visited = Long.parseLong(parts[2]);
            if (parts.length >= 4) bypassed = Boolean.parseBoolean(parts[3]);
        } catch (NumberFormatException invalid) {
            visited = UNKNOWN_MODIFICATION_TIME;
        }
        return new Rule(decision, modified, visited, bypassed);
    }

    @Override
    public void configureRevocation(RevocationPolicy policy) {
        if (mPreferences == null) return;
        mRevocationPolicy = policy;
        runRevocationIfDue(System.currentTimeMillis(), false);
    }

    void onPageVisited(String url) {
        var policy = mRevocationPolicy;
        if (policy == null || mPreferences == null) return;
        String origin = WebViewPermissionRequests.secureOrigin(url);
        if (origin == null) return;
        long now = System.currentTimeMillis();
        long visited = coarseVisitTime(now);
        var editor = mPreferences.edit();
        boolean changed = false;
        for (Kind kind : policy.kinds()) {
            String key = key(origin, origin, kind);
            Rule rule = readRule(mPreferences.getString(key, null));
            if (rule == null || rule.decision() != Decision.ALLOW || rule.bypassed()
                    || rule.lastVisitedMillis() == visited) {
                continue;
            }
            editor.putString(key, new Rule(rule.decision(), rule.modifiedAtMillis(), visited,
                    false).serialize());
            changed = true;
        }
        if (changed) editor.apply();
        runRevocationIfDue(now, false);
    }

    private long coarseVisitTime(long now) {
        var policy = mRevocationPolicy;
        long precision = policy == null ? 7L * 24 * 60 * 60 * 1000 : policy.visitPrecisionMillis();
        if (precision <= 0) return now;
        return Math.floorDiv(now + WINDOWS_EPOCH_OFFSET_MILLIS, precision) * precision
                - WINDOWS_EPOCH_OFFSET_MILLIS;
    }

    private void runRevocationIfDue(long now, boolean force) {
        var policy = mRevocationPolicy;
        if (policy == null || mPreferences == null) return;
        boolean enabled = policy.enabled().getAsBoolean();
        if (!force && enabled == mRevocationWasEnabled && now < mNextRevocationScanMillis) return;
        mRevocationWasEnabled = enabled;
        mNextRevocationScanMillis = now + Math.min(MAX_SCAN_INTERVAL_MILLIS, policy.unusedMillis());
        Map<String, RevokedPermission> existing = loadRevoked(now);
        var editor = mPreferences.edit();
        for (String storedKey : mPreferences.getAll().keySet()) {
            if (storedKey.startsWith(REVOKED_KEY_PREFIX)
                    && !existing.containsKey(storedKey.substring(REVOKED_KEY_PREFIX.length()))) {
                editor.remove(storedKey);
            }
        }
        if (!enabled) {
            editor.apply();
            return;
        }
        Map<String, EnumSet<Kind>> revoked = new HashMap<>();
        forEachStoredRule((storedKey, rule) -> {
            if (rule.decision() != Decision.ALLOW || rule.bypassed()) return;
            String[] parts = storedKey.split(" ", 3);
            if (parts.length != 3 || !parts[0].equals(parts[1])) return;
            Kind kind;
            try {
                kind = Kind.valueOf(parts[2]);
            } catch (IllegalArgumentException invalid) {
                return;
            }
            if (!policy.kinds().contains(kind) || !parts[0].equals(WebViewPermissionRequests.secureOrigin(parts[0]))) {
                return;
            }
            long lastVisited = rule.lastVisitedMillis();
            if (lastVisited == UNKNOWN_MODIFICATION_TIME) {
                editor.putString(storedKey, new Rule(rule.decision(), rule.modifiedAtMillis(),
                        coarseVisitTime(now), false).serialize());
            } else if (lastVisited < now - policy.unusedMillis()) {
                editor.remove(storedKey);
                revoked.computeIfAbsent(parts[0], unused -> EnumSet.noneOf(Kind.class)).add(kind);
            }
        });
        for (var entry : revoked.entrySet()) {
            RevokedPermission previous = existing.get(entry.getKey());
            if (previous != null) entry.getValue().addAll(previous.kinds());
            RevokedPermission permission = new RevokedPermission(entry.getKey(), entry.getValue(),
                    now + policy.reviewLifetimeMillis(), policy.reviewLifetimeMillis());
            editor.putString(revokedKey(entry.getKey()), encodeRevoked(permission));
        }
        editor.apply();
    }

    @Override
    public List<RevokedPermission> getRevokedPermissions() {
        long now = System.currentTimeMillis();
        runRevocationIfDue(now, true);
        ArrayList<RevokedPermission> permissions = new ArrayList<>(loadRevoked(now).values());
        permissions.sort(Comparator.comparing(RevokedPermission::origin));
        return permissions;
    }

    @Override
    public void regrantRevokedPermissions(String origin) {
        var policy = mRevocationPolicy;
        if (mPreferences == null || policy == null) return;
        long now = System.currentTimeMillis();
        RevokedPermission revoked = loadRevoked(now).get(origin);
        if (revoked == null) return;
        var editor = mPreferences.edit().remove(revokedKey(origin));
        for (Kind kind : policy.kinds()) {
            String key = key(origin, origin, kind);
            Rule current = readRule(mPreferences.getString(key, null));
            if (current == null && revoked.kinds().contains(kind)) {
                editor.putString(key, new Rule(Decision.ALLOW, now, coarseVisitTime(now), true).serialize());
            } else if (current != null && current.decision() == Decision.ALLOW) {
                editor.putString(key, new Rule(current.decision(), current.modifiedAtMillis(),
                        current.lastVisitedMillis(), true).serialize());
            }
        }
        editor.apply();
    }

    @Override
    public void undoRegrantRevokedPermissions(RevokedPermission permission) {
        var policy = mRevocationPolicy;
        if (mPreferences == null || policy == null) return;
        String origin = permission.origin();
        if (!origin.equals(WebViewPermissionRequests.secureOrigin(origin))) return;
        var editor = mPreferences.edit();
        EnumSet<Kind> restored = EnumSet.noneOf(Kind.class);
        for (Kind kind : permission.kinds()) {
            if (!policy.kinds().contains(kind)) continue;
            String key = key(origin, origin, kind);
            Rule rule = readRule(mPreferences.getString(key, null));
            if (rule == null || rule.decision() != Decision.ALLOW || !rule.bypassed()) continue;
            editor.remove(key);
            restored.add(kind);
        }
        if (!restored.isEmpty() && permission.expirationMillis() > System.currentTimeMillis()) {
            editor.putString(revokedKey(origin), encodeRevoked(new RevokedPermission(origin, restored,
                    permission.expirationMillis(), permission.lifetimeMillis())));
        }
        editor.apply();
    }

    @Override
    public void clearRevokedPermissions() {
        if (mPreferences == null) return;
        var editor = mPreferences.edit();
        for (String key : mPreferences.getAll().keySet()) {
            if (key.startsWith(REVOKED_KEY_PREFIX)) editor.remove(key);
        }
        editor.apply();
    }

    @Override
    public void restoreRevokedPermissions(List<RevokedPermission> permissions) {
        var policy = mRevocationPolicy;
        if (mPreferences == null || policy == null) return;
        long now = System.currentTimeMillis();
        var existing = loadRevoked(now);
        var editor = mPreferences.edit();
        for (RevokedPermission permission : permissions) {
            String origin = permission.origin();
            if (!origin.equals(WebViewPermissionRequests.secureOrigin(origin))
                    || permission.expirationMillis() <= now) continue;
            EnumSet<Kind> restored = EnumSet.noneOf(Kind.class);
            for (Kind kind : permission.kinds()) {
                if (policy.kinds().contains(kind) && !mPreferences.contains(key(origin, origin, kind))) {
                    restored.add(kind);
                }
            }
            if (restored.isEmpty()) continue;
            RevokedPermission previous = existing.get(origin);
            if (previous != null) restored.addAll(previous.kinds());
            editor.putString(revokedKey(origin), encodeRevoked(new RevokedPermission(origin, restored,
                    permission.expirationMillis(), permission.lifetimeMillis())));
        }
        editor.apply();
    }

    private Map<String, RevokedPermission> loadRevoked(long now) {
        Map<String, RevokedPermission> permissions = new HashMap<>();
        if (mPreferences == null) return permissions;
        for (var entry : mPreferences.getAll().entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(REVOKED_KEY_PREFIX) || !(entry.getValue() instanceof String value)) {
                continue;
            }
            String origin = key.substring(REVOKED_KEY_PREFIX.length());
            if (!origin.equals(WebViewPermissionRequests.secureOrigin(origin))) continue;
            try {
                JSONObject record = new JSONObject(value);
                long expiration = record.getLong("expiration");
                long lifetime = record.getLong("lifetime");
                if (expiration <= now || lifetime <= 0) continue;
                JSONArray kinds = record.getJSONArray("kinds");
                EnumSet<Kind> revoked = EnumSet.noneOf(Kind.class);
                for (int i = 0; i < kinds.length(); i++) revoked.add(Kind.valueOf(kinds.getString(i)));
                if (!revoked.isEmpty()) {
                    permissions.put(origin, new RevokedPermission(origin, revoked, expiration, lifetime));
                }
            } catch (JSONException | IllegalArgumentException invalid) {
            }
        }
        return permissions;
    }

    private static String encodeRevoked(RevokedPermission permission) {
        try {
            JSONArray kinds = new JSONArray();
            for (Kind kind : permission.kinds()) kinds.put(kind.name());
            return new JSONObject().put("expiration", permission.expirationMillis())
                    .put("lifetime", permission.lifetimeMillis()).put("kinds", kinds).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String revokedKey(String origin) {
        return REVOKED_KEY_PREFIX + origin;
    }

    boolean hasOneTimeGrant(Object session, String topLevel, String origin, Kind kind) {
        var grants = mOneTimeGrants.get(session);
        return grants != null && grants.containsKey(key(topLevel, origin, kind));
    }

    void grantOnce(Object session, String topLevel, String origin, Set<Kind> kinds) {
        long now = System.currentTimeMillis();
        var grants = mOneTimeGrants.computeIfAbsent(session, unused -> new HashMap<>());
        for (Kind kind : kinds) {
            grants.put(key(topLevel, origin, kind), now);
        }
    }

    void discardOneTimeGrants(Object session) {
        mOneTimeGrants.remove(session);
    }

    boolean revokeOneTimeGrant(Object session, String origin, Kind kind) {
        var grants = mOneTimeGrants.get(session);
        if (grants == null || grants.remove(key(origin, origin, kind)) == null) return false;
        if (grants.isEmpty()) mOneTimeGrants.remove(session);
        return true;
    }

    PagePermissionSettings getSettings(
            Object session, String origin, boolean protectedMediaAllowed) {
        var decisions = new EnumMap<Kind, Decision>(Kind.class);
        for (Kind kind : Kind.values()) {
            Decision decision =
                    switch (kind) {
                        case SOUND -> getSoundRule(origin, origin, true);
                        case PROTECTED_MEDIA_IDENTIFIER -> protectedMediaAllowed
                                ? get(origin, origin, kind) : Decision.BLOCK;
                        default -> get(origin, origin, kind);
                    };
            if (decision == null && isEnabled(kind)
                    && hasOneTimeGrant(session, origin, origin, kind)) {
                decision = Decision.ALLOW_ONCE;
            }
            if (decision != null) decisions.put(kind, decision);
        }
        return new PagePermissionSettings(origin, decisions);
    }

    void reset(String topLevelOrigin) {
        String prefix = topLevelOrigin + " ";
        for (var grants : mOneTimeGrants.values()) {
            grants.keySet().removeIf(key -> key.startsWith(prefix));
        }
        mOneTimeGrants.values().removeIf(Map::isEmpty);
        if (mPreferences == null) {
            mMemory.keySet().removeIf(key -> key.startsWith(prefix));
            notifySoundObservers();
            return;
        }
        var editor = mPreferences.edit().remove(revokedKey(topLevelOrigin));
        for (String key : mPreferences.getAll().keySet()) {
            if (key.startsWith(prefix)) editor.remove(key);
        }
        editor.apply();
        notifySoundObservers();
    }

    void clearBetween(long beginInclusiveMillis, long endExclusiveMillis) {
        if (isAllTime(beginInclusiveMillis, endExclusiveMillis)) {
            mMemory.clear();
            mOneTimeGrants.clear();
            if (mPreferences != null) {
                var editor = mPreferences.edit();
                for (String key : mPreferences.getAll().keySet()) {
                    if (!key.startsWith(LEGACY_DEFAULT_KEY_PREFIX)
                            && !key.startsWith(DEFAULT_DECISION_KEY_PREFIX)) {
                        editor.remove(key);
                    }
                }
                editor.apply();
            }
            notifySoundObservers();
            return;
        }
        for (var grants : mOneTimeGrants.values()) {
            grants.values().removeIf(
                    millis -> isInRange(millis, beginInclusiveMillis, endExclusiveMillis));
        }
        mOneTimeGrants.values().removeIf(Map::isEmpty);
        if (mPreferences == null) {
            mMemory.values().removeIf(
                    rule ->
                            isInRange(
                                    rule.modifiedAtMillis(),
                                    beginInclusiveMillis,
                                    endExclusiveMillis));
            notifySoundObservers();
            return;
        }
        var editor = mPreferences.edit();
        for (var permission : loadRevoked(System.currentTimeMillis()).values()) {
            if (isInRange(permission.expirationMillis() - permission.lifetimeMillis(),
                    beginInclusiveMillis, endExclusiveMillis)) {
                editor.remove(revokedKey(permission.origin()));
            }
        }
        forEachStoredRule(
                (key, rule) -> {
                    if (isInRange(
                            rule.modifiedAtMillis(), beginInclusiveMillis, endExclusiveMillis)) {
                        editor.remove(key);
                    }
                });
        editor.apply();
        notifySoundObservers();
    }

    int countSitesBetween(long beginInclusiveMillis, long endExclusiveMillis) {
        var hosts = new HashSet<String>();
        boolean allTime = isAllTime(beginInclusiveMillis, endExclusiveMillis);
        BiConsumer<String, Long> addHost =
                (key, modifiedAtMillis) -> {
                    if (!allTime
                            && !isInRange(
                                    modifiedAtMillis, beginInclusiveMillis, endExclusiveMillis)) {
                        return;
                    }
                    int originEnd = key.indexOf(' ');
                    if (originEnd < 0) return;
                    String host = Uri.parse(key.substring(0, originEnd)).getHost();
                    if (host != null && !host.isEmpty()) hosts.add(host);
                };
        forEachStoredRule((key, rule) -> addHost.accept(key, rule.modifiedAtMillis()));
        for (var grants : mOneTimeGrants.values()) grants.forEach(addHost);
        return hosts.size();
    }

    private void forEachStoredRule(BiConsumer<String, Rule> visitor) {
        if (mPreferences == null) {
            mMemory.forEach(visitor);
            return;
        }
        for (var entry : mPreferences.getAll().entrySet()) {
            if (!(entry.getValue() instanceof String saved)) continue;
            Rule rule = readRule(saved);
            if (rule != null) visitor.accept(entry.getKey(), rule);
        }
    }

    private static boolean isAllTime(long beginInclusive, long endExclusive) {
        return beginInclusive == Long.MIN_VALUE && endExclusive == Long.MAX_VALUE;
    }

    private static boolean isInRange(long millis, long beginInclusive, long endExclusive) {
        return millis != UNKNOWN_MODIFICATION_TIME
                && millis >= beginInclusive
                && millis < endExclusive;
    }

    private static String key(String topLevel, String origin, Kind kind) {
        return topLevel + " " + origin + " " + kind.name();
    }
}
