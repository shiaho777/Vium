package org.chromium.chrome.browser.collaboration;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.collaboration.CollaborationControllerDelegate;
import org.chromium.components.collaboration.CollaborationService;
import org.chromium.components.collaboration.CollaborationServiceLeaveOrDeleteEntryPoint;
import org.chromium.components.collaboration.CollaborationServiceShareOrManageEntryPoint;
import org.chromium.components.collaboration.CollaborationStatus;
import org.chromium.components.collaboration.ServiceStatus;
import org.chromium.components.collaboration.SigninStatus;
import org.chromium.components.collaboration.SyncStatus;
import org.chromium.components.data_sharing.GroupData;
import org.chromium.components.data_sharing.member_role.MemberRole;
import org.chromium.components.tab_group_sync.EitherId.EitherGroupId;
import org.chromium.url.GURL;

@NullMarked
final class EmptyCollaborationService implements CollaborationService {
    static final EmptyCollaborationService INSTANCE = new EmptyCollaborationService();

    private static final ServiceStatus STATUS =
            new ServiceStatus(
                    SigninStatus.NOT_SIGNED_IN,
                    SyncStatus.NOT_SYNCING,
                    CollaborationStatus.DISABLED);

    private EmptyCollaborationService() {}

    @Override
    public boolean isEmptyService() {
        return true;
    }

    @Override
    public void startJoinFlow(CollaborationControllerDelegate delegate, GURL url) {
        delegate.destroy();
    }

    @Override
    public void startShareOrManageFlow(
            CollaborationControllerDelegate delegate,
            EitherGroupId eitherId,
            @CollaborationServiceShareOrManageEntryPoint int entry) {
        delegate.destroy();
    }

    @Override
    public void startLeaveOrDeleteFlow(
            CollaborationControllerDelegate delegate,
            EitherGroupId eitherId,
            @CollaborationServiceLeaveOrDeleteEntryPoint int entry) {
        delegate.destroy();
    }

    @Override
    public ServiceStatus getServiceStatus() {
        return STATUS;
    }

    @Override
    public @MemberRole int getCurrentUserRoleForGroup(@Nullable String collaborationId) {
        return MemberRole.UNKNOWN;
    }

    @Override
    public @Nullable GroupData getGroupData(@Nullable String collaborationId) {
        return null;
    }

    @Override
    public void leaveGroup(String groupId, Callback<Boolean> callback) {
        callback.onResult(true);
    }

    @Override
    public void deleteGroup(String groupId, Callback<Boolean> callback) {
        callback.onResult(true);
    }

    @Override
    public void addObserver(Observer observer) {}

    @Override
    public void removeObserver(Observer observer) {}
}
