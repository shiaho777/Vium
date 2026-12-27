package org.chromium.chrome.browser.profiles;

import com.google.protobuf.InvalidProtocolBufferException;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.proto.ProfileToken;

import java.nio.charset.StandardCharsets;

@NullMarked
public class ProfileResolver {
    public String tokenize(@Nullable Profile profile) {
        return profile == null ? "" : new String(tokenizeToBytes(profile), StandardCharsets.UTF_8);
    }

    public void resolveProfile(@Nullable String token, Callback<@Nullable Profile> callback) {
        if (token == null) {
            callback.onResult(null);
            return;
        }
        resolveProfileFromBytes(token.getBytes(StandardCharsets.UTF_8), callback);
    }

    byte[] tokenizeToBytes(Profile profile) {
        var token =
                ProfileToken.newBuilder()
                        .setRelativePath(profile.getOriginalProfile().getBaseName());
        String privateId = OtrProfileId.serialize(profile.getOtrProfileId());
        if (privateId != null) token.setOtrProfileId(privateId);
        return token.build().toByteArray();
    }

    void resolveProfileFromBytes(byte[] bytes, Callback<@Nullable Profile> callback) {
        callback.onResult(findProfile(bytes));
    }

    private static @Nullable Profile findProfile(byte[] bytes) {
        LocalProfileManager manager = ProfileManager.getLocalProfileManager();
        if (manager == null) return null;
        try {
            ProfileToken token = ProfileToken.parseFrom(bytes);
            Profile regular = manager.findRegularProfile(token.getRelativePath());
            if (regular == null || token.getOtrProfileId().isEmpty()) return regular;
            String privateId = token.getOtrProfileId();
            if (!privateId.startsWith("OtrProfileId{") || !privateId.endsWith("}")) return null;
            OtrProfileId id = OtrProfileId.deserializeWithoutVerify(privateId);
            return id == null ? null : regular.getOffTheRecordProfile(id, false);
        } catch (InvalidProtocolBufferException e) {
            return null;
        }
    }
}
